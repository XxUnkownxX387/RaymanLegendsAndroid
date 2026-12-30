// Behavior test for the display/simulation decoupling (runtime/pace_display.h):
//  - the shown-frame ratio (30 display out of 60 sim, 20, 60, unlimited),
//  - the once-a-second [pace] line counts sim and shown frames over a fake clock.
#include "../runtime/pace_display.h"
#include <stdio.h>
#include <string.h>

static int failures;
#define CHECK(cond, msg) do { if (!(cond)) { printf("FAIL %s\n", msg); failures++; } else printf("ok %s\n", msg); } while (0)

// Run `frames` sim frames at a fixed ratio, return the number shown.
static int run_ratio(uint32_t sim, uint32_t display, int frames) {
    PaceDisplay d;
    pace_display_set(&d, sim, display);
    int shown = 0;
    for (int i = 0; i < frames; i++)
        if (pace_display_frame(&d)) shown++;
    return shown;
}

int main(void) {
    // 60 sim frames at a 30 fps display cap: exactly one of every two is shown.
    CHECK(run_ratio(60, 30, 60) == 30, "30 display: 30 of 60 frames shown");
    // 60 fps display: every frame shown.
    CHECK(run_ratio(60, 60, 60) == 60, "60 display: all 60 shown");
    // 20 fps display: one of every three.
    CHECK(run_ratio(60, 20, 60) == 20, "20 display: 20 of 60 shown");
    // Unlimited (0): all frames shown.
    CHECK(run_ratio(60, 0, 60) == 60, "unlimited display: all shown");
    // A display faster than the sim cannot show more than produced.
    CHECK(run_ratio(30, 120, 30) == 30, "120 cap with 30 sim: all 30 shown");
    // 45 fps cap over 60 frames: 45 shown (ratio 3/4, evenly spread).
    CHECK(run_ratio(60, 45, 60) == 45, "45 display: 45 of 60 shown");

    // Even spread at 30: the pattern over two frames is show/skip, not two shows then two skips.
    {
        PaceDisplay d;
        pace_display_set(&d, 60, 30);
        int pattern[4] = {0};
        for (int i = 0; i < 4; i++) pattern[i] = pace_display_frame(&d) ? 1 : 0;
        CHECK(pattern[0] == 1 && pattern[1] == 0 && pattern[2] == 1 && pattern[3] == 0,
              "30 display: show/skip evenly alternated");
    }

    // Rate log: 60 frames spanning ~1 s (17 ms apart), every other shown -> sim=60 present=30 target=30.
    {
        PaceRateLog r;
        memset(&r, 0, sizeof r);
        char line[160] = "";
        bool fired = false;
        const uint64_t step = 17000000ull;  // 17 ms: the 60th frame (i=59) is at 1003 ms, closing the window
        for (int i = 0; i < 60; i++) {
            uint64_t now = (uint64_t)i * step;
            bool shown = (i % 2) == 0;
            if (pace_rate_tick(&r, now, shown, 30, line, sizeof line)) fired = true;
        }
        CHECK(fired, "rate log fires after ~1 s");
        CHECK(strstr(line, "[pace] sim=60/s") != NULL, "log line reports sim=60/s");
        CHECK(strstr(line, "present=30/s") != NULL, "log line reports present=30/s");
        CHECK(strstr(line, "target=30") != NULL, "log line reports target=30");
        printf("line: %s\n", line);
    }

    // The log fires at most once per second (not every frame).
    {
        PaceRateLog r;
        memset(&r, 0, sizeof r);
        char line[160];
        int fires = 0;
        for (int i = 0; i < 120; i++) {
            uint64_t now = (uint64_t)i * (1000000000ull / 60);
            if (pace_rate_tick(&r, now, true, 60, line, sizeof line)) fires++;
        }
        CHECK(fires == 1, "rate log fires once over ~2 s window boundary (first second)");
    }

    printf(failures ? "PACE_DISPLAY_SIM FAIL %d\n" : "PACE_DISPLAY_SIM PASS\n", failures);
    return failures ? 1 : 0;
}
