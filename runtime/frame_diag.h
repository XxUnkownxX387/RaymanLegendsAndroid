// Per-frame hitch diagnostics and bounded periodic telemetry. Counters are always active and cheap
// (atomic accumulators); the [hitch] log line is emitted for each frame whose period is over 25 ms,
// with its dominant cause. A [frame] summary (percentiles, waits, phase, device state) is emitted
// every ~2 s. The output is bounded (fixed line limits, fixed-size lines) and exported by
// MainActivity.
#pragma once
#include <stdint.h>

typedef enum {
    FRAME_DIAG_WAIT_FENCE = 0,
    FRAME_DIAG_WAIT_PRESENT,
    FRAME_DIAG_WAIT_ACQUIRE,
    FRAME_DIAG_WAIT_MUTEX,
    FRAME_DIAG_WAIT_GAME,    // render thread waiting for the game thread (q_more)
    FRAME_DIAG_WAIT_RENDER,  // game thread waiting for the render thread (queue full, wait id, drain)
    FRAME_DIAG_WAIT_PACE,
    FRAME_DIAG_WAIT_COUNT
} FrameDiagWait;

// Attribution of the presenting thread's blocked time (g_blocked_ns in kernel.c): where the
// time outside its frame work went. The sum matches the [hitch]/[frame] "blocked" figure.
typedef enum {
    FRAME_DIAG_BLOCK_KWAIT_SYNC = 0,  // WaitSynchronization (events, fences, services)
    FRAME_DIAG_BLOCK_KWAIT_MUTEX,
    FRAME_DIAG_BLOCK_KWAIT_CONDVAR,
    FRAME_DIAG_BLOCK_KWAIT_ARBITER,
    FRAME_DIAG_BLOCK_SLEEP,            // SleepThread
    FRAME_DIAG_BLOCK_CORE0,            // waiting for the virtual core's turn
    FRAME_DIAG_BLOCK_HOST,             // kernel_blocking_begin/end (GPU, render queue, drains)
    FRAME_DIAG_BLOCK_GRID,             // present frame limiter / vsync grid sleep
    FRAME_DIAG_BLOCK_COUNT
} FrameDiagBlock;

typedef struct {
    uint64_t file_ns;
    uint64_t shader_build_ns;
    uint64_t shader_wait_ns;
    uint64_t texture_decode_ns;
    uint64_t texture_upload_ns;
    uint64_t wait_ns[FRAME_DIAG_WAIT_COUNT];
    uint64_t blocked_ns[FRAME_DIAG_BLOCK_COUNT];
    uint32_t file_ops;
    uint32_t shader_builds;
    uint32_t shader_waits;
    uint32_t texture_ops;
    uint32_t wait_n[FRAME_DIAG_WAIT_COUNT];
    uint32_t blocked_n[FRAME_DIAG_BLOCK_COUNT];
} FrameDiagCounters;

void frame_diag_file(uint64_t ns);
void frame_diag_shader_build(uint64_t ns);
void frame_diag_shader_wait(uint64_t ns);
void frame_diag_texture_decode(uint64_t ns);
void frame_diag_texture_upload(uint64_t ns);
// Bounded wait accounting for render-thread and presentation stalls (ns and count).
void frame_diag_wait(FrameDiagWait kind, uint64_t ns);
// Blocked-time attribution (called by the thread whose g_blocked_ns is counted; per-thread
// counters collected by frame_diag_take() on the presenting thread).
void frame_diag_block(FrameDiagBlock kind, uint64_t ns);
FrameDiagCounters frame_diag_take(void);

// Frame number currently being built (stamped on wait diag events by kernel.c): set by vk_pace_frame
// before the frame's work starts, read by any thread with a wait to record.
void frame_diag_set_frame(uint64_t frame);
uint64_t frame_diag_current_frame(void);

// Records every presented frame for the periodic [frame] summary (game thread, once per frame).
void frame_diag_frame(uint64_t frame, uint64_t period_ns, uint64_t game_ns, uint64_t render_ns,
                      uint64_t gpu_ns, uint64_t blocked_ns, uint64_t vsync_ns, int present_interval,
                      const FrameDiagCounters *c);

// One bounded [hitch] line when period_ns > 25 ms. Times are host monotonic ns.
void frame_diag_hitch(uint64_t frame, uint64_t period_ns, uint64_t game_ns, uint64_t render_ns,
                      uint64_t gpu_ns, uint64_t blocked_ns, uint64_t vsync_ns, int present_interval,
                      const FrameDiagCounters *c);

// One bounded [hitch] line when the render thread waited > 25 ms for the game
// (the game thread's activity is described by kernel_game_activity).
void frame_diag_game_wait(uint64_t wait_ns);
