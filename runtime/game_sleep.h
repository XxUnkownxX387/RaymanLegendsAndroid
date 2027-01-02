// Experimental shortening of the game thread's 1 ms SleepThread at the single target site
// (main LR 0x8581f8), independent of wait_diag.  The setting is off by default; when it is on,
// only that call's requested duration becomes 50 us (the existing 50 ms slice loop and the core 0
// release/acquire around the SVC stay unchanged).  The game rechecks its own queue condition.
#pragma once
#include <stdbool.h>
#include <stdint.h>

#define GAME_SLEEP_SHORT_NS 50000ull
#define GAME_SLEEP_SLICE_NS 50000000ull
#define GAME_SLEEP_TARGET_LR_OFFSET 0x8581f8ull

// True only for the game thread's SleepThread at the target return address, with the setting on.
// wait_diag is deliberately not an input: the two settings are independent.
static inline bool game_sleep_short_applies(bool setting_on, bool is_game_thread, uint64_t lr,
                                            uint64_t main_base, int64_t req_ns) {
    return setting_on && is_game_thread && req_ns > 0 && lr == main_base + GAME_SLEEP_TARGET_LR_OFFSET;
}

static inline uint64_t game_sleep_effective_ns(bool shortened, int64_t req_ns) {
    return shortened ? GAME_SLEEP_SHORT_NS : (uint64_t)req_ns;
}

static inline uint64_t game_sleep_slice_ns(uint64_t remaining) {
    return remaining < GAME_SLEEP_SLICE_NS ? remaining : GAME_SLEEP_SLICE_NS;
}
