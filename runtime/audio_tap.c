// See audio_tap.h. Stages are observed without changing the audio path:
//   1. Opus DecodeInterleaved output (s16 interleaved, per decoder);
//   2. audren render_frame voices after decode/filter (f32 mono, per voice/channel);
//   3. audren render_frame output right before SDL_PutAudioStreamData (f32 stereo);
//   4. SDL postmix buffer (f32 device channels, including any SDL zero-fill).
// Every stream has a bounded zero-run analyzer: runs of all-zero frames >= 50, exact 480-frame runs,
// start alignment modulo 480 (0 / 240 / other) and starts 1920 frames (40 ms at 48 kHz) apart.
// Per-voice lines and sidecars are bounded (8 streams, 20 s each, line budgets including a separate
// starvation budget).
#include "audio_tap.h"
#include "rt.h"
#include "audio_capture.h"

#include <pthread.h>
#include <stdatomic.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>

#define AUDIO_TAP_MAX_OPUS 8
#define AUDIO_TAP_CAPTURE_OPUS 4
#define AUDIO_TAP_MAX_DECODERS 32
#define AUDIO_TAP_MAX_VOICES 8
#define AUDIO_TAP_VOICE_LOG_LIMIT 4096u
#define AUDIO_TAP_VOICE_STARVE_LIMIT 512u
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

typedef struct {
    bool used;
    uint32_t voice, channel;
    uint32_t rate;
    char filebase[64];
    char path[AUDIO_TAP_PATH_MAX];
    FILE *file;
    bool capture_failed, capture_full;
    uint64_t frames, zero_frames, max_zero_run, cur_zero_run;
    uint64_t written, max_bytes;
} TapVoiceStream;

static TapVoiceStream g_voices[AUDIO_TAP_MAX_VOICES];
static int g_nvoices;
static _Atomic uint32_t g_voice_logs, g_voice_log_suppressed;
static _Atomic uint32_t g_voice_starve_logs, g_voice_starve_suppressed;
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
    // Disabled unless the export flag and the taps directory are both set:
    // no capture (sidecar file) unless the export option is enabled.
    g_enabled = (e && atoi(e) != 0) && (d && *d);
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
    // The capture starts at the first non-null sample.
    uint32_t skip = 0;
    if (!s->capture_started) {
        uint32_t first = s16 ? audio_first_nonzero_frame_s16(data, frames) : audio_first_nonzero_frame_f32(data, frames);
        if (first < frames) {
            tap_capture_open(s);  // opens the capture at the first non-null sample
            skip = first;         // the null samples before it are not captured
        }
    }
    if (s->file && s->written < s->max_bytes) {
        uint64_t frame_bytes = (uint64_t)s->channels * s->bytes_per_sample;
        uint64_t avail = (uint64_t)(frames - skip) * frame_bytes;
        uint64_t remaining = s->max_bytes - s->written;
        if (avail > remaining) avail = remaining;
        if (avail) {
            s->written += audio_write_all(s->file, (const char *)data + (size_t)(skip * s->bytes_per_sample), (size_t)avail);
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

// Close a TapStream capture file (if open) and reset its start flag, for a reboot.
static void tap_stream_close_capture(TapStream *s) {
    if (s->file) {
        if (fflush(s->file) != 0 || ferror(s->file))
            LOG("[audio-tap] capture flush failed stage=%s id=%d path=%s\n", s->stage, s->id, s->path);
        fclose(s->file);
        s->file = NULL;
        LOG("[audio-tap] capture stopped reason=stop stage=%s id=%d bytes=%llu spec=%uHz/%uch/%s\n",
            s->stage, s->id, (unsigned long long)s->written, s->rate, s->channels,
            s->bytes_per_sample == 2 ? "s16le" : "f32le");
    }
    s->capture_started = false;
}

// Close a voice capture file (if open) and reset its start flag, for a reboot.
static void tap_voice_close_capture(TapVoiceStream *s) {
    if (s->file) {
        if (fflush(s->file) != 0 || ferror(s->file))
            LOG("[audio-tap] capture flush failed stage=voice voice=%u ch=%u path=%s\n",
                s->voice, s->channel, s->path);
        fclose(s->file);
        s->file = NULL;
        LOG("[audio-tap] capture stopped reason=stop stage=voice voice=%u ch=%u bytes=%llu spec=%uHz/1ch/f32le\n",
            s->voice, s->channel, (unsigned long long)s->written, s->rate);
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

static void voice_capture_open(TapVoiceStream *s) {
    if (s->file || s->capture_failed || !s->rate) return;
    const char *dir = getenv("LARECOMP_AUDIO_TAPS_DIR");
    if (!dir || !*dir) return;
    snprintf(s->path, sizeof s->path, "%s/%s.f32le", dir, s->filebase);
    FILE *f = fopen(s->path, "wb");
    if (!f) {
        s->capture_failed = true;
        LOG("[audio-tap] cannot create %s\n", s->path);
        return;
    }
    s->file = f;
    LOG("[audio-tap] capture stage=voice voice=%u ch=%u path=%s spec=%uHz/1ch/f32le max=%llu bytes (20s)\n",
        s->voice, s->channel, s->path, s->rate, (unsigned long long)s->max_bytes);
    fflush(f);
}

// Capture one voice channel's post-decode/resample/filter output (mono f32) to a bounded sidecar.
// At most AUDIO_TAP_MAX_VOICES streams and 20 s each.
void audio_tap_voice_capture(uint32_t voice, uint32_t channel, const void *pcm_f32, uint32_t frames, uint32_t rate) {
    if (!audio_tap_on() || !pcm_f32 || !frames || !rate) return;
    pthread_mutex_lock(&g_lock);
    TapVoiceStream *s = NULL;
    for (int i = 0; i < g_nvoices; i++)
        if (g_voices[i].used && g_voices[i].voice == voice && g_voices[i].channel == channel) {
            s = &g_voices[i];
            break;
        }
    if (!s && g_nvoices < AUDIO_TAP_MAX_VOICES) {
        s = &g_voices[g_nvoices];
        memset(s, 0, sizeof *s);
        s->used = true;
        s->voice = voice;
        s->channel = channel;
        s->rate = rate;
        snprintf(s->filebase, sizeof s->filebase, "raylegends-audio-voice-%u-%u", voice, channel);
        s->max_bytes = (uint64_t)rate * 4ull * AUDIO_TAP_CAP_SECONDS;
        g_nvoices++;
    }
    if (s) {
        const float *q = pcm_f32;
        uint32_t n = frames;
        s->frames += n;
        for (uint32_t i = 0; i < n; i++) {
            if (q[i] == 0.0f) {
                s->zero_frames++;
                if (++s->cur_zero_run > s->max_zero_run) s->max_zero_run = s->cur_zero_run;
            } else {
                s->cur_zero_run = 0;
            }
        }
        // The capture starts at the first non-null sample.
        uint32_t skip = 0;
        if (!s->file) {
            uint32_t first = audio_first_nonzero_frame_f32(pcm_f32, n);
            if (first < n) {
                voice_capture_open(s);
                skip = first;
            }
        }
        if (s->file && s->written < s->max_bytes) {
            uint64_t want = (uint64_t)(n - skip) * 4ull;
            uint64_t remaining = s->max_bytes - s->written;
            if (want > remaining) want = remaining;
            if (want) {
                s->written += audio_write_all(s->file, (const char *)pcm_f32 + (size_t)(skip * 4ull), (size_t)want);
            }
            if (s->written >= s->max_bytes) {
                fclose(s->file);
                s->file = NULL;
                s->capture_full = true;
                LOG("[audio-tap] capture finished reason=20s stage=voice voice=%u ch=%u bytes=%llu spec=%uHz/1ch/f32le\n",
                    s->voice, s->channel, (unsigned long long)s->written, s->rate);
            }
        }
    }
    pthread_mutex_unlock(&g_lock);
}

// One bounded per-frame line for a voice: wavebuffer state, position/size, consumed/released buffers,
// starvation, resampling ratio and RequestUpdate events. Per-frame lines are capped; starvation lines
// keep a separate bounded budget so late faults remain visible in the exported journal.
void audio_tap_voice_log(const AudioTapVoiceInfo *v) {
    if (!audio_tap_on() || !v) return;
    bool starve = v->starved != 0;
    uint32_t n = atomic_fetch_add_explicit(&g_voice_logs, 1u, memory_order_relaxed);
    bool log = n < AUDIO_TAP_VOICE_LOG_LIMIT;
    uint32_t sn = 0;
    if (!log && starve) {
        sn = atomic_fetch_add_explicit(&g_voice_starve_logs, 1u, memory_order_relaxed);
        log = sn < AUDIO_TAP_VOICE_STARVE_LIMIT;
    }
    if (!log) {
        if (starve) {
            if (atomic_fetch_add_explicit(&g_voice_starve_suppressed, 1u, memory_order_relaxed) == 0)
                LOG("[audio-tap] voice=... further starvation frames suppressed (limit=%u)\n",
                    AUDIO_TAP_VOICE_STARVE_LIMIT);
        } else if (atomic_fetch_add_explicit(&g_voice_log_suppressed, 1u, memory_order_relaxed) == 0) {
            LOG("[audio-tap] voice=... per-frame logs suppressed after %u lines (limit=%u)\n",
                (unsigned)AUDIO_TAP_VOICE_LOG_LIMIT, (unsigned)AUDIO_TAP_VOICE_LOG_LIMIT);
        }
        return;
    }
    char line[512];
    snprintf(line, sizeof line,
             "[audio-tap] voice=%u fr=%llu ch=%u fmt=%u rate=%u/%u pitch=%.3f ratio=%.3f "
             "wb=%u/%u valid=%x sent=%x addr=%llx size=%llu [%u,%u) loop=%u/%d eos=%u "
             "off=%u played=%llu consumed=%u freed=%u frac=%.3f got=%u/%u starve=%u "
             "ru=%u new=%u flush=%u st=%u drop=%u%s",
             v->voice, (unsigned long long)v->frame, v->channels, v->fmt, v->rate, v->render_rate,
             (double)v->pitch, (double)v->ratio, v->wb_index, v->wb_count, v->wb_valid, v->wb_sent,
             (unsigned long long)v->wb_addr, (unsigned long long)v->wb_size, v->wb_start, v->wb_end,
             v->loop, v->loop_count, v->eos, v->offset, (unsigned long long)v->played, v->consumed, v->freed,
             (double)v->fraction, v->got, v->need, v->starved, v->updates, v->new_count, v->flush_count,
             v->play_state, v->drop, (n >= AUDIO_TAP_VOICE_LOG_LIMIT) ? " tail=starve" : "");
    LOG("%s\n", line);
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

// Stop every capture: flush and close the sidecar files (called by audio_stop).
void audio_tap_stop(void) {
    pthread_mutex_lock(&g_lock);
    for (int i = 0; i < g_nopus; i++) tap_stream_close_capture(&g_opus[i]);
    tap_stream_close_capture(&g_mix);
    tap_stream_close_capture(&g_postmix);
    for (int i = 0; i < g_nvoices; i++) tap_voice_close_capture(&g_voices[i]);
    pthread_mutex_unlock(&g_lock);
}
