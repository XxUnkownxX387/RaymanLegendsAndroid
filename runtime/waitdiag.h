// Pure wait diagnostics model (WAITDIAG v2).
//
// This header has no runtime dependencies beyond libc so the same classification, aggregation and
// text formatting code can be tested on the host with simulated events (tests/waitdiag_sim.c) and
// used by runtime/kernel.c.  All functions are static inline.
#pragma once

#include <stdarg.h>
#include <stddef.h>
#include <stdint.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>

#define WAITDIAG_MAX_HANDLES 8

// Block kind values: FrameDiagBlock + 1, 0 = none/unknown.
enum {
    WAITDIAG_BLOCK_UNKNOWN = 0,
    WAITDIAG_BLOCK_KWAIT_SYNC = 1,
    WAITDIAG_BLOCK_KWAIT_MUTEX = 2,
    WAITDIAG_BLOCK_KWAIT_CONDVAR = 3,
    WAITDIAG_BLOCK_KWAIT_ARBITER = 4,
    WAITDIAG_BLOCK_SLEEP = 5,
    WAITDIAG_BLOCK_CORE0 = 6,
    WAITDIAG_BLOCK_HOST = 7,
    WAITDIAG_BLOCK_GRID = 8,
    WAITDIAG_BLOCK_COUNT = 9
};

typedef enum {
    WAITDIAG_CAUSE_THIS_QUEUE = 0,   // cette file
    WAITDIAG_CAUSE_OTHER_WAIT = 1,   // autre attente
    WAITDIAG_CAUSE_COMPUTE = 2,      // calcul
    WAITDIAG_CAUSE_GPU = 3,          // GPU
    WAITDIAG_CAUSE_UNKNOWN = 4,      // inconnu
    WAITDIAG_CAUSE_COUNT = 5
} WaitDiagCause;

static inline const char *waitdiag_block_name(uint32_t kind) {
    static const char *const names[WAITDIAG_BLOCK_COUNT] = {
        "none", "sync", "mutex", "condvar", "arbiter", "sleep", "core0", "host", "grid"
    };
    return kind < WAITDIAG_BLOCK_COUNT ? names[kind] : "unknown";
}

static inline const char *waitdiag_cause_slug(WaitDiagCause c) {
    static const char *const names[WAITDIAG_CAUSE_COUNT] = {
        "cette_file", "autre_attente", "calcul", "GPU", "inconnu"
    };
    return (unsigned)c < WAITDIAG_CAUSE_COUNT ? names[c] : "inconnu";
}

// Sleep event (game thread sleeps and any other thread's SleepThread).
typedef struct {
    uint64_t req_ns;
    uint64_t actual_ns;
    uint64_t lr;
    uint64_t lr2;
    uint64_t tid;
    uint64_t frame;
    uint32_t game;
    int32_t game_queue_empty;   // -1=unknown, 0=non-empty, 1=empty
    uint64_t game_queue_addr;
} WaitDiagSleepEvent;

typedef struct {
    uint32_t handles[WAITDIAG_MAX_HANDLES];
    int count;
    int64_t timeout_ns;
    uint64_t lr;
    uint64_t lr2;
    uint64_t wait_ns;
    uint64_t tid;
    uint64_t frame;
    uint32_t signaled_by;
    uint32_t game;
} WaitDiagSyncEvent;

// Push into the game's intrusive lock-free queue (custom 0xa0cbf8 in main).
typedef struct {
    uint64_t timestamp_ns;
    uint64_t frame;
    uint64_t queue_addr;
    uint64_t node;
    uint64_t sender_tid;
    uint64_t sender_lr;
    uint32_t sender_blocked_kind;
    uint64_t sender_blocked_ns;
    uint64_t sender_blocked_age_ns;
} WaitDiagSendEvent;

// Pop from the queue (custom 0xa0cc68 in main); matched with the push of the same node.
typedef struct {
    uint64_t timestamp_ns;
    uint64_t frame;
    uint64_t queue_addr;
    uint64_t node;
    uint64_t sender_tid;
    uint64_t sender_lr;
    uint64_t latency_ns;
    uint32_t matched;
} WaitDiagReceiveEvent;

// JobThreads measurement: every executed job is captured as a raw event with its guest function
// address, wall duration, blocked time by cause and execution time (wall - blocked).  Normal frames
// drop the raw events; a hitch > 50 ms keeps only the top WAITDIAG_JOB_TOP functions by total time.
#define WAITDIAG_JOB_TOP 10

typedef struct {
    uint64_t frame;
    uint64_t func_addr;
    uint64_t tid;
    uint64_t actual_ns;
    uint64_t exec_ns;
    uint64_t blocked_ns;
    uint64_t blocked_kind_ns[WAITDIAG_BLOCK_COUNT];  // indexed by WAITDIAG_BLOCK_*
} WaitDiagJobEvent;

typedef struct {
    uint64_t func_addr;
    uint64_t count;
    uint64_t actual_ns;
    uint64_t exec_ns;
    uint64_t blocked_ns;
    uint64_t max_actual_ns;
    uint64_t max_blocked_ns;
    uint64_t blocked_kind_ns[WAITDIAG_BLOCK_COUNT];
    uint32_t max_blocked_kind;
} WaitDiagJobTop;

typedef struct {
    uint64_t frame;
    uint64_t period_ns;
    uint64_t game_sleep_ns;
    int32_t qempty_dominant;       // -1=unknown, 0=non-empty, 1=empty
    uint32_t sends_during_hitch;
    uint64_t game_queue_addr;
    uint64_t sender_tid;
    uint64_t sender_lr;
    uint32_t sender_blocked_kind;
    uint32_t latency_known;
    uint64_t sender_blocked_ns;
    uint64_t sender_blocked_age_ns;
    uint64_t send_receive_latency_ns;
    char frame_cause[32];
    WaitDiagCause cause;
    uint64_t jobs_count;
    uint64_t jobs_total_ns;
    uint64_t jobs_exec_ns;
    uint64_t jobs_blocked_ns;
    uint32_t job_top_count;
    WaitDiagJobTop job_top[WAITDIAG_JOB_TOP];
} WaitDiagHitch;

typedef struct {
    uint64_t tid;
    uint64_t lr;
    uint64_t sends;
    uint64_t sends_hitch;
    uint64_t normal_count;
    uint64_t normal_sum_ns;
    uint64_t normal_max_ns;
    uint64_t hitch_count;
    uint64_t hitch_sum_ns;
    uint64_t hitch_max_ns;
    uint64_t last_send_ns;
    uint32_t has_last_send;
    uint32_t max_blocked_kind;
    uint64_t max_blocked_ns;
} WaitDiagSender;

typedef struct {
    WaitDiagHitch *hitches;
    uint32_t hitch_count;
    uint32_t hitch_cap;
    uint64_t hitches_seen;
    WaitDiagSender *senders;
    uint32_t sender_count;
    uint32_t sender_cap;
    uint64_t sends_captured;
    uint64_t sends_to_game_queue;
    uint64_t receives_captured;
    uint64_t jobs_captured;
    // Experimental game-sleep shortening (independent of wait_diag): calls shortened at the
    // target LR, their total real wall duration and the longest single call.
    uint64_t sleep_short_count;
    uint64_t sleep_short_total_ns;
    uint64_t sleep_short_max_ns;
} WaitDiagSession;

// Single classification used by the hitch summary, cause totals and logs.
static inline WaitDiagCause waitdiag_classify(const char *frame_cause, uint64_t period_ns,
                                               uint64_t game_sleep_ns, int32_t qempty_dominant) {
    const char *fc = frame_cause ? frame_cause : "";
    if (!strcmp(fc, "queue_empty")) return WAITDIAG_CAUSE_THIS_QUEUE;
    if (!strcmp(fc, "gpu") || !strcmp(fc, "shader") || !strcmp(fc, "texture"))
        return WAITDIAG_CAUSE_GPU;
    if (!strcmp(fc, "render-cpu") || !strcmp(fc, "game-cpu"))
        return WAITDIAG_CAUSE_COMPUTE;
    if (!strcmp(fc, "file") || !strcmp(fc, "wait-render") || !strcmp(fc, "wait-game") ||
        !strcmp(fc, "game-blocked") || !strcmp(fc, "cadence") || !strcmp(fc, "sync_wait"))
        return WAITDIAG_CAUSE_OTHER_WAIT;
    // No decisive frame_diag cause (empty, "other", "unknown", ...): use wait diag data.
    if (qempty_dominant == 1) return WAITDIAG_CAUSE_THIS_QUEUE;
    if (qempty_dominant == 0) return WAITDIAG_CAUSE_OTHER_WAIT;
    if (period_ns > 0 && game_sleep_ns * 2 < period_ns) return WAITDIAG_CAUSE_OTHER_WAIT;
    return WAITDIAG_CAUSE_UNKNOWN;
}

static inline void waitdiag_session_init(WaitDiagSession *s) { memset(s, 0, sizeof *s); }

static inline void waitdiag_session_free(WaitDiagSession *s) {
    free(s->hitches);
    free(s->senders);
    memset(s, 0, sizeof *s);
}

static inline int waitdiag_session_record_hitch(WaitDiagSession *s, const WaitDiagHitch *in) {
    WaitDiagHitch h = *in;
    h.cause = waitdiag_classify(h.frame_cause, h.period_ns, h.game_sleep_ns, h.qempty_dominant);
    s->hitches_seen++;
    if (s->hitch_count == s->hitch_cap) {
        uint32_t nc = s->hitch_cap ? s->hitch_cap * 2 : 64;
        if (nc <= s->hitch_cap) return 0;
        WaitDiagHitch *p = (WaitDiagHitch *)realloc(s->hitches, (size_t)nc * sizeof *p);
        if (!p) return 0;
        s->hitches = p;
        s->hitch_cap = nc;
    }
    s->hitches[s->hitch_count++] = h;
    return 1;
}

static inline WaitDiagSender *waitdiag_sender_get(WaitDiagSession *s, uint64_t tid, uint64_t lr) {
    for (uint32_t i = 0; i < s->sender_count; i++)
        if (s->senders[i].tid == tid && s->senders[i].lr == lr) return &s->senders[i];
    if (s->sender_count == s->sender_cap) {
        uint32_t nc = s->sender_cap ? s->sender_cap * 2 : 16;
        if (nc <= s->sender_cap) return NULL;
        WaitDiagSender *p = (WaitDiagSender *)realloc(s->senders, (size_t)nc * sizeof *p);
        if (!p) return NULL;
        s->senders = p;
        s->sender_cap = nc;
    }
    WaitDiagSender *g = &s->senders[s->sender_count++];
    memset(g, 0, sizeof *g);
    g->tid = tid;
    g->lr = lr;
    return g;
}

// Account one push to the game's queue, in a normal frame or during a hitch frame.
static inline void waitdiag_session_apply_send(WaitDiagSession *s, const WaitDiagSendEvent *e, int is_hitch) {
    WaitDiagSender *g = waitdiag_sender_get(s, e->sender_tid, e->sender_lr);
    if (!g) return;
    s->sends_to_game_queue++;
    g->sends++;
    if (is_hitch) g->sends_hitch++;
    if (g->has_last_send) {
        uint64_t dt = e->timestamp_ns >= g->last_send_ns ? e->timestamp_ns - g->last_send_ns : 0;
        if (is_hitch) {
            g->hitch_count++;
            g->hitch_sum_ns += dt;
            if (dt > g->hitch_max_ns) g->hitch_max_ns = dt;
        } else {
            g->normal_count++;
            g->normal_sum_ns += dt;
            if (dt > g->normal_max_ns) g->normal_max_ns = dt;
        }
    }
    if (e->timestamp_ns >= g->last_send_ns) g->last_send_ns = e->timestamp_ns;
    g->has_last_send = 1;
    if (e->sender_blocked_ns >= g->max_blocked_ns) {
        g->max_blocked_ns = e->sender_blocked_ns;
        g->max_blocked_kind = e->sender_blocked_kind;
    }
}

static inline int waitdiag_job_top_cmp(const void *pa, const void *pb) {
    const WaitDiagJobTop *a = (const WaitDiagJobTop *)pa;
    const WaitDiagJobTop *b = (const WaitDiagJobTop *)pb;
    if (a->actual_ns != b->actual_ns) return a->actual_ns < b->actual_ns ? 1 : -1;
    if (a->func_addr != b->func_addr) return a->func_addr < b->func_addr ? -1 : 1;
    return 0;
}

// Aggregate the jobs of a hitch > 50 ms, keeping only the WAITDIAG_JOB_TOP costliest functions
// (total wall time).  The caller's raw events are then discarded.
static inline void waitdiag_aggregate_jobs(WaitDiagHitch *h, const WaitDiagJobEvent *jobs, uint32_t n) {
    h->jobs_count = 0;
    h->jobs_total_ns = 0;
    h->jobs_exec_ns = 0;
    h->jobs_blocked_ns = 0;
    h->job_top_count = 0;
    memset(h->job_top, 0, sizeof h->job_top);
    if (!jobs || !n) return;

    WaitDiagJobTop *agg = NULL;
    uint32_t an = 0, cap = 0;
    for (uint32_t i = 0; i < n; i++) {
        const WaitDiagJobEvent *e = &jobs[i];
        h->jobs_count++;
        h->jobs_total_ns += e->actual_ns;
        h->jobs_exec_ns += e->exec_ns;
        h->jobs_blocked_ns += e->blocked_ns;
        WaitDiagJobTop *a = NULL;
        for (uint32_t j = 0; j < an; j++)
            if (agg[j].func_addr == e->func_addr) {
                a = &agg[j];
                break;
            }
        if (!a) {
            if (an == cap) {
                uint32_t nc = cap ? cap * 2 : 16;
                if (nc <= cap) continue;
                WaitDiagJobTop *p = (WaitDiagJobTop *)realloc(agg, (size_t)nc * sizeof *p);
                if (!p) continue;
                agg = p;
                cap = nc;
            }
            a = &agg[an++];
            memset(a, 0, sizeof *a);
            a->func_addr = e->func_addr;
        }
        a->count++;
        a->actual_ns += e->actual_ns;
        a->exec_ns += e->exec_ns;
        a->blocked_ns += e->blocked_ns;
        if (e->actual_ns > a->max_actual_ns) a->max_actual_ns = e->actual_ns;
        if (e->blocked_ns > a->max_blocked_ns) a->max_blocked_ns = e->blocked_ns;
        for (uint32_t k = 0; k < WAITDIAG_BLOCK_COUNT; k++)
            a->blocked_kind_ns[k] += e->blocked_kind_ns[k];
    }
    if (an > 1) qsort(agg, an, sizeof *agg, waitdiag_job_top_cmp);
    uint32_t top = an < WAITDIAG_JOB_TOP ? an : WAITDIAG_JOB_TOP;
    for (uint32_t i = 0; i < top; i++) {
        h->job_top[i] = agg[i];
        uint64_t best = 0;
        for (uint32_t k = 0; k < WAITDIAG_BLOCK_COUNT; k++)
            if (agg[i].blocked_kind_ns[k] > best) {
                best = agg[i].blocked_kind_ns[k];
                h->job_top[i].max_blocked_kind = k;
            }
    }
    h->job_top_count = top;
    free(agg);
}

typedef struct {
    char *buf;
    size_t len, cap;
    int oom;
} WaitDiagText;

static inline int waitdiag_text_reserve(WaitDiagText *t, size_t extra) {
    if (t->oom) return 0;
    if (extra > (size_t)-1 - t->len - 1) {
        t->oom = 1;
        return 0;
    }
    size_t need = t->len + extra + 1;
    if (need <= t->cap) return 1;
    size_t nc = t->cap ? t->cap : 4096;
    while (nc < need) {
        size_t next = nc * 2;
        if (next <= nc) {
            nc = need;
            break;
        }
        nc = next;
    }
    char *p = (char *)realloc(t->buf, nc);
    if (!p) {
        t->oom = 1;
        return 0;
    }
    t->buf = p;
    t->cap = nc;
    return 1;
}

static inline void waitdiag_text_appendf(WaitDiagText *t, const char *fmt, ...) {
    va_list ap, ap2;
    va_start(ap, fmt);
    va_copy(ap2, ap);
    int need = vsnprintf(NULL, 0, fmt, ap2);
    va_end(ap2);
    if (need < 0 || !waitdiag_text_reserve(t, (size_t)need)) {
        va_end(ap);
        t->oom = 1;
        return;
    }
    vsnprintf(t->buf + t->len, t->cap - t->len, fmt, ap);
    va_end(ap);
    t->len += (size_t)need;
}

static inline void waitdiag_text_append_sleep_short(WaitDiagText *t, uint64_t count,
                                                    uint64_t total_ns, uint64_t max_ns) {
    waitdiag_text_appendf(t,
        "[SLEEP_SHORT] shortened=%llu total_real_ms=%.3f max_ms=%.3f\n",
        (unsigned long long)count, (double)total_ns / 1e6, (double)max_ns / 1e6);
}

// Minimal WAITDIAG v2 text when only the game-sleep-shortening counters exist (wait_diag off).
static inline char *waitdiag_sleep_short_export(uint64_t count, uint64_t total_ns, uint64_t max_ns) {
    WaitDiagText t = {0};
    waitdiag_text_appendf(&t, "===== WAITDIAG v2 =====\n");
    waitdiag_text_append_sleep_short(&t, count, total_ns, max_ns);
    if (t.oom) {
        free(t.buf);
        return NULL;
    }
    if (!t.buf) {
        t.buf = (char *)malloc(1);
        if (t.buf) t.buf[0] = '\0';
    }
    return t.buf;
}

// Builds the complete WAITDIAG v2 export in a malloc'd NUL-terminated buffer.  Returns NULL on OOM.
static inline char *waitdiag_session_export(const WaitDiagSession *s) {
    WaitDiagText t = {0};
    waitdiag_text_appendf(&t, "===== WAITDIAG v2 =====\n");
    waitdiag_text_appendf(&t,
        "[EXPORT_CONTROL] hitches_seen=%llu hitches_summarized=%u sends_captured=%llu "
        "sends_to_game_queue=%llu receives_captured=%llu\n",
        (unsigned long long)s->hitches_seen, s->hitch_count,
        (unsigned long long)s->sends_captured,
        (unsigned long long)s->sends_to_game_queue,
        (unsigned long long)s->receives_captured);
    waitdiag_text_append_sleep_short(&t, s->sleep_short_count, s->sleep_short_total_ns,
                                     s->sleep_short_max_ns);
    waitdiag_text_appendf(&t,
        "[EXPORT_LEGEND] mesuré: frame/period/game_sleep/qempty(0|1)/queue/sends/sender_tid/lr/"
        "latency(latency_known=1)/sender_blocked_*(kind!=none); inconnu: qempty=-1, latency_known=0, "
        "sender_tid=0 ou sender_blocked_kind=none; cause=classe waitdiag_classify(frame_cause, qempty, game_sleep)\n");
    if (s->sends_captured == 0)
        waitdiag_text_appendf(&t,
            "[NO_SENDS] aucun envoi capte (sends_captured=0: hook push jamais appele ou wait_diag actif apres les envois)\n");

    uint64_t total_period_ns = 0;
    for (uint32_t i = 0; i < s->hitch_count; i++) {
        const WaitDiagHitch *h = &s->hitches[i];
        total_period_ns += h->period_ns;
        WaitDiagCause cause = h->cause;
        if ((unsigned)cause >= WAITDIAG_CAUSE_COUNT) cause = WAITDIAG_CAUSE_UNKNOWN;
        waitdiag_text_appendf(&t,
            "[HITCH_SUMMARY] frame=%llu period=%.1fms cause=%s game_sleep=%.1fms qempty=%d "
            "queue=%llx sends=%u sender_tid=%llu sender_lr=%llx latency=%.2fms latency_known=%u "
            "sender_blocked_kind=%s sender_blocked_ms=%.1fms sender_blocked_age_ms=%.1fms frame_cause=%s\n",
            (unsigned long long)h->frame, (double)h->period_ns / 1e6,
            waitdiag_cause_slug(cause), (double)h->game_sleep_ns / 1e6,
            (int)h->qempty_dominant, (unsigned long long)h->game_queue_addr,
            h->sends_during_hitch, (unsigned long long)h->sender_tid,
            (unsigned long long)h->sender_lr,
            (double)h->send_receive_latency_ns / 1e6, h->latency_known,
            waitdiag_block_name(h->sender_blocked_kind),
            (double)h->sender_blocked_ns / 1e6,
            (double)h->sender_blocked_age_ns / 1e6,
            h->frame_cause[0] ? h->frame_cause : "unknown");
    }

    uint64_t cause_count[WAITDIAG_CAUSE_COUNT] = {0};
    uint64_t cause_ns[WAITDIAG_CAUSE_COUNT] = {0};
    for (uint32_t i = 0; i < s->hitch_count; i++) {
        WaitDiagCause c = s->hitches[i].cause;
        if ((unsigned)c >= WAITDIAG_CAUSE_COUNT) c = WAITDIAG_CAUSE_UNKNOWN;
        cause_count[c]++;
        cause_ns[c] += s->hitches[i].period_ns;
    }
    waitdiag_text_appendf(&t, "[CAUSE_TOTALS]");
    for (int c = 0; c < WAITDIAG_CAUSE_COUNT; c++)
        waitdiag_text_appendf(&t, " %s=%llu/%.1fms", waitdiag_cause_slug((WaitDiagCause)c),
                              (unsigned long long)cause_count[c], (double)cause_ns[c] / 1e6);
    waitdiag_text_appendf(&t, " total=%u/%.1fms\n", s->hitch_count,
                          (double)total_period_ns / 1e6);

    uint32_t hitches_with_jobs = 0;
    for (uint32_t i = 0; i < s->hitch_count; i++)
        if (s->hitches[i].jobs_count) hitches_with_jobs++;
    waitdiag_text_appendf(&t, "[JOB_CONTROL] jobs_captured=%llu hitches_with_jobs=%u top_functions=%d\n",
                          (unsigned long long)s->jobs_captured, hitches_with_jobs, WAITDIAG_JOB_TOP);
    for (uint32_t i = 0; i < s->hitch_count; i++) {
        const WaitDiagHitch *h = &s->hitches[i];
        if (!h->jobs_count) continue;
        waitdiag_text_appendf(&t,
            "[JOB_SUMMARY] frame=%llu jobs=%llu total_ms=%.2f exec_ms=%.2f blocked_ms=%.2f\n",
            (unsigned long long)h->frame, (unsigned long long)h->jobs_count,
            (double)h->jobs_total_ns / 1e6, (double)h->jobs_exec_ns / 1e6,
            (double)h->jobs_blocked_ns / 1e6);
        uint32_t top = h->job_top_count < WAITDIAG_JOB_TOP ? h->job_top_count : WAITDIAG_JOB_TOP;
        for (uint32_t j = 0; j < top; j++) {
            const WaitDiagJobTop *g = &h->job_top[j];
            char kinds[256];
            size_t kl = 0;
            kinds[0] = '\0';
            for (uint32_t k = 1; k < WAITDIAG_BLOCK_COUNT; k++) {
                if (!g->blocked_kind_ns[k]) continue;
                int n = snprintf(kinds + kl, sizeof kinds - kl, "%s%s=%.2f",
                                 kl ? "," : "", waitdiag_block_name(k),
                                 (double)g->blocked_kind_ns[k] / 1e6);
                if (n < 0 || (size_t)n >= sizeof kinds - kl) break;
                kl += (size_t)n;
            }
            if (!kl) snprintf(kinds, sizeof kinds, "none");
            double avg = g->count ? (double)g->actual_ns / (double)g->count / 1e6 : 0.0;
            waitdiag_text_appendf(&t,
                "[JOB_TOP] frame=%llu rank=%u func=%llx jobs=%llu total_ms=%.2f avg_ms=%.2f "
                "max_ms=%.2f exec_ms=%.2f blocked_ms=%.2f max_blocked_ms=%.2f "
                "max_blocked_kind=%s blocked_kinds=%s\n",
                (unsigned long long)h->frame, j + 1, (unsigned long long)g->func_addr,
                (unsigned long long)g->count, (double)g->actual_ns / 1e6, avg,
                (double)g->max_actual_ns / 1e6, (double)g->exec_ns / 1e6,
                (double)g->blocked_ns / 1e6, (double)g->max_blocked_ns / 1e6,
                waitdiag_block_name(g->max_blocked_kind), kinds);
        }
    }

    waitdiag_text_appendf(&t, "[SENDER_TABLE] senders=%u sends_to_game_queue=%llu\n",
                          s->sender_count, (unsigned long long)s->sends_to_game_queue);
    if (s->sends_captured > 0 && s->sends_to_game_queue == 0)
        waitdiag_text_appendf(&t,
            "[EXPORT_NOTE] envois captes mais aucun vers cette file (sends_to_game_queue=0)\n");
    for (uint32_t i = 0; i < s->sender_count; i++) {
        const WaitDiagSender *g = &s->senders[i];
        double normal_avg = g->normal_count ? (double)g->normal_sum_ns / (double)g->normal_count / 1e6 : 0.0;
        double hitch_avg = g->hitch_count ? (double)g->hitch_sum_ns / (double)g->hitch_count / 1e6 : 0.0;
        waitdiag_text_appendf(&t,
            "[SENDER_ROW] tid=%llu lr=%llx sends=%llu sends_hitch=%llu "
            "normal_intervals=%llu normal_avg_ms=%.2f normal_max_ms=%.2f "
            "hitch_intervals=%llu hitch_avg_ms=%.2f hitch_max_ms=%.2f "
            "max_blocked_kind=%s max_blocked_ms=%.2f\n",
            (unsigned long long)g->tid, (unsigned long long)g->lr,
            (unsigned long long)g->sends, (unsigned long long)g->sends_hitch,
            (unsigned long long)g->normal_count, normal_avg, (double)g->normal_max_ns / 1e6,
            (unsigned long long)g->hitch_count, hitch_avg, (double)g->hitch_max_ns / 1e6,
            waitdiag_block_name(g->max_blocked_kind), (double)g->max_blocked_ns / 1e6);
    }
    if (t.oom) {
        free(t.buf);
        return NULL;
    }
    if (!t.buf) {
        t.buf = (char *)malloc(1);
        if (t.buf) t.buf[0] = '\0';
    }
    return t.buf;
}
