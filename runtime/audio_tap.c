// See audio_tap.h. Three stages are observed without changing the audio path:
//   1. Opus DecodeInterleaved output (s16 interleaved, per decoder);
//   2. audren render_frame output right before SDL_PutAudioStreamData (f32 stereo);
//   3. SDL postmix buffer (f32 device channels, including any SDL zero-fill).
// Every stream has a bounded zero-run analyzer: runs of all-zero frames >= 50, exact 480-frame runs,
// start alignment modulo 480 (0 / 240 / other) and starts 1920 frames (40 ms at 48 kHz) apart.
#include "audio_tap.h"
#include "rt.h"

#include <pthread.h>
#include <stdatomic.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>

#define AUDIO_TAP_MAX_OPUS 8
#define AUDIO_TAP_CAPTURE_OPUS 4
#define AUDIO_TAP_MAX_DECODERS 32
#define AUDIO_TAP_CAP_SECONDS 20ull
#define AUDIO_TAP_PATH_MAX 640

typedef struct {
    uint64_t frames;
    uint64_t zero_frames;
    uint64_t runs50;
    uint64_t runs480;
    uint64_t align0;
    uint64_t align240;
    uint64_t align_other;
    uint64_t periodic1920;
    uint64_t max_run;
    uint64_t cur_start;
    uint64_t cur_len;
    uint64_t prev_start;
    bool have_prev;
} TapAnalyzer;

typedef struct {
    bool used;
    int id;
    char stage[12];
    char filebase[64];
    char path[AUDIO_TAP_PATH_MAX];
    uint64_t owner;
    uint32_t rate;
    uint32_t channels;
    uint32_t bytes_per_sample;
    bool capture_started;
    bool capture_failed;
    bool capture_full;
    FILE *file;
    uint64_t written;
    uint64_t max_bytes;
    uint64_t next_log;
    TapAnalyzer an;
} TapStream;

typedef struct {
    bool used;
    uint64_t self;
    uint32_t rate;
    uint32_t channels;
} TapDecoder;

static TapStream g_opus[AUDIO_TAP_MAX_OPUS];
static int g_nopus;
static TapStream g_mix;
static TapStream g_postmix;
static TapDecoder g_dec[AUDIO_TAP_MAX_DECODERS];
static int g_ndec;
static pthread_mutex_t g_lock = PTHREAD_MUTEX_INITIALIZER;
static pthread_once_t g_once = PTHREAD_ONCE_INIT;
static int g_enabled;

static void tap_init_once(void) {
    const char *e = getenv("LARECOMP_AUDIO_TAPS");
    const char *d = getenv("LARECOMP_AUDIO_TAPS_DIR");
    g_enabled = (e && atoi(e) != 0) || (d && *d);
}

bool audio_tap_on(void) {
    pthread_once(&g_once, tap_init_once);
    return g_enabled != 0;
}

static void stream_init(TapStream *s, const char *stage, int id, uint32_t rate, uint32_t channels,
                        uint32_t bytes_per_sample) {
    memset(s, 0, sizeof *s);
    s->used = true;
    s->id = id;
    snprintf(s->stage, sizeof s->stage, "%s", stage);
    if (id >= 0) snprintf(s->filebase, sizeof s->filebase, "raylegends-audio-%s-%d", stage, id);
    else snprintf(s->filebase, sizeof s->filebase, "raylegends-audio-%s", stage);
    s->rate = rate;
    s->channels = channels;
    s->bytes_per_sample = bytes_per_sample;
    s->max_bytes = (uint64_t)rate * channels * bytes_per_sample * AUDIO_TAP_CAP_SECONDS;
    s->next_log = rate ? (uint64_t)rate : 48000ull;
}

static void an_finish_run(TapAnalyzer *a, uint64_t start, uint64_t len) {
    if (len > a->max_run) a->max_run = len;
    if (len < 50) return;
    a->runs50++;
    if (len == 480) a->runs480++;
    uint64_t rem = start % 480;
    if (rem == 0) a->align0++;
    else if (rem == 240) a->align240++;
    else a->align_other++;
    if (a->have_prev && start > a->prev_start && (start - a->prev_start) % 1920 == 0) a->periodic1920++;
    a->prev_start = start;
    a->have_prev = true;
}

static void tap_analyze(TapStream *s, const void *data, uint32_t frames, bool s16) {
    uint32_t ch = s->channels;
    const uint8_t *p = data;
    TapAnalyzer *a = &s->an;
    for (uint32_t i = 0; i < frames; i++) {
        bool zero = true;
        if (s16) {
            const int16_t *q = (const int16_t *)p;
            for (uint32_t c = 0; c < ch; c++)
                if (q[c] != 0) { zero = false; break; }
            p += (size_t)ch * 2u;
        } else {
            const float *q = (const float *)p;
            for (uint32_t c = 0; c < ch; c++)
                if (q[c] != 0.0f) { zero = false; break; }
            p += (size_t)ch * 4u;
        }
        uint64_t idx = a->frames++;
        if (zero) {
            a->zero_frames++;
            if (a->cur_len == 0) a->cur_start = idx;
            a->cur_len++;
            if (a->cur_len > a->max_run) a->max_run = a->cur_len;
        } else if (a->cur_len) {
            an_finish_run(a, a->cur_start, a->cur_len);
            a->cur_len = 0;
        }
    }
}

static void tap_capture_open(TapStream *s) {
    if (s->capture_started || s->capture_failed || !s->rate || !s->channels || !s->bytes_per_sample) return;
    const char *dir = getenv("LARECOMP_AUDIO_TAPS_DIR");
    if (!dir || !*dir) return;
    s->capture_started = true;
    snprintf(s->path, sizeof s->path, "%s/%s.%s", dir, s->filebase,
             s->bytes_per_sample == 2 ? "s16le" : "f32le");
    FILE *f = fopen(s->path, "wb");
    if (!f) {
        s->capture_failed = true;
        LOG("[audio-tap] cannot create %s\n", s->path);
        return;
    }
    s->file = f;
    LOG("[audio-tap] capture stage=%s id=%d path=%s spec=%uHz/%uch/%s max=%llu bytes (20s)\n",
        s->stage, s->id, s->path, s->rate, s->channels, s->bytes_per_sample == 2 ? "s16le" : "f32le",
        (unsigned long long)s->max_bytes);
    fflush(f);
}

static void tap_stream_append_locked(TapStream *s, const void *data, uint32_t frames) {
    bool s16 = s->bytes_per_sample == 2;
    tap_analyze(s, data, frames, s16);
    tap_capture_open(s);
    if (s->file && s->written < s->max_bytes) {
        uint64_t frame_bytes = (uint64_t)s->channels * s->bytes_per_sample;
        uint64_t want = (uint64_t)frames * frame_bytes;
        uint64_t remaining = s->max_bytes - s->written;
        if (frame_bytes) remaining -= remaining % frame_bytes;  // whole frames only
        if (want > remaining) want = remaining;
        if (want) {
            size_t n = fwrite(data, 1, (size_t)want, s->file);
            s->written += n;
        }
        if (s->written >= s->max_bytes) {
            fclose(s->file);
            s->file = NULL;
            s->capture_full = true;
            LOG("[audio-tap] capture finished reason=20s stage=%s id=%d bytes=%llu spec=%uHz/%uch/%s\n",
                s->stage, s->id, (unsigned long long)s->written, s->rate, s->channels,
                s16 ? "s16le" : "f32le");
        }
    }
    if (s->an.frames >= s->next_log) {
        if (s->file) fflush(s->file);
        s->next_log = s->an.frames + (uint64_t)(s->rate ? s->rate : 48000u) * 2u;
        TapAnalyzer *a = &s->an;
        LOG("[audio-tap] stage=%s id=%d spec=%uHz/%uch frames=%llu zero=%llu runs50=%llu runs480=%llu "
            "align0=%llu align240=%llu alignOther=%llu periodic1920=%llu maxrun=%llu captured=%llu file=%s\n",
            s->stage, s->id, s->rate, s->channels, (unsigned long long)a->frames,
            (unsigned long long)a->zero_frames, (unsigned long long)a->runs50, (unsigned long long)a->runs480,
            (unsigned long long)a->align0, (unsigned long long)a->align240, (unsigned long long)a->align_other,
            (unsigned long long)a->periodic1920, (unsigned long long)a->max_run,
            (unsigned long long)s->written, s->file ? s->path : (s->capture_full ? "full" : "none"));
    }
}

static void tap_stream_format_locked(TapStream *s, uint32_t rate, uint32_t channels) {
    if (!s->channels) {
        s->rate = rate;
        s->channels = channels;
        s->max_bytes = (uint64_t)rate * channels * s->bytes_per_sample * AUDIO_TAP_CAP_SECONDS;
        s->next_log = (uint64_t)rate;
        return;
    }
    if (s->rate == rate && s->channels == channels) return;
    static int changes;
    if (changes++ < 8)
        LOG("[audio-tap] stage=%s id=%d format changed %uHz/%uch -> %uHz/%uch: stats reset, capture stopped\n",
            s->stage, s->id, s->rate, s->channels, rate, channels);
    if (s->file) { fclose(s->file); s->file = NULL; }
    s->capture_failed = true;
    s->rate = rate;
    s->channels = channels;
    s->max_bytes = (uint64_t)rate * channels * s->bytes_per_sample * AUDIO_TAP_CAP_SECONDS;
    memset(&s->an, 0, sizeof s->an);
    s->next_log = (uint64_t)rate;
}

void audio_tap_opus_register(uint64_t decoder, uint32_t rate, uint32_t channels) {
    if (!audio_tap_on() || !decoder || !rate || !channels) return;
    pthread_mutex_lock(&g_lock);
    TapDecoder *d = NULL;
    for (int i = 0; i < g_ndec; i++)
        if (g_dec[i].self == decoder) { d = &g_dec[i]; break; }
    if (!d && g_ndec < AUDIO_TAP_MAX_DECODERS) d = &g_dec[g_ndec++];
    if (d) {
        d->used = true;
        d->self = decoder;
        d->rate = rate;
        d->channels = channels;
    }
    pthread_mutex_unlock(&g_lock);
}

void audio_tap_opus(uint64_t decoder, const void *pcm_s16, uint32_t frames, uint64_t capacity_bytes) {
    if (!audio_tap_on() || !pcm_s16 || !frames) return;
    pthread_mutex_lock(&g_lock);
    uint32_t rate = 48000, channels = 2;
    for (int i = 0; i < g_ndec; i++)
        if (g_dec[i].self == decoder) { rate = g_dec[i].rate; channels = g_dec[i].channels; break; }
    if (!rate || !channels) { pthread_mutex_unlock(&g_lock); return; }
    if (capacity_bytes < (uint64_t)channels * 2u) { pthread_mutex_unlock(&g_lock); return; }
    uint64_t max_frames = capacity_bytes / ((uint64_t)channels * 2u);
    if (frames > max_frames) frames = (uint32_t)max_frames;
    if (!frames) { pthread_mutex_unlock(&g_lock); return; }
    TapStream *s = NULL;
    for (int i = 0; i < g_nopus; i++)
        if (g_opus[i].owner == decoder) { s = &g_opus[i]; break; }
    if (!s && g_nopus < AUDIO_TAP_MAX_OPUS) {
        s = &g_opus[g_nopus];
        stream_init(s, "opus", g_nopus, rate, channels, 2);
        s->owner = decoder;
        g_nopus++;
    }
    if (s) {
        if (s->rate != rate || s->channels != channels) {
            int id = s->id;
            if (s->file) { fclose(s->file); s->file = NULL; }
            stream_init(s, "opus", id, rate, channels, 2);
            s->owner = decoder;
            s->capture_failed = true;  // do not mix two specifications in one sidecar
            static int changed;
            if (changed++ < 8)
                LOG("[audio-tap] stage=opus id=%d format changed to %uHz/%uch: stats reset, capture stopped\n",
                    id, rate, channels);
        }
        // Only the first few decoders get sidecar files (stats stay per decoder).
        if (s->id >= AUDIO_TAP_CAPTURE_OPUS) s->capture_failed = true;
        tap_stream_append_locked(s, pcm_s16, frames);
    }
    pthread_mutex_unlock(&g_lock);
}

void audio_tap_mix(const void *pcm_f32, uint32_t frames, uint32_t rate, uint32_t channels) {
    if (!audio_tap_on() || !pcm_f32 || !frames || !rate || !channels) return;
    pthread_mutex_lock(&g_lock);
    if (!g_mix.used) stream_init(&g_mix, "mix", -1, 0, 0, 4);
    tap_stream_format_locked(&g_mix, rate, channels);
    tap_stream_append_locked(&g_mix, pcm_f32, frames);
    pthread_mutex_unlock(&g_lock);
}

void audio_tap_postmix(const void *pcm_f32, uint32_t frames, uint32_t rate, uint32_t channels) {
    if (!audio_tap_on() || !pcm_f32 || !frames || !rate || !channels) return;
    pthread_mutex_lock(&g_lock);
    if (!g_postmix.used) stream_init(&g_postmix, "postmix", -1, 0, 0, 4);
    tap_stream_format_locked(&g_postmix, rate, channels);
    tap_stream_append_locked(&g_postmix, pcm_f32, frames);
    pthread_mutex_unlock(&g_lock);
}
