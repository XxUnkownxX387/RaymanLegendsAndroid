// Simulation of the absolute-deadline frame pace (runtime/audio_pace.h),
// with late wakeups. Mirrors the renderer_tick loop: each iteration
// renders one frame; the loop sleeps until the next deadline; a late
// wakeup (the virtual clock jumping ahead) is caught up only up to
// AUDIO_PACE_MISS_LIMIT frames, then the schedule resynchronizes.
#include "../runtime/audio_pace.h"
#include <stdio.h>

#define PERIOD 5000000ull  // 5 ms: 200 frames/s at 48 kHz / 240-sample frames

static int failures;
#define CHECK(cond, msg) do { if (!(cond)) { printf("FAIL %s\n", msg); failures++; } else printf("ok %s\n", msg); } while (0)

// One loop iteration of the paced renderer: the frame is rendered at the
// current virtual time (the loop sleeps until the next deadline first),
// then the schedule advances by one period.
static uint64_t pace_step(AudioPace *p, uint64_t t) {
    // Bounded catch-up: more than AUDIO_PACE_MISS_LIMIT frames late -> resync.
    if (p->next && t > p->next && audio_pace_owed(p, t) > AUDIO_PACE_MISS_LIMIT)
        audio_pace_resync(p, t);
    if (p->next > t) t = p->next;  // sleep until the next deadline
    audio_pace_advance(p);
    return t;
}

int main(void) {
    // API contracts.
    AudioPace p;
    audio_pace_init(&p, PERIOD);
    CHECK(p.next == 0, "init: next == 0");
    audio_pace_start(&p, 1000);
    CHECK(p.next == 1000 + PERIOD, "start: next = now + period");
    audio_pace_advance(&p);
    CHECK(p.next == 1000 + 2 * PERIOD, "advance: next += period");
    audio_pace_resync(&p, 5000);
    CHECK(p.next == 5000 + PERIOD, "resync: next = now + period");
    CHECK(audio_pace_owed(&p, 5000) == 0, "owed: 0 before the deadline");
    CHECK(audio_pace_owed(&p, 5000 + PERIOD - 1) == 0, "owed: 0 just before the deadline");
    CHECK(audio_pace_owed(&p, 5000 + PERIOD) == 0, "owed: 0 at the deadline");
    CHECK(audio_pace_owed(&p, 5000 + 2 * PERIOD) == 1, "owed: 1 after one period late");

    // Steady state: frames due every period, none late.
    audio_pace_init(&p, PERIOD);
    audio_pace_start(&p, 0);
    uint64_t t = 0;
    uint64_t times[16];
    for (int i = 0; i < 8; i++) {
        t = pace_step(&p, t);
        times[i] = t;
    }
    for (int i = 0; i < 8; i++)
        CHECK(times[i] == (uint64_t)(i + 1) * PERIOD, "steady: frame i due at (i+1)*period");
    CHECK(times[7] == 8 * PERIOD, "steady: the last frame is on schedule");

    // Late wakeup of 2 periods: the catch-up is bounded (at most AUDIO_PACE_MISS_LIMIT
    // frames are owed), then the schedule continues from the last frame.
    audio_pace_init(&p, PERIOD);
    audio_pace_start(&p, 0);
    t = 0;
    for (int i = 0; i < 4; i++) { t = pace_step(&p, t); t += PERIOD; }
    t += 2 * PERIOD;  // a stall of 2 periods
    CHECK(audio_pace_owed(&p, t) <= AUDIO_PACE_MISS_LIMIT, "late: catch-up is bounded");
    for (int i = 0; i < 4; i++) { t = pace_step(&p, t); t += PERIOD; }

    // Late wakeup of 4 periods: more than AUDIO_PACE_MISS_LIMIT frames late
    // -> the schedule resynchronizes (next = now + period).
    audio_pace_init(&p, PERIOD);
    audio_pace_start(&p, 0);
    t = 0;
    for (int i = 0; i < 4; i++) { t = pace_step(&p, t); t += PERIOD; }
    t += 4 * PERIOD;  // a stall of 4 periods
    CHECK(audio_pace_owed(&p, t) > AUDIO_PACE_MISS_LIMIT, "late>limit: more than the limit frames late");
    if (p.next && t > p.next && audio_pace_owed(&p, t) > AUDIO_PACE_MISS_LIMIT)
        audio_pace_resync(&p, t);
    CHECK(p.next == t + PERIOD, "late>limit: resync next = now + period");

    printf(failures ? "AUDIO_PACE_SIM FAIL %d\n" : "AUDIO_PACE_SIM PASS\n", failures);
    return failures ? 1 : 0;
}
