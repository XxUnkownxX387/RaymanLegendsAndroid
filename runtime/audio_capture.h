// Pure capture helpers (testable without SDL): the first non-null sample of
// a capture buffer, and a write that loops over short fwrite results.
#pragma once
#include <stdint.h>
#include <stdio.h>

// First non-null sample index of pcm (s16 or f32 samples, `frames` of them).
// Returns frames if every sample is null.
static inline uint32_t audio_first_nonzero_frame_s16(const void *pcm, uint32_t frames) {
    const int16_t *q = (const int16_t *)pcm;
    for (uint32_t i = 0; i < frames; i++)
        if (q[i] != 0) return i;
    return frames;
}

static inline uint32_t audio_first_nonzero_frame_f32(const void *pcm, uint32_t frames) {
    const float *q = (const float *)pcm;
    for (uint32_t i = 0; i < frames; i++)
        if (q[i] != 0.0f) return i;
    return frames;
}

// Write the whole buffer to f, looping over short fwrite results.
// Returns the number of bytes written (short only on error).
static inline size_t audio_write_all(FILE *f, const void *buf, size_t count) {
    size_t done = 0;
    while (done < count) {
        size_t n = fwrite((const char *)buf + done, 1, count - done, f);
        if (n == 0) break;
        done += n;
    }
    return done;
}
