// See frame_diag.h.
#include "frame_diag.h"
#include "rt.h"

#include <stdatomic.h>
#include <stdio.h>
#include <string.h>

#define FRAME_DIAG_HITCH_THRESHOLD_NS 25000000ull
#define FRAME_DIAG_HITCH_LIMIT 512u

static _Atomic uint64_t g_file_ns, g_shader_build_ns, g_shader_wait_ns;
static _Atomic uint64_t g_texture_decode_ns, g_texture_upload_ns;
static _Atomic uint32_t g_file_ops, g_shader_builds, g_shader_waits, g_texture_ops;
static _Atomic uint64_t g_wait_ns[FRAME_DIAG_WAIT_COUNT];
static _Atomic uint32_t g_wait_n[FRAME_DIAG_WAIT_COUNT];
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
    return c;
}

// The game thread's current activity (kernel_game_activity): "cpu", "sleep", "mutex",
// "condvar", "svc" or "fichier <path>".
void kernel_game_activity(char *buf, size_t size);

void frame_diag_game_wait(uint64_t wait_ns) {
    if (wait_ns <= FRAME_DIAG_HITCH_THRESHOLD_NS) return;
    char act[256];
    kernel_game_activity(act, sizeof act);
    uint32_t n = atomic_fetch_add_explicit(&g_hitch_lines, 1u, memory_order_relaxed);
    if (n >= FRAME_DIAG_HITCH_LIMIT) {
        if (atomic_fetch_add_explicit(&g_hitch_suppressed, 1u, memory_order_relaxed) == 0)
            LOG("[hitch] game wait %llu ms further waits over 25 ms suppressed (limit=%u); see exported log\n",
                (unsigned long long)(wait_ns / 1000000ull), FRAME_DIAG_HITCH_LIMIT);
        return;
    }
    char line[512];
    snprintf(line, sizeof line, "[hitch] game wait %.1f ms: the game thread is %s", (double)wait_ns / 1e6, act);
    LOG("%s\n", line);
}

void frame_diag_hitch(uint64_t frame, uint64_t period_ns, uint64_t game_ns, uint64_t render_ns,
                      uint64_t gpu_ns, uint64_t blocked_ns, uint64_t vsync_ns, int present_interval,
                      const FrameDiagCounters *c) {
    if (period_ns <= FRAME_DIAG_HITCH_THRESHOLD_NS) return;
    uint32_t n = atomic_fetch_add_explicit(&g_hitch_lines, 1u, memory_order_relaxed);
    if (n >= FRAME_DIAG_HITCH_LIMIT) {
        if (atomic_fetch_add_explicit(&g_hitch_suppressed, 1u, memory_order_relaxed) == 0)
            LOG("[hitch] frame=%llu further frames over 25 ms suppressed (limit=%u); see exported log\n",
                (unsigned long long)frame, FRAME_DIAG_HITCH_LIMIT);
        return;
    }

    double p_ms = (double)period_ns / 1e6;
    double game_ms = (double)game_ns / 1e6, render_ms = (double)render_ns / 1e6, gpu_ms = (double)gpu_ns / 1e6;
    double file_ms = (double)c->file_ns / 1e6;
    double shader_build_ms = (double)c->shader_build_ns / 1e6;
    double shader_wait_ms = (double)c->shader_wait_ns / 1e6;
    double tex_ms = (double)(c->texture_decode_ns + c->texture_upload_ns) / 1e6;
    double cpu_ms = game_ms > render_ms ? game_ms : render_ms;
    double shader_ms = shader_build_ms > shader_wait_ms ? shader_build_ms : shader_wait_ms;

    const char *cause = "other";
    if (gpu_ms >= 2.0 && gpu_ms >= p_ms * 0.35 && gpu_ms >= cpu_ms * 0.80) cause = "gpu";
    else if (shader_ms >= 2.0 && shader_ms >= p_ms * 0.25) cause = "shader";
    else if (file_ms >= 2.0 && file_ms >= p_ms * 0.25) cause = "file";
    else if (tex_ms >= 2.0 && tex_ms >= p_ms * 0.25) cause = "texture";
    else if (cpu_ms >= 2.0 && cpu_ms >= p_ms * 0.40) cause = render_ms > game_ms ? "render-cpu" : "game-cpu";
    else if (vsync_ns) {
        uint64_t expected_ns = vsync_ns * (uint64_t)(present_interval > 0 ? present_interval : 1);
        if (period_ns * 2u >= expected_ns * 3u) cause = "cadence";
    }

    char wait_suffix[192] = "";
    if (strcmp(cause, "render-cpu") == 0 && blocked_ns >= 2000000ull) {
        snprintf(wait_suffix, sizeof wait_suffix,
                 " wait[fence=%.1f(%u) present=%.1f(%u) acq=%.1f(%u) mutex=%.1f(%u) game=%.1f(%u) pace=%.1f(%u)]",
                 (double)c->wait_ns[FRAME_DIAG_WAIT_FENCE] / 1e6, c->wait_n[FRAME_DIAG_WAIT_FENCE],
                 (double)c->wait_ns[FRAME_DIAG_WAIT_PRESENT] / 1e6, c->wait_n[FRAME_DIAG_WAIT_PRESENT],
                 (double)c->wait_ns[FRAME_DIAG_WAIT_ACQUIRE] / 1e6, c->wait_n[FRAME_DIAG_WAIT_ACQUIRE],
                 (double)c->wait_ns[FRAME_DIAG_WAIT_MUTEX] / 1e6, c->wait_n[FRAME_DIAG_WAIT_MUTEX],
                 (double)c->wait_ns[FRAME_DIAG_WAIT_GAME] / 1e6, c->wait_n[FRAME_DIAG_WAIT_GAME],
                 (double)c->wait_ns[FRAME_DIAG_WAIT_PACE] / 1e6, c->wait_n[FRAME_DIAG_WAIT_PACE]);
    }
    char line[512];
    snprintf(line, sizeof line,
             "[hitch] frame=%llu period=%.1fms game=%.1f render=%.1f gpu=%.1f file=%.1f(%u) "
             "shader_build=%.1f(%u) shader_wait=%.1f(%u) tex=%.1f(%u) blocked=%.1f vsync=%.2f interval=%d cause=%s%s",
             (unsigned long long)frame, p_ms, game_ms, render_ms, gpu_ms, file_ms, c->file_ops,
             shader_build_ms, c->shader_builds, shader_wait_ms, c->shader_waits, tex_ms, c->texture_ops,
             (double)blocked_ns / 1e6, (double)vsync_ns / 1e6, present_interval, cause, wait_suffix);
    LOG("%s\n", line);
}
