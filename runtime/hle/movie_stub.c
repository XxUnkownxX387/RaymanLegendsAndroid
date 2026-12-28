// movie:: (nnMedia) implemented with FFmpeg: an Android MediaExtractor/MediaCodec-style API.
// The game owns the objects (vtable at +0); we keep host state at +8.
//
// Extractor slots: 2 SetDataSource(const char* path), 4 GetTrackCount(int*), 5 GetTrackConfiguration(int, MediaData*),
//   6 SelectTrack(int), 9 GetSampleTrackIndex(size_t*), 10 Read(Buffer*), 11 Advance(), 12 GetSampleTime(int64*),
//   15 SetDataSource(DataSource*, const char* path) (2019 SDK only: RLG1's 2017 one ends at 13; the slots it has are
//   the same, read from both SDKs' vtables).
// Decoder slots: 2 Configure(MediaData*), 3 RegisterClientEvents(EventType*[4]), 4 GetOutputFormat(MediaData*),
//   6 Start, 9 AcquireInputBufferIndex(int*, int*), 10 GetInputBuffer(int, Buffer*),
//   11 SendInputBufferForDecode(int, int off, int size, int64 time, uint32 flags),
//   12 AcquireOutputBufferIndex(int*, int64*, uint32*, int*), 13 GetOutputBuffer(int, Buffer*),
//   15 ReleaseOutputBufferIndex(int), 18 GetOutputBufferFormat(int, MediaData*).
#include <dirent.h>
#include <stdarg.h>
#include <sys/syscall.h>
#include "kernel.h"
#include <pthread.h>
#include <stdlib.h>
#include <string.h>
#include <strings.h>
#include <unistd.h>

#include "../hle.h"
#include "../settings.h"

#define MOVIE_EOS 4u

// ------------------------------------------------------------------ MediaData (8-byte handle)
typedef struct { char *key; char *sval; int64_t ival; bool is_str; } MdEntry;
typedef struct { MdEntry e[32]; int n; void *codecpar; } MediaData;

static MediaData *md(uint64_t guest) {
    MediaData **p = (MediaData **)(uintptr_t)guest;
    if (!*p) *p = calloc(1, sizeof(MediaData));
    return *p;
}
static void md_clear(MediaData *m) {
    for (int i = 0; i < m->n; i++) { free(m->e[i].key); free(m->e[i].sval); }
    m->n = 0;
    m->codecpar = NULL;
}
static MdEntry *md_slot(MediaData *m, const char *k) {
    for (int i = 0; i < m->n; i++) if (!strcmp(m->e[i].key, k)) return &m->e[i];
    if (m->n == 32) return NULL;
    MdEntry *e = &m->e[m->n++];
    memset(e, 0, sizeof *e);
    e->key = strdup(k);
    return e;
}
static void md_set_int(MediaData *m, const char *k, int64_t v) { MdEntry *e = md_slot(m, k); if (e) { e->ival = v; e->is_str = false; } }
static void md_set_str(MediaData *m, const char *k, const char *v) {
    MdEntry *e = md_slot(m, k);
    if (e) { free(e->sval); e->sval = strdup(v); e->is_str = true; }
}

HLE_FUNC("_ZN5movie9MediaDataC1Ev", md_ctor) { *(uint64_t *)(uintptr_t)c->x[0] = (uint64_t)(uintptr_t)calloc(1, sizeof(MediaData)); }
HLE_FUNC("_ZN5movie9MediaDataC1ERKS0_", md_copy) {
    MediaData *src = md(c->x[1]), *dst = calloc(1, sizeof(MediaData));
    for (int i = 0; i < src->n; i++) {
        dst->e[i].key = strdup(src->e[i].key);
        dst->e[i].sval = src->e[i].sval ? strdup(src->e[i].sval) : NULL;
        dst->e[i].ival = src->e[i].ival;
        dst->e[i].is_str = src->e[i].is_str;
    }
    dst->n = src->n;
    dst->codecpar = src->codecpar;
    *(uint64_t *)(uintptr_t)c->x[0] = (uint64_t)(uintptr_t)dst;
}
HLE_FUNC("_ZN5movie9MediaDataD1Ev", md_dtor) {
    MediaData *m = *(MediaData **)(uintptr_t)c->x[0];
    if (m) { md_clear(m); free(m); }
    *(uint64_t *)(uintptr_t)c->x[0] = 0;
}
HLE_FUNC("_ZN5movie9MediaData5ClearEv", md_clear_hle) { md_clear(md(c->x[0])); }
HLE_FUNC("_ZNK5movie9MediaData9FindInt32EPKcPi", md_find_int32) {
    MediaData *m = md(c->x[0]);
    const char *k = (const char *)(uintptr_t)c->x[1];
    for (int i = 0; i < m->n; i++)
        if (!m->e[i].is_str && !strcmp(m->e[i].key, k)) { *(int32_t *)(uintptr_t)c->x[2] = (int32_t)m->e[i].ival; c->x[0] = 1; return; }
    c->x[0] = 0;
}
HLE_FUNC("_ZNK5movie9MediaData10FindStringEPKcPS2_", md_find_string) {
    MediaData *m = md(c->x[0]);
    const char *k = (const char *)(uintptr_t)c->x[1];
    for (int i = 0; i < m->n; i++)
        if (m->e[i].is_str && !strcmp(m->e[i].key, k)) { *(uint64_t *)(uintptr_t)c->x[2] = (uint64_t)(uintptr_t)m->e[i].sval; c->x[0] = 1; return; }
    c->x[0] = 0;
}
// FindRect(key, left, top, right, bottom) (RLG1's 2017 SDK; Android's MediaFormat "crop"): the whole picture, from
// the format's width / height, when there is one
HLE_FUNC("_ZNK5movie9MediaData8FindRectEPKcPiS3_S3_S3_", md_find_rect) {
    MediaData *m = md(c->x[0]);
    int64_t w = -1, h = -1;
    for (int i = 0; i < m->n; i++) {
        if (m->e[i].is_str) continue;
        if (!strcmp(m->e[i].key, "width")) w = m->e[i].ival;
        if (!strcmp(m->e[i].key, "height")) h = m->e[i].ival;
    }
    if (w <= 0 || h <= 0) { c->x[0] = 0; return; }
    *(int32_t *)(uintptr_t)c->x[2] = 0, *(int32_t *)(uintptr_t)c->x[3] = 0;
    *(int32_t *)(uintptr_t)c->x[4] = (int32_t)w - 1, *(int32_t *)(uintptr_t)c->x[5] = (int32_t)h - 1;
    c->x[0] = 1;
}

// ------------------------------------------------------------------ Buffer (8-byte handle in the 2017 SDK, 0x40 in 2019's)
typedef struct {
    uint64_t base, capacity;
    int32_t offset, size;
    int64_t i64;
    uint32_t u32;
    int32_t i32;
} MBuffer;

static MBuffer *mbuf(uint64_t guest) {
    MBuffer **p = (MBuffer **)(uintptr_t)guest;
    if (!*p) *p = calloc(1, sizeof(MBuffer));
    return *p;
}
#define BUF(x) mbuf(x)

HLE_FUNC("_ZN5movie6BufferC1Ev", buf_ctor) { *(MBuffer **)(uintptr_t)c->x[0] = calloc(1, sizeof(MBuffer)); }
HLE_FUNC("_ZN5movie6BufferC2Ev", buf_ctor_c2) { buf_ctor(c); }
HLE_FUNC("_ZN5movie6BufferC1EPvm", buf_ctor_ext) {
    MBuffer *b = calloc(1, sizeof(MBuffer));
    b->base = c->x[1];
    b->capacity = c->x[2];
    b->size = (int32_t)c->x[2];
    *(MBuffer **)(uintptr_t)c->x[0] = b;
}
HLE_FUNC("_ZN5movie6BufferC2EPvm", buf_ctor_ext_c2) { buf_ctor_ext(c); }
HLE_FUNC("_ZN5movie6BufferC1Em", buf_ctor_alloc) {
    MBuffer *b = calloc(1, sizeof(MBuffer));
    b->base = (uint64_t)(uintptr_t)calloc(1, c->x[1] + 64);
    b->capacity = c->x[1];
    b->size = (int32_t)c->x[1];
    *(MBuffer **)(uintptr_t)c->x[0] = b;
}
HLE_FUNC("_ZN5movie6BufferC2Em", buf_ctor_alloc_c2) { buf_ctor_alloc(c); }
HLE_FUNC("_ZN5movie6BufferC1ERKS0_", buf_copy) {
    MBuffer *b = calloc(1, sizeof(MBuffer));
    *b = *BUF(c->x[1]);
    *(MBuffer **)(uintptr_t)c->x[0] = b;
}
HLE_FUNC("_ZN5movie6BufferC2ERKS0_", buf_copy_c2) { buf_copy(c); }
HLE_FUNC("_ZN5movie6BufferaSERKS0_", buf_assign) { *BUF(c->x[0]) = *BUF(c->x[1]); }
HLE_FUNC("_ZN5movie6BufferD1Ev", buf_dtor) {
    free(*(MBuffer **)(uintptr_t)c->x[0]);
    *(uint64_t *)(uintptr_t)c->x[0] = 0;
}
HLE_FUNC("_ZN5movie6BufferD2Ev", buf_dtor_d2) { buf_dtor(c); }
HLE_FUNC("_ZNK5movie6Buffer4BaseEv", buf_base) { c->x[0] = BUF(c->x[0])->base; }
HLE_FUNC("_ZNK5movie6Buffer4DataEv", buf_data) { MBuffer *b = BUF(c->x[0]); c->x[0] = b->base + (uint64_t)(b->offset > 0 ? b->offset : 0); }
HLE_FUNC("_ZNK5movie6Buffer4SizeEv", buf_size) { c->x[0] = (uint32_t)BUF(c->x[0])->size; }
HLE_FUNC("_ZNK5movie6Buffer6OffsetEv", buf_offset) { c->x[0] = (uint32_t)BUF(c->x[0])->offset; }
HLE_FUNC("_ZNK5movie6Buffer8CapacityEv", buf_capacity) { c->x[0] = BUF(c->x[0])->capacity; }
// (RLG1's 2017 SDK: the same, not const)
HLE_FUNC("_ZN5movie6Buffer4BaseEv", buf_base_old) { buf_base(c); }
HLE_FUNC("_ZN5movie6Buffer4DataEv", buf_data_old) { buf_data(c); }
HLE_FUNC("_ZN5movie6Buffer4SizeEv", buf_size_old) { buf_size(c); }
HLE_FUNC("_ZN5movie6Buffer6OffsetEv", buf_offset_old) { buf_offset(c); }
HLE_FUNC("_ZN5movie6Buffer8CapacityEv", buf_capacity_old) { buf_capacity(c); }
HLE_FUNC("_ZN5movie6Buffer11SetCapacityEm", buf_set_cap) { BUF(c->x[0])->capacity = c->x[1]; }
HLE_FUNC("_ZN5movie6Buffer8SetRangeEii", buf_set_range) { BUF(c->x[0])->offset = (int32_t)c->x[1]; BUF(c->x[0])->size = (int32_t)c->x[2]; }
HLE_FUNC("_ZN5movie6Buffer18SetDataAndCapacityEPvm", buf_set_data) {
    MBuffer *b = BUF(c->x[0]);
    b->base = c->x[1];
    b->capacity = c->x[2];
}
HLE_FUNC("_ZN5movie6Buffer12SetInt64DataEl", buf_set_i64) { BUF(c->x[0])->i64 = (int64_t)c->x[1]; }
HLE_FUNC("_ZNK5movie6Buffer12GetInt64DataEv", buf_get_i64) { c->x[0] = (uint64_t)BUF(c->x[0])->i64; }
HLE_FUNC("_ZN5movie6Buffer12GetInt64DataEv", buf_get_i64_old) { buf_get_i64(c); }
HLE_FUNC("_ZN5movie6Buffer13SetUint32DataEj", buf_set_u32) { BUF(c->x[0])->u32 = (uint32_t)c->x[1]; }
HLE_FUNC("_ZNK5movie6Buffer13GetUint32DataEv", buf_get_u32) { c->x[0] = BUF(c->x[0])->u32; }
HLE_FUNC("_ZN5movie6Buffer13GetUint32DataEv", buf_get_u32_old) { buf_get_u32(c); }
HLE_FUNC("_ZN5movie6Buffer12SetInt32DataEi", buf_set_i32) { BUF(c->x[0])->i32 = (int32_t)c->x[1]; }
HLE_FUNC("_ZNK5movie6Buffer12GetInt32DataEv", buf_get_i32) { c->x[0] = (uint32_t)BUF(c->x[0])->i32; }
HLE_FUNC("_ZN5movie6Buffer12GetInt32DataEv", buf_get_i32_old) { buf_get_i32(c); }

HLE_FUNC("_ZN5movie12SetAllocatorEPFPvmmS0_EPFvS0_S0_EPFS0_S0_mS0_ES0_", movie_set_allocator) { (void)c; }
HLE_FUNC("_ZN5movie17SetThreadPriorityEi", movie_set_thread_priority) { (void)c; }
HLE_FUNC("_ZN5movie17GetThreadPriorityEv", movie_get_thread_priority) { c->x[0] = 16; }

// ------------------------------------------------------------------ Extractor / Decoder stubs (no FFmpeg)
// The objects are constructed with a vtable and a state pointer; every virtual method
// logs "[movie] ..." and fails (c->x[0]=1), except the destructors (c->x[0]=0).
typedef struct { int unused; } ExtractorState;
typedef struct { int unused; } DecoderState;

static void *self_state(Cpu *c) { return (void *)(uintptr_t)((uint64_t *)(uintptr_t)c->x[0])[1]; }

static void movie_stub_slot(Cpu *c) {
    LOG("[movie] unimplemented virtual (lr=%llx)", (unsigned long long)c->x[30]);
    c->x[0] = 1;
}
static void movie_stub_dtor(Cpu *c) {
    LOG("[movie] destructor");
    c->x[0] = 0;
}

static void ex_dtor(Cpu *c) {
    void *e = self_state(c);
    if (e) free(e);
    movie_stub_dtor(c);
}
static void ex_set_data_source_path(Cpu *c) { movie_stub_slot(c); }
static void ex_set_data_source_mem(Cpu *c) { movie_stub_slot(c); }
static void ex_get_track_count(Cpu *c) { LOG("[movie] ex_get_track_count"); c->x[0] = 0; }
static void ex_get_track_config(Cpu *c) { movie_stub_slot(c); }
static void ex_select_track(Cpu *c) { LOG("[movie] ex_select_track"); c->x[0] = 0; }
static void ex_seek(Cpu *c) { movie_stub_slot(c); }
static void ex_get_sample_track(Cpu *c) { movie_stub_slot(c); }
static void ex_read(Cpu *c) { movie_stub_slot(c); }
static void ex_advance(Cpu *c) { LOG("[movie] ex_advance"); c->x[0] = 0; }
static void ex_get_sample_time(Cpu *c) { movie_stub_slot(c); }
static void ex_cached_duration(Cpu *c) { movie_stub_slot(c); }
static void ex_set_data_source(Cpu *c) { movie_stub_slot(c); }

HLE_FUNC("_ZN5movie9ExtractorC1ENS_13ContainerTypeE", movie_extractor_ctor) {
    uint64_t *self = (uint64_t *)(uintptr_t)c->x[0];
    HostFn f[16] = {ex_dtor, ex_dtor, ex_set_data_source_path, ex_set_data_source_mem,
                    ex_get_track_count, ex_get_track_config, ex_select_track, movie_stub_slot,
                    ex_seek, ex_get_sample_track, ex_read, ex_advance, ex_get_sample_time,
                    movie_stub_slot, ex_cached_duration, ex_set_data_source};
    uint64_t *vt = (uint64_t *)calloc(16, sizeof(uint64_t));
    for (int i = 0; i < 16; i++) vt[i] = (uint64_t)(uintptr_t)f[i];
    self[0] = (uint64_t)(uintptr_t)vt;
    ExtractorState *e = calloc(1, sizeof(ExtractorState));
    self[1] = (uint64_t)(uintptr_t)e;
}

static void dec_dtor(Cpu *c) {
    void *d = self_state(c);
    if (d) free(d);
    movie_stub_dtor(c);
}
static void dec_configure(Cpu *c) { movie_stub_slot(c); }
static void dec_register_events(Cpu *c) { movie_stub_slot(c); }
static void dec_get_output_format(Cpu *c) { movie_stub_slot(c); }
static void dec_start(Cpu *c) { movie_stub_slot(c); }
static void dec_stop(Cpu *c) { movie_stub_slot(c); }
static void dec_acquire_input(Cpu *c) { movie_stub_slot(c); }
static void dec_get_input_buffer(Cpu *c) { movie_stub_slot(c); }
static void dec_send_input(Cpu *c) { movie_stub_slot(c); }
static void dec_acquire_output(Cpu *c) { movie_stub_slot(c); }
static void dec_get_output_buffer(Cpu *c) { movie_stub_slot(c); }
static void dec_get_counts(Cpu *c) { movie_stub_slot(c); }
static void dec_release_output(Cpu *c) { movie_stub_slot(c); }
static void dec_get_output_buffer_format(Cpu *c) { movie_stub_slot(c); }

HLE_FUNC("_ZN5movie7DecoderC1ENS_11DecoderTypeENS_19DecoderOutputFormatENS_11DecoderModeEi", movie_decoder_ctor) {
    uint64_t *self = (uint64_t *)(uintptr_t)c->x[0];
    HostFn f[19] = {dec_dtor, dec_dtor, dec_configure, dec_register_events, dec_get_output_format,
                    dec_start, dec_stop, movie_stub_slot, movie_stub_slot, dec_acquire_input,
                    dec_get_input_buffer, dec_send_input, dec_acquire_output, dec_get_output_buffer,
                    dec_get_counts, dec_release_output, movie_stub_slot, movie_stub_slot, dec_get_output_buffer_format};
    uint64_t *vt = (uint64_t *)calloc(19, sizeof(uint64_t));
    for (int i = 0; i < 19; i++) vt[i] = (uint64_t)(uintptr_t)f[i];
    self[0] = (uint64_t)(uintptr_t)vt;
    DecoderState *d = calloc(1, sizeof(DecoderState));
    self[1] = (uint64_t)(uintptr_t)d;
}
HLE_FUNC("_ZN5movie7DecoderC1ENS_11DecoderTypeENS_19DecoderOutputFormatE", movie_decoder_ctor_old) { movie_decoder_ctor(c); }
