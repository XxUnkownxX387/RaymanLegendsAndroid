// movie:: (nnMedia) stub for builds whose main imports the 2017-SDK movie API while
// the real implementation (runtime/hle/movie.c, FFmpeg) is not compiled on Android.
//
// The main 1.2 (build id f466da1d..., unknown to runtime/loader.c) calls:
//   ExtractorCtor(obj, ContainerType) -> SetDataSource(ptr, size) -> GetTrackCount(&n)
//   -> GetTrackConfiguration(track, MediaData) -> DecoderCtor(obj, type, outputFormat)
//   -> RegisterClientEvents(events[4]) -> Configure(MediaData)
//   -> GetOutputBufferSize(&size, &align) -> SelectTrack(track)
//   -> Start() -> event 0 (input) / event 2 (output format changed)
//   -> AcquireInputBufferIndex -> GetInputBuffer -> Read (fails: EOS) -> SendInputBufferForDecode(flags=4)
//   -> event 1 (output available) -> AcquireOutputBufferIndex (flags=4) -> ReleaseOutputBufferIndex
//   -> Stop() - clears the four events, no more signals thereafter.
// The player also clears each event before running its handler and reads GetOutputFormat
// (width/height/stride + crop) on event 2 to allocate the renderer's NVN textures; without
// event 2 its Stop path dereferences NULL textures (f_9f28c8 -> 0x844704).  We therefore
// expose one synthetic video/avc track (1280x720, 30 fps) whose first Read reports EOS and
// signal events 0, 2 at Start and 1 once for the EOS output.  Never signal event 3.
//
// Log prefix: [movie].
#include <pthread.h>
#include <stdbool.h>
#include <stdint.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>

#include "../hle.h"

#define MOVIE_EOS 4u
#define STUB_WIDTH 1280
#define STUB_HEIGHT 720
#define STUB_FPS 30
#define STUB_STRIDE ((STUB_WIDTH + 255) & ~255)
#define STUB_IN_CAP (256u << 10)
#define STUB_OUT_SCRATCH (4u << 20)

// ------------------------------------------------------------------ MediaData (8-byte handle)
enum { MD_INT = 0, MD_STR = 1, MD_RECT = 2 };
typedef struct {
    int kind;
    char key[48];
    int64_t ival;
    char sval[64];
    int32_t rect[4];
} MdEntry;

typedef struct {
    MdEntry e[32];
    int n;
} MediaData;

static MediaData *md(uint64_t guest) {
    if (!guest) return NULL;
    MediaData **p = (MediaData **)(uintptr_t)guest;
    if (!*p) *p = calloc(1, sizeof(MediaData));
    return *p;
}

static void md_clear(MediaData *m) {
    if (m) m->n = 0;
}

static MdEntry *md_slot(MediaData *m, const char *key) {
    if (!m || !key) return NULL;
    for (int i = 0; i < m->n; i++)
        if (!strcmp(m->e[i].key, key)) return &m->e[i];
    if (m->n >= 32) return NULL;
    MdEntry *e = &m->e[m->n++];
    memset(e, 0, sizeof *e);
    snprintf(e->key, sizeof e->key, "%s", key);
    return e;
}

static void md_set_int(MediaData *m, const char *key, int64_t v) {
    MdEntry *e = md_slot(m, key);
    if (!e) return;
    e->kind = MD_INT;
    e->ival = v;
}

static void md_set_str(MediaData *m, const char *key, const char *v) {
    MdEntry *e = md_slot(m, key);
    if (!e) return;
    e->kind = MD_STR;
    snprintf(e->sval, sizeof e->sval, "%s", v ? v : "");
}

static void md_set_rect(MediaData *m, const char *key, int32_t l, int32_t t, int32_t r, int32_t b) {
    MdEntry *e = md_slot(m, key);
    if (!e) return;
    e->kind = MD_RECT;
    e->rect[0] = l, e->rect[1] = t, e->rect[2] = r, e->rect[3] = b;
}

static int md_get_int(MediaData *m, const char *key, int def) {
    if (!m || !key) return def;
    for (int i = 0; i < m->n; i++)
        if (m->e[i].kind == MD_INT && !strcmp(m->e[i].key, key)) return (int)m->e[i].ival;
    return def;
}

HLE_FUNC("_ZN5movie9MediaDataC1Ev", stub_md_ctor) {
    if (c->x[0]) *(MediaData **)(uintptr_t)c->x[0] = calloc(1, sizeof(MediaData));
    c->x[0] = 0;
}

HLE_FUNC("_ZN5movie9MediaDataD1Ev", stub_md_dtor) {
    if (c->x[0]) {
        MediaData **p = (MediaData **)(uintptr_t)c->x[0];
        free(*p);
        *p = NULL;
    }
    c->x[0] = 0;
}

HLE_FUNC("_ZN5movie9MediaData5ClearEv", stub_md_clear) {
    md_clear(md(c->x[0]));
    c->x[0] = 0;
}

HLE_FUNC("_ZNK5movie9MediaData9FindInt32EPKcPi", stub_md_find_int32) {
    MediaData *m = md(c->x[0]);
    const char *key = (const char *)(uintptr_t)c->x[1];
    int32_t *out = (int32_t *)(uintptr_t)c->x[2];
    if (m && key) {
        for (int i = 0; i < m->n; i++)
            if (m->e[i].kind == MD_INT && !strcmp(m->e[i].key, key)) {
                if (out) *out = (int32_t)m->e[i].ival;
                c->x[0] = 1;
                return;
            }
    }
    c->x[0] = 0;
}

HLE_FUNC("_ZNK5movie9MediaData10FindStringEPKcPS2_", stub_md_find_string) {
    MediaData *m = md(c->x[0]);
    const char *key = (const char *)(uintptr_t)c->x[1];
    uint64_t *out = (uint64_t *)(uintptr_t)c->x[2];
    if (m && key) {
        for (int i = 0; i < m->n; i++)
            if (m->e[i].kind == MD_STR && !strcmp(m->e[i].key, key)) {
                if (out) *out = (uint64_t)(uintptr_t)m->e[i].sval;
                c->x[0] = 1;
                return;
            }
    }
    c->x[0] = 0;
}

// FindRect(key, left, top, right, bottom): an explicit rect entry if stored, otherwise the
// whole picture from the format's width/height (what the game asks for as "crop").
HLE_FUNC("_ZNK5movie9MediaData8FindRectEPKcPiS3_S3_S3_", stub_md_find_rect) {
    MediaData *m = md(c->x[0]);
    const char *key = (const char *)(uintptr_t)c->x[1];
    int32_t *l = (int32_t *)(uintptr_t)c->x[2], *t = (int32_t *)(uintptr_t)c->x[3];
    int32_t *r = (int32_t *)(uintptr_t)c->x[4], *b = (int32_t *)(uintptr_t)c->x[5];
    if (m && key) {
        for (int i = 0; i < m->n; i++)
            if (m->e[i].kind == MD_RECT && !strcmp(m->e[i].key, key)) {
                if (l) *l = m->e[i].rect[0];
                if (t) *t = m->e[i].rect[1];
                if (r) *r = m->e[i].rect[2];
                if (b) *b = m->e[i].rect[3];
                c->x[0] = 1;
                return;
            }
    }
    int w = md_get_int(m, "width", 0), h = md_get_int(m, "height", 0);
    if (w <= 0 || h <= 0) {
        c->x[0] = 0;
        return;
    }
    if (l) *l = 0;
    if (t) *t = 0;
    if (r) *r = w - 1;
    if (b) *b = h - 1;
    c->x[0] = 1;
}

// ------------------------------------------------------------------ Buffer (8-byte handle in the 2017 SDK)
typedef struct {
    uint64_t base, capacity;
    int32_t offset, size;
} StubBuffer;

static StubBuffer *buf_state(uint64_t guest, bool create) {
    if (!guest) return NULL;
    StubBuffer **p = (StubBuffer **)(uintptr_t)guest;
    if (!*p && create) *p = calloc(1, sizeof(StubBuffer));
    return *p;
}

HLE_FUNC("_ZN5movie6BufferC1Ev", stub_buf_ctor) {
    if (c->x[0]) *(StubBuffer **)(uintptr_t)c->x[0] = calloc(1, sizeof(StubBuffer));
    c->x[0] = 0;
}

HLE_FUNC("_ZN5movie6BufferD1Ev", stub_buf_dtor) {
    if (c->x[0]) {
        StubBuffer **p = (StubBuffer **)(uintptr_t)c->x[0];
        free(*p);
        *p = NULL;
    }
    c->x[0] = 0;
}

HLE_FUNC("_ZN5movie6Buffer4BaseEv", stub_buf_base) {
    StubBuffer *b = buf_state(c->x[0], true);
    c->x[0] = b ? b->base : 0;
}

HLE_FUNC("_ZN5movie6Buffer4SizeEv", stub_buf_size) {
    StubBuffer *b = buf_state(c->x[0], true);
    c->x[0] = b ? (uint32_t)b->size : 0;
}

HLE_FUNC("_ZN5movie6Buffer6OffsetEv", stub_buf_offset) {
    StubBuffer *b = buf_state(c->x[0], true);
    c->x[0] = b ? (uint32_t)b->offset : 0;
}

HLE_FUNC("_ZN5movie6Buffer8CapacityEv", stub_buf_capacity) {
    StubBuffer *b = buf_state(c->x[0], true);
    c->x[0] = b ? b->capacity : 0;
}

HLE_FUNC("_ZN5movie6Buffer18SetDataAndCapacityEPvm", stub_buf_set_data) {
    StubBuffer *b = buf_state(c->x[0], true);
    if (b) {
        b->base = c->x[1];
        b->capacity = c->x[2];
    }
    c->x[0] = 0;
}

HLE_FUNC("_ZN5movie6Buffer8SetRangeEii", stub_buf_set_range) {
    StubBuffer *b = buf_state(c->x[0], true);
    if (b) {
        b->offset = (int32_t)c->x[1];
        b->size = (int32_t)c->x[2];
    }
    c->x[0] = 0;
}

// ------------------------------------------------------------------ shared state and helpers
static pthread_mutex_t g_lock = PTHREAD_MUTEX_INITIALIZER;
static uint64_t g_ex_vt, g_dec_vt;
static uint8_t *g_in_scratch, *g_out_scratch;
static int g_log_budget = 16;  // detailed per-movie lines; keep logs bounded on the title loop

static bool stub_log(const char *line) {
    if (__atomic_load_n(&g_log_budget, __ATOMIC_RELAXED) <= 0) return false;
    __atomic_fetch_sub(&g_log_budget, 1, __ATOMIC_RELAXED);
    LOG("%s\n", line);
    return true;
}

// Guest calls from inside HLE: preserve the caller's general registers and flags.
static void guest_event(Cpu *c, const char *sym, uint64_t event) {
    if (!event) return;
    uint64_t saved_x[32], saved_nzcv = c->nzcv, saved_sp = c->sp;
    memcpy(saved_x, c->x, sizeof saved_x);
    c->x[0] = event;
    guest_call(c, guest_sym(sym));
    memcpy(c->x, saved_x, sizeof saved_x);
    c->nzcv = saved_nzcv;
    c->sp = saved_sp;
}

static void signal_event(Cpu *c, uint64_t event) {
    guest_event(c, "_ZN2nn2os11SignalEventEPNS0_9EventTypeE", event);
}

static void clear_event(Cpu *c, uint64_t event) {
    guest_event(c, "_ZN2nn2os10ClearEventEPNS0_9EventTypeE", event);
}

static void ensure_scratch_locked(void) {
    if (!g_in_scratch) g_in_scratch = hle_alloc(STUB_IN_CAP);
    if (!g_out_scratch) g_out_scratch = hle_alloc(STUB_OUT_SCRATCH);
}

static uint64_t make_vtable_locked(HostFn *fns, int n, const char *prefix) {
    uint64_t *t = hle_alloc(64 * 8);
    char name[96];
    for (int i = 0; i < n; i++) {
        snprintf(name, sizeof name, "<movie-stub %s %d>", prefix, i);
        t[i] = hle_register(name, fns[i]);
    }
    return (uint64_t)(uintptr_t)t;
}

static void *self_state(Cpu *c) {
    uint64_t *self = (uint64_t *)(uintptr_t)c->x[0];
    return self ? (void *)(uintptr_t)self[1] : NULL;
}

static void stub_zero_slot(Cpu *c) { c->x[0] = 0; }

// ------------------------------------------------------------------ Extractor
typedef struct {
    int selected;
    bool data_set;
} StubExtractor;

static void ex_dtor(Cpu *c) {
    uint64_t *self = (uint64_t *)(uintptr_t)c->x[0];
    if (self) {
        StubExtractor *e = (StubExtractor *)(uintptr_t)self[1];
        self[1] = 0;
        free(e);
    }
    c->x[0] = 0;
}

static void ex_set_path(Cpu *c) {
    const char *path = (const char *)(uintptr_t)c->x[1];
    char line[256];
    snprintf(line, sizeof line, "[movie] stub SetDataSource(path): %s", path ? path : "(null)");
    stub_log(line);
    StubExtractor *e = self_state(c);
    if (e) e->data_set = true;
    c->x[0] = 0;
}

static void ex_set_mem(Cpu *c) {
    StubExtractor *e = self_state(c);
    if (e) e->data_set = true;
    char line[128];
    snprintf(line, sizeof line, "[movie] stub SetDataSource(mem, %zu bytes)", (size_t)c->x[2]);
    stub_log(line);
    c->x[0] = 0;
}

static void ex_track_count(Cpu *c) {
    if (c->x[1]) *(int32_t *)(uintptr_t)c->x[1] = 1;
    c->x[0] = 0;
}

static void ex_track_config(Cpu *c) {
    int track = (int)c->x[1];
    MediaData *m = md(c->x[2]);
    md_clear(m);
    if (track != 0) {
        c->x[0] = 1;
        return;
    }
    md_set_str(m, "mime", "video/avc");
    md_set_int(m, "width", STUB_WIDTH);
    md_set_int(m, "height", STUB_HEIGHT);
    md_set_int(m, "frame-rate", STUB_FPS);
    md_set_int(m, "durationUs", 1000);
    c->x[0] = 0;
}

static void ex_select_track(Cpu *c) {
    int track = (int)c->x[1];
    StubExtractor *e = self_state(c);
    if (e && track == 0) e->selected = track;
    c->x[0] = track == 0 ? 0 : 1;
}

static void ex_seek(Cpu *c) {
    (void)c;
    c->x[0] = 0;
}

static void ex_sample_track(Cpu *c) {
    if (c->x[1]) *(uint64_t *)(uintptr_t)c->x[1] = 0;
    c->x[0] = 0;
}

static void ex_read(Cpu *c) {
    // The synthetic stream ends immediately: the game turns this failure into flags=4 (EOS).
    StubBuffer *b = buf_state(c->x[1], true);
    if (b) {
        b->offset = 0;
        b->size = 0;
    }
    c->x[0] = 1;
}

static void ex_advance(Cpu *c) { c->x[0] = 0; }

static void ex_sample_time(Cpu *c) {
    if (c->x[1]) *(int64_t *)(uintptr_t)c->x[1] = 0;
    c->x[0] = 0;
}

static void ex_cached_duration(Cpu *c) {
    if (c->x[1]) *(uint64_t *)(uintptr_t)c->x[1] = 1;
    if (c->x[2]) *(int64_t *)(uintptr_t)c->x[2] = 1000;
    c->x[0] = 0;
}

HLE_FUNC("_ZN5movie9ExtractorC1ENS_13ContainerTypeE", stub_extractor_ctor) {
    pthread_mutex_lock(&g_lock);
    if (!g_ex_vt) {
        HostFn f[16] = {ex_dtor, ex_dtor, ex_set_path, ex_set_mem, ex_track_count, ex_track_config,
                        ex_select_track, stub_zero_slot, ex_seek, ex_sample_track, ex_read, ex_advance,
                        ex_sample_time, stub_zero_slot, ex_cached_duration, stub_zero_slot};
        g_ex_vt = make_vtable_locked(f, 16, "Extractor");
    }
    uint64_t vt = g_ex_vt;
    pthread_mutex_unlock(&g_lock);
    uint64_t *self = (uint64_t *)(uintptr_t)c->x[0];
    if (self) {
        self[0] = vt;
        self[1] = (uint64_t)(uintptr_t)calloc(1, sizeof(StubExtractor));
    }
    c->x[0] = 0;
}

// ------------------------------------------------------------------ Decoder
typedef struct StubDecoder {
    struct StubDecoder *next;
    int type;
    int out_fmt;
    bool video;
    bool configured;
    bool started;
    bool stopped;
    int width, height, stride, fps;
    uint32_t in_cap, out_cap;
    uint64_t events[4];
    bool ev0_signaled;  // video: deferred until GetOutputFormat (event 2 handled first)
    bool in_acquired;
    bool eos_queued;
    bool out_ready;
    bool out_delivered;
    int out_idx;
    int64_t out_time;
    uint32_t out_flags;
    int32_t out_size;
} StubDecoder;

static StubDecoder *g_decoders;  // kept until reboot: an event thread may still be inside a handler during Stop

static StubDecoder *dec_state(Cpu *c) { return self_state(c); }

static void dec_dtor(Cpu *c) {
    StubDecoder *d = dec_state(c);
    if (!d) {
        c->x[0] = 0;
        return;
    }
    uint64_t ev[4] = {0};
    bool do_clear = false;
    pthread_mutex_lock(&g_lock);
    d->started = false;
    if (!d->stopped) {
        d->stopped = true;
        memcpy(ev, d->events, sizeof ev);
        do_clear = true;
    }
    pthread_mutex_unlock(&g_lock);
    if (do_clear)
        for (int i = 0; i < 4; i++)
            clear_event(c, ev[i]);
    // d stays allocated until the reboot: the player's event thread may still call in while Stop unwinds.
    c->x[0] = 0;
}

static void dec_configure(Cpu *c) {
    StubDecoder *d = dec_state(c);
    MediaData *m = c->x[1] ? md(c->x[1]) : NULL;
    int w = md_get_int(m, "width", STUB_WIDTH);
    int h = md_get_int(m, "height", STUB_HEIGHT);
    int fps = md_get_int(m, "frame-rate", STUB_FPS);
    if (w <= 0) w = STUB_WIDTH;
    if (h <= 0) h = STUB_HEIGHT;
    if (fps <= 0) fps = STUB_FPS;
    pthread_mutex_lock(&g_lock);
    ensure_scratch_locked();
    if (d) {
        d->width = w;
        d->height = h;
        d->fps = fps;
        d->stride = (w + 255) & ~255;
        d->in_cap = STUB_IN_CAP;
        if (d->video) {
            uint64_t cap = (uint64_t)d->stride * (uint64_t)((h + 15) & ~15) * 3 / 2;
            if (cap > STUB_OUT_SCRATCH) cap = STUB_OUT_SCRATCH;
            d->out_cap = (uint32_t)cap;
        } else {
            d->out_cap = 64u << 10;
        }
        d->configured = true;
        d->stopped = false;
    }
    pthread_mutex_unlock(&g_lock);
    if (d) {
        char line[160];
        snprintf(line, sizeof line, "[movie] stub %s decoder configured: %dx%d (stride %d, out cap %u)",
                 d->video ? "video" : "audio", d->width, d->height, d->stride, d->out_cap);
        stub_log(line);
    }
    c->x[0] = d ? 0 : 1;
}

static void dec_register_events(Cpu *c) {
    StubDecoder *d = dec_state(c);
    pthread_mutex_lock(&g_lock);
    if (d) {
        if (c->x[1]) memcpy(d->events, (const void *)(uintptr_t)c->x[1], sizeof d->events);
        else memset(d->events, 0, sizeof d->events);
    }
    pthread_mutex_unlock(&g_lock);
    c->x[0] = 0;
}

static void dec_fill_output_format(StubDecoder *d, MediaData *m) {
    md_clear(m);
    if (!d) return;
    if (d->video) {
        md_set_str(m, "mime", "video/raw");
        md_set_int(m, "width", d->width);
        md_set_int(m, "height", d->height);
        md_set_int(m, "stride", d->stride);
        md_set_int(m, "nv12-y-stride", d->stride);
        md_set_int(m, "nv12-y-offset", 0);
        md_set_int(m, "nv12-uv-offset", d->stride * ((d->height + 15) & ~15));
        md_set_rect(m, "crop", 0, 0, d->width - 1, d->height - 1);
    } else {
        md_set_str(m, "mime", "audio/raw");
        md_set_int(m, "sample-rate", 48000);
        md_set_int(m, "channel-count", 2);
    }
}

static void dec_get_output_format(Cpu *c) {
    StubDecoder *d = dec_state(c);
    uint64_t ev0 = 0;
    pthread_mutex_lock(&g_lock);
    MediaData *m = c->x[1] ? md(c->x[1]) : NULL;
    dec_fill_output_format(d, m);
    if (d && d->video && d->started && !d->stopped && !d->ev0_signaled) {
        d->ev0_signaled = true;
        ev0 = d->events[0];
    }
    pthread_mutex_unlock(&g_lock);
    // Event 2 (output format changed) is handled on the player's event thread, which calls this before
    // allocating the NVN textures; signalling event 0 here makes the input/EOS chain start only after
    // that handler returns, so Stop always finds the textures allocated.
    if (ev0) signal_event(c, ev0);
    c->x[0] = 0;
}

static void dec_get_output_buffer_format(Cpu *c) {
    StubDecoder *d = dec_state(c);
    pthread_mutex_lock(&g_lock);
    MediaData *m = c->x[2] ? md(c->x[2]) : NULL;
    dec_fill_output_format(d, m);
    pthread_mutex_unlock(&g_lock);
    c->x[0] = 0;
}

static void dec_start(Cpu *c) {
    StubDecoder *d = dec_state(c);
    uint64_t ev0 = 0, ev2 = 0;
    bool video = false;
    pthread_mutex_lock(&g_lock);
    ensure_scratch_locked();
    if (d) {
        d->stopped = false;
        d->started = true;
        d->in_acquired = false;
        d->eos_queued = false;
        d->out_ready = false;
        d->out_delivered = false;
        d->out_flags = 0;
        d->out_size = 0;
        video = d->video;
        d->ev0_signaled = !video;  // video waits for GetOutputFormat (event 2 handler)
        ev0 = video ? 0 : d->events[0];
        ev2 = video ? d->events[2] : 0;
    }
    pthread_mutex_unlock(&g_lock);
    if (d) {
        char line[128];
        snprintf(line, sizeof line, "[movie] stub %s started: forcing end of stream", video ? "video" : "audio");
        stub_log(line);
    }
    if (ev0) signal_event(c, ev0);
    if (ev2) signal_event(c, ev2);  // video output format: allocates the renderer textures used by Stop
    c->x[0] = 0;
}

static void dec_stop(Cpu *c) {
    StubDecoder *d = dec_state(c);
    uint64_t ev[4] = {0};
    bool do_clear = false, video = false;
    pthread_mutex_lock(&g_lock);
    if (d) {
        d->started = false;
        video = d->video;
        d->out_ready = false;
        d->eos_queued = false;
        d->in_acquired = false;
        if (!d->stopped) {
            d->stopped = true;
            memcpy(ev, d->events, sizeof ev);
            do_clear = true;
        }
    }
    pthread_mutex_unlock(&g_lock);
    if (do_clear) {
        char line[128];
        snprintf(line, sizeof line, "[movie] stub %s stopped", video ? "video" : "audio");
        stub_log(line);
        for (int i = 0; i < 4; i++)
            clear_event(c, ev[i]);
    }
    c->x[0] = 0;
}

static void dec_acquire_input(Cpu *c) {
    StubDecoder *d = dec_state(c);
    bool ok = false;
    pthread_mutex_lock(&g_lock);
    if (d && !d->stopped && !d->in_acquired) {
        d->in_acquired = true;
        ok = true;
    }
    pthread_mutex_unlock(&g_lock);
    if (!ok) {
        c->x[0] = 1;
        return;
    }
    if (c->x[1]) *(int32_t *)(uintptr_t)c->x[1] = 0;
    if (c->x[2]) *(int32_t *)(uintptr_t)c->x[2] = 0;  // no other free input buffer
    c->x[0] = 0;
}

static void dec_get_input_buffer(Cpu *c) {
    int idx = (int)c->x[1];
    StubBuffer *b = buf_state(c->x[2], true);
    pthread_mutex_lock(&g_lock);
    ensure_scratch_locked();
    if (!b || idx != 0) {
        pthread_mutex_unlock(&g_lock);
        c->x[0] = 1;
        return;
    }
    memset(b, 0, sizeof *b);
    b->base = (uint64_t)(uintptr_t)g_in_scratch;
    b->capacity = STUB_IN_CAP;
    pthread_mutex_unlock(&g_lock);
    c->x[0] = 0;
}

static void dec_send_input(Cpu *c) {
    StubDecoder *d = dec_state(c);
    uint32_t flags = (uint32_t)c->x[5];
    uint64_t ev1 = 0;
    bool queued = false;
    pthread_mutex_lock(&g_lock);
    if (d && !d->stopped && (flags & MOVIE_EOS) && !d->eos_queued && !d->out_delivered) {
        d->eos_queued = true;
        d->in_acquired = false;
        d->out_ready = true;
        d->out_idx = 0;
        d->out_time = (int64_t)c->x[4];
        d->out_flags = MOVIE_EOS;
        d->out_size = 0;
        ev1 = d->events[1];
        queued = true;
    }
    pthread_mutex_unlock(&g_lock);
    if (queued) {
        char line[128];
        snprintf(line, sizeof line, "[movie] stub %s end of stream queued", d && d->video ? "video" : "audio");
        stub_log(line);
        // Do not re-signal event 0: the stream is done, no further input may be acquired.
        signal_event(c, ev1);
    }
    c->x[0] = 0;
}

static void dec_acquire_output(Cpu *c) {
    StubDecoder *d = dec_state(c);
    int idx = 0;
    int64_t time = 0;
    uint32_t flags = 0;
    pthread_mutex_lock(&g_lock);
    bool ok = d && !d->stopped && d->out_ready && !d->out_delivered;
    if (ok) {
        idx = d->out_idx;
        time = d->out_time;
        flags = d->out_flags;
        d->out_ready = false;
        d->out_delivered = true;
    }
    pthread_mutex_unlock(&g_lock);
    if (!ok) {
        c->x[0] = 1;
        return;
    }
    if (c->x[1]) *(int32_t *)(uintptr_t)c->x[1] = idx;
    if (c->x[2]) *(int64_t *)(uintptr_t)c->x[2] = time;
    if (c->x[3]) *(uint32_t *)(uintptr_t)c->x[3] = flags;
    if (c->x[4]) *(int32_t *)(uintptr_t)c->x[4] = 0;
    c->x[0] = 0;
}

static void dec_get_output_buffer(Cpu *c) {
    int idx = (int)c->x[1];
    StubDecoder *d = dec_state(c);
    StubBuffer *b = buf_state(c->x[2], true);
    pthread_mutex_lock(&g_lock);
    ensure_scratch_locked();
    if (!b || !d || idx != 0) {
        pthread_mutex_unlock(&g_lock);
        c->x[0] = 1;
        return;
    }
    memset(b, 0, sizeof *b);
    b->base = (uint64_t)(uintptr_t)g_out_scratch;
    b->capacity = d->out_cap ? d->out_cap : STUB_OUT_SCRATCH;
    b->size = d->out_size;
    pthread_mutex_unlock(&g_lock);
    c->x[0] = 0;
}

static void dec_get_output_buffer_size(Cpu *c) {
    StubDecoder *d = dec_state(c);
    pthread_mutex_lock(&g_lock);
    uint32_t cap = d ? d->out_cap : 0;
    bool video = d ? d->video : true;
    pthread_mutex_unlock(&g_lock);
    if (c->x[1]) *(int32_t *)(uintptr_t)c->x[1] = (int32_t)cap;
    if (c->x[2]) *(int32_t *)(uintptr_t)c->x[2] = video ? 32 : 2;
    c->x[0] = 0;
}

static void dec_release_output(Cpu *c) {
    StubDecoder *d = dec_state(c);
    pthread_mutex_lock(&g_lock);
    if (d) {
        d->out_ready = false;
    }
    pthread_mutex_unlock(&g_lock);
    c->x[0] = 0;
}

HLE_FUNC("_ZN5movie7DecoderC1ENS_11DecoderTypeENS_19DecoderOutputFormatE", stub_decoder_ctor) {
    pthread_mutex_lock(&g_lock);
    if (!g_dec_vt) {
        HostFn f[19] = {dec_dtor, dec_dtor, dec_configure, dec_register_events, dec_get_output_format,
                        dec_start, dec_stop, stub_zero_slot, stub_zero_slot, dec_acquire_input,
                        dec_get_input_buffer, dec_send_input, dec_acquire_output, dec_get_output_buffer,
                        dec_get_output_buffer_size, dec_release_output, stub_zero_slot, stub_zero_slot,
                        dec_get_output_buffer_format};
        g_dec_vt = make_vtable_locked(f, 19, "Decoder");
    }
    ensure_scratch_locked();
    uint64_t vt = g_dec_vt;
    pthread_mutex_unlock(&g_lock);

    uint64_t *self = (uint64_t *)(uintptr_t)c->x[0];
    int type = (int)c->x[1];
    int out_fmt = (int)c->x[2];
    StubDecoder *d = calloc(1, sizeof(StubDecoder));
    if (d) {
        d->type = type;
        d->out_fmt = out_fmt;
        d->video = type >= 1 && type <= 3;
        d->width = STUB_WIDTH;
        d->height = STUB_HEIGHT;
        d->stride = STUB_STRIDE;
        d->fps = STUB_FPS;
        d->in_cap = STUB_IN_CAP;
        d->out_cap = (uint32_t)(STUB_STRIDE * ((STUB_HEIGHT + 15) & ~15) * 3 / 2);
    }
    if (d) {
        pthread_mutex_lock(&g_lock);
        d->next = g_decoders;
        g_decoders = d;
        pthread_mutex_unlock(&g_lock);
    }
    if (self) {
        self[0] = vt;
        self[1] = (uint64_t)(uintptr_t)d;
    }
    char line[128];
    snprintf(line, sizeof line, "[movie] stub Decoder created (type %d, output format %d, %s)",
             type, out_fmt, d && d->video ? "video" : "audio");
    stub_log(line);
    c->x[0] = 0;
}

// ------------------------------------------------------------------ codec configuration helpers
HLE_FUNC("_ZN5movie12SetAllocatorEPFPvmmS0_EPFvS0_S0_EPFS0_S0_mS0_ES0_", stub_set_allocator) {
    c->x[0] = 0;
}

static void fill_codec_config(uint64_t md_obj, const char *mime, int w, int h, int fps) {
    MediaData *m = md_obj ? md(md_obj) : NULL;
    if (!m) return;
    md_clear(m);
    md_set_str(m, "mime", mime);
    md_set_int(m, "width", w > 0 ? w : STUB_WIDTH);
    md_set_int(m, "height", h > 0 ? h : STUB_HEIGHT);
    md_set_int(m, "frame-rate", fps > 0 ? fps : STUB_FPS);
}

HLE_FUNC("_ZN5movie33CreateVp8DecoderConfigurationDataEiiiPNS_9MediaDataE", stub_vp8_config) {
    fill_codec_config(c->x[3], "video/x-vnd.on2.vp8", (int)c->x[0], (int)c->x[1], (int)c->x[2]);
    c->x[0] = 0;
}

HLE_FUNC("_ZN5movie33CreateVp9DecoderConfigurationDataEiiiPNS_9MediaDataE", stub_vp9_config) {
    fill_codec_config(c->x[3], "video/x-vnd.on2.vp9", (int)c->x[0], (int)c->x[1], (int)c->x[2]);
    c->x[0] = 0;
}

HLE_FUNC("_ZN5movie34CreateH264DecoderConfigurationDataEPKhmS1_mPNS_9MediaDataE", stub_h264_config) {
    fill_codec_config(c->x[4], "video/avc", STUB_WIDTH, STUB_HEIGHT, STUB_FPS);
    c->x[0] = 0;
}

// The parser path (CreateH264... + these helpers) is not used by the main 1.2 startup
// movie path, which reads tracks through GetTrackConfiguration; keep them safe if called.
HLE_FUNC("_ZN5movie37GetH264NalUnitStartPositionAndNalSizeEPPhPmS1_S2_", stub_h264_nal) {
    c->x[0] = 0;  // no NAL unit found
}

HLE_FUNC("_ZN5movie37GetH264PropertiresFromSeqParamSetDataEPKhmPiS2_Pd", stub_h264_props) {
    if (c->x[2]) *(int32_t *)(uintptr_t)c->x[2] = STUB_WIDTH;
    if (c->x[3]) *(int32_t *)(uintptr_t)c->x[3] = STUB_HEIGHT;
    if (c->x[4]) *(double *)(uintptr_t)c->x[4] = (double)STUB_FPS;
    c->x[0] = 0;
}

// Reboot: the HLE heap (vtables and scratch) starts over.
RT_ON_RESET(movie_stub_reset) {
    pthread_mutex_lock(&g_lock);
    g_ex_vt = g_dec_vt = 0;
    g_in_scratch = g_out_scratch = NULL;
    for (StubDecoder *d = g_decoders, *next; d; d = next) {
        next = d->next;
        free(d);
    }
    g_decoders = NULL;
    __atomic_store_n(&g_log_budget, 16, __ATOMIC_RELAXED);
    pthread_mutex_unlock(&g_lock);
}
