/* Host simulation of the game-sleep shortening decision and its bounded call duration
 * (runtime/game_sleep.h, used by kernel.c SleepThread case 0x0B), plus its WAITDIAG v2 line.
 */
#include <stdio.h>
#include <stdlib.h>
#include <string.h>

#include "../runtime/game_sleep.h"
#include "../runtime/waitdiag.h"

static int failures;

static void check(int cond, const char *what) {
    if (!cond) {
        fprintf(stderr, "FAIL: %s\n", what);
        failures++;
    }
}

// Mirrors the SleepThread loop in kernel.c: fixed deadline = start + effective duration,
// slices of at most 50 ms; nanosleep wakes d + oversleep later.  Returns real elapsed ns.
static uint64_t simulate_sleep_call(bool shortened, int64_t req_ns, uint64_t oversleep_ns, int *slices_out) {
    uint64_t start = 1000000000ull;
    uint64_t end = start + game_sleep_effective_ns(shortened, req_ns);
    uint64_t now = start;
    int slices = 0;
    while (now < end) {
        uint64_t d = game_sleep_slice_ns(end - now);
        now += d + oversleep_ns;
        slices++;
    }
    if (slices_out) *slices_out = slices;
    return now - start;
}

static void test_target_decision(void) {
    const uint64_t base = 0x700000000ull;
    const uint64_t target = base + 0x8581f8ull;
    check(game_sleep_short_applies(true, true, target, base, 1000000), "target game thread shortens");
    check(!game_sleep_short_applies(false, true, target, base, 1000000), "setting off does not shorten");
    check(!game_sleep_short_applies(true, false, target, base, 1000000), "other thread does not shorten");
    check(!game_sleep_short_applies(true, true, base + 0x8581f4ull, base, 1000000),
          "neighbouring LR does not shorten");
    check(!game_sleep_short_applies(true, true, target, base, 0), "non-positive sleep does not shorten");
    check(game_sleep_effective_ns(true, 1000000) == 50000ull, "shortened effective duration is 50 us");
    check(game_sleep_effective_ns(false, 1000000) == 1000000ull, "off keeps the requested 1 ms");
    check(GAME_SLEEP_SHORT_NS == 50000ull, "short constant is 50000 ns");
}

static void test_each_call_is_bounded(void) {
    // "A few ms at most": even with up to 2 ms of scheduler oversleep, one shortened SVC call
    // finishes in ~2.05 ms, well under 5 ms, in a single nanosleep slice.
    const uint64_t max_call_ns = 5000000ull;
    const uint64_t oversleeps[] = {0ull, 1000ull, 10000ull, 100000ull, 500000ull, 2000000ull};
    for (size_t i = 0; i < sizeof oversleeps / sizeof oversleeps[0]; i++) {
        int slices = 0;
        uint64_t actual = simulate_sleep_call(true, 1000000, oversleeps[i], &slices);
        check(slices == 1, "one nanosleep slice per shortened call");
        check(actual >= GAME_SLEEP_SHORT_NS, "shortened call covers at least 50 us");
        check(actual <= max_call_ns, "each shortened call lasts at most a few ms");
    }
    int off_slices = 0;
    uint64_t off_actual = simulate_sleep_call(false, 1000000, 0, &off_slices);
    check(off_slices == 1, "unchanged 1 ms sleep still one slice");
    check(off_actual == 1000000ull, "setting off preserves the 1 ms duration");
}

static void test_export_counters(void) {
    WaitDiagSession s;
    waitdiag_session_init(&s);
    s.sleep_short_count = 3;
    s.sleep_short_total_ns = 500000;
    s.sleep_short_max_ns = 200000;
    char *out = waitdiag_session_export(&s);
    check(out != NULL, "session export allocated");
    if (out) {
        check(strstr(out, "[SLEEP_SHORT] shortened=3 total_real_ms=0.500 max_ms=0.200\n") != NULL,
              "session export carries shortened count, total real ms and max");
        free(out);
    }
    char *small = waitdiag_sleep_short_export(2, 120000, 70000);
    check(small != NULL, "minimal sleep-short export allocated");
    if (small) {
        check(strstr(small, "===== WAITDIAG v2 =====\n") != NULL, "minimal export header");
        check(strstr(small, "[SLEEP_SHORT] shortened=2 total_real_ms=0.120 max_ms=0.070\n") != NULL,
              "minimal export carries the independent counters");
        free(small);
    }
    waitdiag_session_free(&s);
}

int main(void) {
    test_target_decision();
    test_each_call_is_bounded();
    test_export_counters();
    if (failures) {
        fprintf(stderr, "%d GAME_SLEEP_SIM FAILURE(S)\n", failures);
        return 1;
    }
    printf("GAME_SLEEP_SIM PASS\n");
    return 0;
}
