// See frame_diag.h.
#include "frame_diag.h"
#include "kernel.h"
#include "rt.h"

#include <stdatomic.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>

#define FRAME_DIAG_HITCH_THRESHOLD_NS 25000000ull
#define FRAME_DIAG_HITCH_LIMIT 512u
#define FRAME_DIAG_SUMMARY_WINDOW_NS 2000000000ull
#define FRAME_DIAG_SUMMARY_SAMPLES 512u
#define FRAME_DIAG_SUMMARY_LIMIT 1800u  // ~1 h at one summary per 2 s

static _Atomic uint64_t g_file_ns, g_shader_build_ns, g_shader_wait_ns;
static _Atomic uint64_t g_texture_decode_ns, g_texture_upload_ns;
static _Atomic uint64_t g_current_frame;

void frame_diag_set_frame(uint64_t frame) {
    atomic_store_explicit(&g_current_frame, frame, memory_order_relaxed);
}

uint64_t frame_diag_current_frame(void) {
    return atomic_load_explicit(&g_current_frame, memory_order_relaxed);
}
static _Atomic uint32_t g_file_ops, g_shader_builds, g_shader_waits, g_texture_ops;
static _Atomic uint64_t g_wait_ns[FRAME_DIAG_WAIT_COUNT];
static _Atomic uint32_t g_wait_n[FRAME_DIAG_WAIT_COUNT];
// Per-thread blocked-time attribution (plain TLS: only the calling thread updates it and
// frame_diag_take() reads/resets it on the presenting thread).
static __thread uint64_t tl_blocked_ns[FRAME_DIAG_BLOCK_COUNT];
static __thread uint32_t tl_blocked_n[FRAME_DIAG_BLOCK_COUNT];
static _Atomic uint32_t g_hitch_lines, g_hitch_suppressed;

void frame_diag_file(uint64_t ns) {
    atomic_fetch_add_explicit(&g_file_ns, ns, memory_order_relaxed);
    atomic_fetch_add_explicit(&g_file_ops, 1u, memory_order_relaxed);
}

void frame_diag_shader_build(uint64_t ns) {
    atomic_fetch_add_explicit(&g_shader_build_ns, ns, memory_order_relaxed);
    atomic_fetch_add_explicit(&g_shader_builds, 1u, memory_order_relaxed);
}

void frame_diag_shader_wait(uint64_t ns) {
    atomic_fetch_add_explicit(&g_shader_wait_ns, ns, memory_order_relaxed);
    atomic_fetch_add_explicit(&g_shader_waits, 1u, memory_order_relaxed);
}

void frame_diag_texture_decode(uint64_t ns) {
    atomic_fetch_add_explicit(&g_texture_decode_ns, ns, memory_order_relaxed);
    atomic_fetch_add_explicit(&g_texture_ops, 1u, memory_order_relaxed);
}

void frame_diag_texture_upload(uint64_t ns) {
    atomic_fetch_add_explicit(&g_texture_upload_ns, ns, memory_order_relaxed);
    atomic_fetch_add_explicit(&g_texture_ops, 1u, memory_order_relaxed);
}

void frame_diag_wait(FrameDiagWait kind, uint64_t ns) {
    if ((unsigned)kind >= FRAME_DIAG_WAIT_COUNT || !ns) return;
    atomic_fetch_add_explicit(&g_wait_ns[kind], ns, memory_order_relaxed);
    atomic_fetch_add_explicit(&g_wait_n[kind], 1u, memory_order_relaxed);
}

void frame_diag_block(FrameDiagBlock kind, uint64_t ns) {
    if ((unsigned)kind >= FRAME_DIAG_BLOCK_COUNT || !ns) return;
    tl_blocked_ns[kind] += ns;
    tl_blocked_n[kind]++;
    if (__builtin_expect(__atomic_load_n(&g_wait_diag_job_active, __ATOMIC_RELAXED), 0))
        kernel_wait_diag_job_block((int)kind, ns);
}

FrameDiagCounters frame_diag_take(void) {
    FrameDiagCounters c = {
        .file_ns = atomic_exchange_explicit(&g_file_ns, 0, memory_order_relaxed),
        .shader_build_ns = atomic_exchange_explicit(&g_shader_build_ns, 0, memory_order_relaxed),
        .shader_wait_ns = atomic_exchange_explicit(&g_shader_wait_ns, 0, memory_order_relaxed),
        .texture_decode_ns = atomic_exchange_explicit(&g_texture_decode_ns, 0, memory_order_relaxed),
        .texture_upload_ns = atomic_exchange_explicit(&g_texture_upload_ns, 0, memory_order_relaxed),
        .file_ops = atomic_exchange_explicit(&g_file_ops, 0, memory_order_relaxed),
        .shader_builds = atomic_exchange_explicit(&g_shader_builds, 0, memory_order_relaxed),
        .shader_waits = atomic_exchange_explicit(&g_shader_waits, 0, memory_order_relaxed),
        .texture_ops = atomic_exchange_explicit(&g_texture_ops, 0, memory_order_relaxed),
    };
    for (int i = 0; i < FRAME_DIAG_WAIT_COUNT; i++) {
        c.wait_ns[i] = atomic_exchange_explicit(&g_wait_ns[i], 0, memory_order_relaxed);
        c.wait_n[i] = atomic_exchange_explicit(&g_wait_n[i], 0, memory_order_relaxed);
    }
    for (int i = 0; i < FRAME_DIAG_BLOCK_COUNT; i++) {
        c.blocked_ns[i] = tl_blocked_ns[i];
        c.blocked_n[i] = tl_blocked_n[i];
        tl_blocked_ns[i] = 0;
        tl_blocked_n[i] = 0;
    }
    return c;
}

// One bounded suffix attributing the presenting thread's blocked time by source.
static void blk_suffix(const FrameDiagCounters *c, char *out, size_t size) {
    snprintf(out, size,
             "blk[sync=%.1f(%u) mutex=%.1f(%u) cond=%.1f(%u) arb=%.1f(%u) sleep=%.1f(%u) core=%.1f(%u) host=%.1f(%u) grid=%.1f(%u)]",
             (double)c->blocked_ns[FRAME_DIAG_BLOCK_KWAIT_SYNC] / 1e6, c->blocked_n[FRAME_DIAG_BLOCK_KWAIT_SYNC],
             (double)c->blocked_ns[FRAME_DIAG_BLOCK_KWAIT_MUTEX] / 1e6, c->blocked_n[FRAME_DIAG_BLOCK_KWAIT_MUTEX],
             (double)c->blocked_ns[FRAME_DIAG_BLOCK_KWAIT_CONDVAR] / 1e6, c->blocked_n[FRAME_DIAG_BLOCK_KWAIT_CONDVAR],
             (double)c->blocked_ns[FRAME_DIAG_BLOCK_KWAIT_ARBITER] / 1e6, c->blocked_n[FRAME_DIAG_BLOCK_KWAIT_ARBITER],
             (double)c->blocked_ns[FRAME_DIAG_BLOCK_SLEEP] / 1e6, c->blocked_n[FRAME_DIAG_BLOCK_SLEEP],
             (double)c->blocked_ns[FRAME_DIAG_BLOCK_CORE0] / 1e6, c->blocked_n[FRAME_DIAG_BLOCK_CORE0],
             (double)c->blocked_ns[FRAME_DIAG_BLOCK_HOST] / 1e6, c->blocked_n[FRAME_DIAG_BLOCK_HOST],
             (double)c->blocked_ns[FRAME_DIAG_BLOCK_GRID] / 1e6, c->blocked_n[FRAME_DIAG_BLOCK_GRID]);
}

// The game thread's current activity (kernel_game_activity): "cpu", "sleep", "mutex",
// "condvar", "svc" or "fichier <path>".
void kernel_game_activity(char *buf, size_t size);
// The game thread's last completed block (kernel.c): reason, duration, svc and lr.
void kernel_game_last_block(char *buf, size_t size);

void frame_diag_game_wait(uint64_t wait_ns) {
    if (wait_ns <= FRAME_DIAG_HITCH_THRESHOLD_NS) return;
    char act[256], last[192] = "none";
    kernel_game_activity(act, sizeof act);
    kernel_game_last_block(last, sizeof last);
    uint32_t n = atomic_fetch_add_explicit(&g_hitch_lines, 1u, memory_order_relaxed);
    if (n >= FRAME_DIAG_HITCH_LIMIT) {
        if (atomic_fetch_add_explicit(&g_hitch_suppressed, 1u, memory_order_relaxed) == 0)
            LOG("[hitch] game wait %llu ms further waits over 25 ms suppressed (limit=%u); see exported log\n",
                (unsigned long long)(wait_ns / 1000000ull), FRAME_DIAG_HITCH_LIMIT);
        return;
    }
    char line[512];
    snprintf(line, sizeof line, "[hitch] game wait %.1f ms: the game thread is %s; last block %s",
             (double)wait_ns / 1e6, act, last);
    LOG("%s\n", line);
}

void frame_diag_hitch(uint64_t frame, uint64_t period_ns, uint64_t game_ns, uint64_t render_ns,
                      uint64_t gpu_ns, uint64_t blocked_ns, uint64_t vsync_ns, int present_interval,
                      const FrameDiagCounters *c) {
    if (period_ns <= FRAME_DIAG_HITCH_THRESHOLD_NS) return;
    double p_ms = (double)period_ns / 1e6;
    double game_ms = (double)game_ns / 1e6, render_ms = (double)render_ns / 1e6, gpu_ms = (double)gpu_ns / 1e6;
    double file_ms = (double)c->file_ns / 1e6;
    double shader_build_ms = (double)c->shader_build_ns / 1e6;
    double shader_wait_ms = (double)c->shader_wait_ns / 1e6;
    double tex_ms = (double)(c->texture_decode_ns + c->texture_upload_ns) / 1e6;
    double blocked_ms = (double)blocked_ns / 1e6;
    double cpu_ms = game_ms > render_ms ? game_ms : render_ms;
    double shader_ms = shader_build_ms > shader_wait_ms ? shader_build_ms : shader_wait_ms;
    double wait_game_ms = (double)c->wait_ns[FRAME_DIAG_WAIT_GAME] / 1e6;    // render waiting game
    double wait_render_ms = (double)c->wait_ns[FRAME_DIAG_WAIT_RENDER] / 1e6;  // game waiting render

    const char *cause = "other";
    if (gpu_ms >= 2.0 && gpu_ms >= p_ms * 0.35 && gpu_ms >= cpu_ms * 0.80) cause = "gpu";
    else if (shader_ms >= 2.0 && shader_ms >= p_ms * 0.25) cause = "shader";
    else if (file_ms >= 2.0 && file_ms >= p_ms * 0.25) cause = "file";
    else if (tex_ms >= 2.0 && tex_ms >= p_ms * 0.25) cause = "texture";
    else if (cpu_ms >= 2.0 && cpu_ms >= p_ms * 0.40) {
        if (wait_render_ms >= 2.0 && wait_render_ms >= p_ms * 0.25) cause = "wait-render";
        else if (render_ms > game_ms) {
            if (blocked_ms >= p_ms * 0.40 && game_ms < p_ms * 0.40) cause = "game-blocked";
            else if (wait_game_ms >= 2.0 && wait_game_ms >= p_ms * 0.25) cause = "wait-game";
            else cause = "render-cpu";
        } else {
            cause = "game-cpu";
        }
    } else if (vsync_ns) {
        uint64_t expected_ns = vsync_ns * (uint64_t)(present_interval > 0 ? present_interval : 1);
        if (period_ns * 2u >= expected_ns * 3u) cause = "cadence";
    }

    // WAITDIAG: every hitch > 50 ms is summarized and exported (no 25 ms log limit applies here).
    if (period_ns > 50000000ull) kernel_wait_diag_dump(frame, period_ns, cause);

    uint32_t n = atomic_fetch_add_explicit(&g_hitch_lines, 1u, memory_order_relaxed);
    if (n >= FRAME_DIAG_HITCH_LIMIT) {
        if (atomic_fetch_add_explicit(&g_hitch_suppressed, 1u, memory_order_relaxed) == 0)
            LOG("[hitch] frame=%llu further frames over 25 ms suppressed (limit=%u); see exported log\n",
                (unsigned long long)frame, FRAME_DIAG_HITCH_LIMIT);
        return;
    }

    char wait_suffix[512] = "";
    if (blocked_ns >= 2000000ull || c->wait_ns[FRAME_DIAG_WAIT_GAME] >= 2000000ull ||
        c->wait_ns[FRAME_DIAG_WAIT_RENDER] >= 2000000ull) {
        snprintf(wait_suffix, sizeof wait_suffix,
                 " wait[fence=%.1f(%u) present=%.1f(%u) acq=%.1f(%u) mutex=%.1f(%u) game=%.1f(%u) render=%.1f(%u) pace=%.1f(%u)]",
                 (double)c->wait_ns[FRAME_DIAG_WAIT_FENCE] / 1e6, c->wait_n[FRAME_DIAG_WAIT_FENCE],
                 (double)c->wait_ns[FRAME_DIAG_WAIT_PRESENT] / 1e6, c->wait_n[FRAME_DIAG_WAIT_PRESENT],
                 (double)c->wait_ns[FRAME_DIAG_WAIT_ACQUIRE] / 1e6, c->wait_n[FRAME_DIAG_WAIT_ACQUIRE],
                 (double)c->wait_ns[FRAME_DIAG_WAIT_MUTEX] / 1e6, c->wait_n[FRAME_DIAG_WAIT_MUTEX],
                 (double)c->wait_ns[FRAME_DIAG_WAIT_GAME] / 1e6, c->wait_n[FRAME_DIAG_WAIT_GAME],
                 (double)c->wait_ns[FRAME_DIAG_WAIT_RENDER] / 1e6, c->wait_n[FRAME_DIAG_WAIT_RENDER],
                 (double)c->wait_ns[FRAME_DIAG_WAIT_PACE] / 1e6, c->wait_n[FRAME_DIAG_WAIT_PACE]);
        if (blocked_ns >= 2000000ull) {
            char blk[288];
            blk_suffix(c, blk, sizeof blk);
            size_t l = strlen(wait_suffix);
            snprintf(wait_suffix + l, sizeof wait_suffix - l, " %s", blk);
        }
    }
    char line[768];
    snprintf(line, sizeof line,
             "[hitch] frame=%llu period=%.1fms game=%.1f render=%.1f gpu=%.1f file=%.1f(%u) "
             "shader_build=%.1f(%u) shader_wait=%.1f(%u) tex=%.1f(%u) blocked=%.1f vsync=%.2f interval=%d cause=%s%s",
             (unsigned long long)frame, p_ms, game_ms, render_ms, gpu_ms, file_ms, c->file_ops,
             shader_build_ms, c->shader_builds, shader_wait_ms, c->shader_waits, tex_ms, c->texture_ops,
             blocked_ms, (double)vsync_ns / 1e6, present_interval, cause, wait_suffix);
    LOG("%s\n", line);
}

// ---------------------------------------------------------------- periodic summary

typedef struct {
    uint64_t start_ns, last_frame, vsync_ns;
    int interval;
    uint32_t n, nsample;
    uint64_t hitches, hitches50;
    uint64_t sum_period_ns, sum_game_ns, sum_render_ns, sum_gpu_ns, sum_blocked_ns;
    uint32_t period_us[FRAME_DIAG_SUMMARY_SAMPLES];
    uint32_t game_us[FRAME_DIAG_SUMMARY_SAMPLES];
    uint32_t render_us[FRAME_DIAG_SUMMARY_SAMPLES];
    uint32_t gpu_us[FRAME_DIAG_SUMMARY_SAMPLES];
    FrameDiagCounters c;
} FrameDiagWindow;

static FrameDiagWindow g_win;
static uint32_t g_summary_lines;

static uint32_t to_us(uint64_t ns) {
    uint64_t us = ns / 1000ull;
    return us > 0xffffffffull ? 0xffffffffu : (uint32_t)us;
}

static void diag_add_counters(FrameDiagCounters *d, const FrameDiagCounters *s) {
    d->file_ns += s->file_ns;
    d->shader_build_ns += s->shader_build_ns;
    d->shader_wait_ns += s->shader_wait_ns;
    d->texture_decode_ns += s->texture_decode_ns;
    d->texture_upload_ns += s->texture_upload_ns;
    d->file_ops += s->file_ops;
    d->shader_builds += s->shader_builds;
    d->shader_waits += s->shader_waits;
    d->texture_ops += s->texture_ops;
    for (int i = 0; i < FRAME_DIAG_WAIT_COUNT; i++) {
        d->wait_ns[i] += s->wait_ns[i];
        d->wait_n[i] += s->wait_n[i];
    }
    for (int i = 0; i < FRAME_DIAG_BLOCK_COUNT; i++) {
        d->blocked_ns[i] += s->blocked_ns[i];
        d->blocked_n[i] += s->blocked_n[i];
    }
}

static int cmp_u32(const void *a, const void *b) {
    uint32_t x = *(const uint32_t *)a, y = *(const uint32_t *)b;
    return x < y ? -1 : x > y ? 1 : 0;
}

static void pct_ms(const uint32_t *src, uint32_t n, double *p50, double *p95, double *p99, double *pmax) {
    *p50 = *p95 = *p99 = *pmax = 0;
    if (!n) return;
    uint32_t tmp[FRAME_DIAG_SUMMARY_SAMPLES];
    memcpy(tmp, src, (size_t)n * sizeof *tmp);
    qsort(tmp, n, sizeof *tmp, cmp_u32);
    *p50 = (double)tmp[(n - 1) * 50 / 100] / 1000.0;
    *p95 = (double)tmp[(n - 1) * 95 / 100] / 1000.0;
    *p99 = (double)tmp[(n - 1) * 99 / 100] / 1000.0;
    *pmax = (double)tmp[n - 1] / 1000.0;
}

static double pct95_ms(const uint32_t *src, uint32_t n) {
    if (!n) return 0;
    uint32_t tmp[FRAME_DIAG_SUMMARY_SAMPLES];
    memcpy(tmp, src, (size_t)n * sizeof *tmp);
    qsort(tmp, n, sizeof *tmp, cmp_u32);
    return (double)tmp[(n - 1) * 95 / 100] / 1000.0;
}

#ifdef __ANDROID__
extern int g_game_version;
extern int fps_mode_now(void);
extern bool framepace_on_title(void);
extern bool framepace_in_event(void);
extern bool framepace_in_menu(void);
extern bool widescreen_world_play(void);
#endif

static void emit_summary(uint64_t now_ns) {
    uint32_t n = g_win.n;
    if (!n) return;
    if (g_summary_lines >= FRAME_DIAG_SUMMARY_LIMIT) {
        if (g_summary_lines == FRAME_DIAG_SUMMARY_LIMIT) {
            g_summary_lines++;
            LOG("[frame] further summaries suppressed (limit=%u); see exported log\n", FRAME_DIAG_SUMMARY_LIMIT);
        }
        return;
    }
    g_summary_lines++;
    uint32_t ns = g_win.nsample;
    double dt = (double)(now_ns - g_win.start_ns) / 1e9;
    if (!(dt > 0.0)) dt = 0.001;
    double per_p50, per_p95, per_p99, per_max;
    double game_p95 = pct95_ms(g_win.game_us, ns);
    double render_p95 = pct95_ms(g_win.render_us, ns);
    double gpu_p95 = pct95_ms(g_win.gpu_us, ns);
    pct_ms(g_win.period_us, ns, &per_p50, &per_p95, &per_p99, &per_max);
    double avg_game = (double)g_win.sum_game_ns / n / 1e6;
    double avg_render = (double)g_win.sum_render_ns / n / 1e6;
    double avg_gpu = (double)g_win.sum_gpu_ns / n / 1e6;
    double avg_blocked = (double)g_win.sum_blocked_ns / n / 1e6;
    const FrameDiagCounters *c = &g_win.c;
    double file_ms = (double)c->file_ns / 1e6;
    double shader_build_ms = (double)c->shader_build_ns / 1e6;
    double shader_wait_ms = (double)c->shader_wait_ns / 1e6;
    double tex_ms = (double)(c->texture_decode_ns + c->texture_upload_ns) / 1e6;
    double w_game = (double)c->wait_ns[FRAME_DIAG_WAIT_GAME] / 1e6;
    double w_render = (double)c->wait_ns[FRAME_DIAG_WAIT_RENDER] / 1e6;
    double w_fence = (double)c->wait_ns[FRAME_DIAG_WAIT_FENCE] / 1e6;
    double w_present = (double)c->wait_ns[FRAME_DIAG_WAIT_PRESENT] / 1e6;
    double w_acq = (double)c->wait_ns[FRAME_DIAG_WAIT_ACQUIRE] / 1e6;
    double w_mutex = (double)c->wait_ns[FRAME_DIAG_WAIT_MUTEX] / 1e6;
    double w_pace = (double)c->wait_ns[FRAME_DIAG_WAIT_PACE] / 1e6;
    char act[96] = "?";
    kernel_game_activity(act, sizeof act);
    const char *phase = "unknown";
    int mode = -1;
#ifdef __ANDROID__
    mode = fps_mode_now();
    if (g_game_version) {
        if (framepace_on_title()) phase = "title";
        else if (framepace_in_event()) phase = "event";
        else if (framepace_in_menu()) phase = "menu";
        else if (widescreen_world_play()) phase = "world";
        else phase = "load/other";
    }
#else
    phase = "host";
#endif
    char dev[224];
#ifdef __ANDROID__
    PlatDeviceStats ds;
    plat_device_stats(&ds);
    char mhz[72] = "";
    int off = 0;
    for (int i = 0; i < ds.ncluster && i < 8 && off < (int)sizeof mhz - 16; i++)
        off += snprintf(mhz + off, sizeof mhz - (size_t)off, "%s%u", i ? "/" : "", (unsigned)ds.cluster_mhz[i]);
    if (!mhz[0]) snprintf(mhz, sizeof mhz, "?");
    snprintf(dev, sizeof dev,
             "batt=%.1fC/%.0f%%/%.2fW plug=%d soc=%.1fC therm=%d head=%.2f cpu=%.0f%% mhz=%s rss=%uMB avail=%uMB",
             (double)ds.batt_temp_c, (double)ds.batt_pct, (double)ds.watts, ds.plugged, (double)ds.soc_temp_c,
             ds.thermal, (double)ds.headroom, (double)ds.cpu_pct, mhz, ds.rss_mb, ds.avail_mb);
#else
    snprintf(dev, sizeof dev, "n/a");
#endif
    char blk[288];
    blk_suffix(c, blk, sizeof blk);
    char line[1024];
    snprintf(line, sizeof line,
             "[frame] f=%llu win=%.2fs n=%u fps=%.1f per p50=%.1f p95=%.1f p99=%.1f max=%.1f hitch=%llu/50=%llu "
             "work game=%.1f/%.1f render=%.1f/%.1f gpu=%.1f/%.1f blocked=%.1f "
             "wait[game=%.1f render=%.1f fence=%.1f present=%.1f acq=%.1f mutex=%.1f pace=%.1f] %s "
             "file=%.1f(%u) shader=%.1f/%.1f(%u/%u) tex=%.1f(%u) "
             "mode=%d interval=%d vsync=%.2f phase=%s game_thread=%s dev %s",
             (unsigned long long)g_win.last_frame, dt, n, (double)n / dt, per_p50, per_p95, per_p99, per_max,
             (unsigned long long)g_win.hitches, (unsigned long long)g_win.hitches50,
             avg_game, game_p95, avg_render, render_p95, avg_gpu, gpu_p95, avg_blocked,
             w_game, w_render, w_fence, w_present, w_acq, w_mutex, w_pace, blk,
             file_ms, c->file_ops, shader_build_ms, shader_wait_ms, c->shader_builds, c->shader_waits,
             tex_ms, c->texture_ops, mode, g_win.interval, (double)g_win.vsync_ns / 1e6, phase, act, dev);
    LOG("%s\n", line);
}

void frame_diag_frame(uint64_t frame, uint64_t period_ns, uint64_t game_ns, uint64_t render_ns,
                      uint64_t gpu_ns, uint64_t blocked_ns, uint64_t vsync_ns, int present_interval,
                      const FrameDiagCounters *c) {
    uint64_t now = plat_now_ns();
    if (!g_win.start_ns) g_win.start_ns = now;
    g_win.last_frame = frame;
    g_win.interval = present_interval;
    g_win.vsync_ns = vsync_ns;
    if (g_win.nsample < FRAME_DIAG_SUMMARY_SAMPLES) {
        g_win.period_us[g_win.nsample] = to_us(period_ns);
        g_win.game_us[g_win.nsample] = to_us(game_ns);
        g_win.render_us[g_win.nsample] = to_us(render_ns);
        g_win.gpu_us[g_win.nsample] = to_us(gpu_ns);
        g_win.nsample++;
    }
    g_win.n++;
    if (period_ns > FRAME_DIAG_HITCH_THRESHOLD_NS) g_win.hitches++;
    if (period_ns > 50000000ull) g_win.hitches50++;
    g_win.sum_period_ns += period_ns;
    g_win.sum_game_ns += game_ns;
    g_win.sum_render_ns += render_ns;
    g_win.sum_gpu_ns += gpu_ns;
    g_win.sum_blocked_ns += blocked_ns;
    diag_add_counters(&g_win.c, c);
    // Finalize WAITDIAG events of a normal frame (<= 50 ms); hitches are finalized by frame_diag_hitch
    // with the frame's dominant cause.  No-op when wait_diag is off or period > 50 ms.
    kernel_wait_diag_frame(frame, period_ns);
    if (now - g_win.start_ns >= FRAME_DIAG_SUMMARY_WINDOW_NS) {
        emit_summary(now);
        memset(&g_win, 0, sizeof g_win);
    }
}
