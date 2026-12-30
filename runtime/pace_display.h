// Display/simulation decoupling for the frame pacer (pure helpers, testable on the host).
//
// The simulation always runs at the sim rate (60 fps); the display rate is only a cap on how many
// simulation frames are actually shown. PaceDisplay picks which simulation frames are presented so
// the shown frames are evenly spread (a Bresenham-style ratio), and PaceRateLog counts sim/shown
// frames over a one-second window for the "[pace] sim=N/s present=N/s target=N" line.
#pragma once
#include <stdbool.h>
#include <stdint.h>
#include <stdio.h>

// Picks which frames are shown for a fixed sim/display rate ratio.
typedef struct {
    uint32_t sim_fps;      // simulation rate (frames produced per second)
    uint32_t display_fps;  // display cap (frames shown per second); 0 = unlimited (show all)
    uint64_t acc;          // ratio accumulator
} PaceDisplay;

static inline void pace_display_set(PaceDisplay *p, uint32_t sim_fps, uint32_t display_fps) {
    if (p->sim_fps != sim_fps || p->display_fps != display_fps) {
        p->sim_fps = sim_fps;
        p->display_fps = display_fps;
        // Start one frame before a shown one, so the first frame after a (re)start is shown and the
        // shown frames stay evenly spread.
        p->acc = (display_fps && display_fps < sim_fps) ? (uint64_t)sim_fps - display_fps : 0;
    }
}

// Called once per simulation frame. Returns true when this frame should be shown.
static inline bool pace_display_frame(PaceDisplay *p) {
    if (!p->sim_fps) return true;
    // No display cap, or the display can keep up with (or exceed) the simulation: show every frame.
    if (!p->display_fps || p->display_fps >= p->sim_fps) return true;
    p->acc += p->display_fps;
    if (p->acc >= p->sim_fps) {
        p->acc -= p->sim_fps;
        return true;
    }
    return false;
}

// One-second sim/present counters. Feed every simulation frame with whether it was shown; once a
// second has elapsed pace_rate_tick fills `line` ("[pace] sim=.. present=.. target=..") and returns
// true. `now_ns` is a monotonic clock (plat_now_ns on device, a fake clock in host tests).
#define PACE_RATE_WINDOW_NS 1000000000ull

typedef struct {
    uint64_t window_start_ns;
    uint32_t sim;
    uint32_t shown;
    bool started;
} PaceRateLog;

static inline bool pace_rate_tick(PaceRateLog *l, uint64_t now_ns, bool shown, uint32_t target_fps,
                                  char *line, size_t line_size) {
    if (!l->started) {
        l->started = true;
        l->window_start_ns = now_ns;
    }
    l->sim++;
    if (shown) l->shown++;
    uint64_t elapsed = now_ns - l->window_start_ns;
    if (elapsed < PACE_RATE_WINDOW_NS) return false;
    // Count over the actual elapsed window (the first window starts at the first frame, not at t=0).
    uint32_t sim_rate = (uint32_t)(((uint64_t)l->sim * 1000000000ull + elapsed / 2) / elapsed);
    uint32_t present_rate = (uint32_t)(((uint64_t)l->shown * 1000000000ull + elapsed / 2) / elapsed);
    if (line && line_size)
        snprintf(line, line_size, "[pace] sim=%u/s present=%u/s target=%u", sim_rate, present_rate, target_fps);
    l->window_start_ns = now_ns;
    l->sim = 0;
    l->shown = 0;
    return true;
}
