// Pure frame-pace planner for the renderer (testable without SDL).
// Frames are scheduled on absolute deadlines: each rendered frame advances
// the schedule by one period (next += period_ns). A frame whose deadline
// has already passed when the renderer is ready is caught up, but the
// catch-up is bounded: at most AUDIO_PACE_MISS_LIMIT frames are rendered
// late; beyond that the schedule resynchronizes (next = now + period_ns)
// and the missed frames are dropped (no burst).
#pragma once
#include <stdint.h>

#define AUDIO_PACE_MISS_LIMIT 2

typedef struct {
    uint64_t period_ns;
    uint64_t next;   // absolute deadline of the next frame (0: not started)
} AudioPace;

static inline void audio_pace_init(AudioPace *p, uint64_t period_ns) {
    p->period_ns = period_ns;
    p->next = 0;
}

static inline void audio_pace_start(AudioPace *p, uint64_t now) {
    p->next = now + p->period_ns;
}

static inline void audio_pace_advance(AudioPace *p) {
    p->next += p->period_ns;
}

static inline void audio_pace_resync(AudioPace *p, uint64_t now) {
    p->next = now + p->period_ns;
}

static inline uint64_t audio_pace_owed(const AudioPace *p, uint64_t now) {
    if (!p->next || p->next > now) return 0;
    return (now - p->next) / p->period_ns;
}
