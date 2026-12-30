// Simulation of the pure capture helpers (runtime/audio_capture.h):
// first non-null sample and a write that loops over short fwrite results.
#include "../runtime/audio_capture.h"
#include <stdio.h>
#include <string.h>

static int failures;
#define CHECK(cond, msg) do { if (!(cond)) { printf("FAIL %s\n", msg); failures++; } else printf("ok %s\n", msg); } while (0)

int main(void) {
    float f[5] = {0.0f, 0.0f, 1.0f, 0.0f, 2.0f};
    CHECK(audio_first_nonzero_frame_f32(f, 5) == 2, "f32: first non-null at index 2");
    float z[4] = {0.0f, 0.0f, 0.0f, 0.0f};
    CHECK(audio_first_nonzero_frame_f32(z, 4) == 4, "f32: all null returns 4");
    int16_t s[4] = {0, 0, -5, 0};
    CHECK(audio_first_nonzero_frame_s16(s, 4) == 2, "s16: first non-null at index 2");
    int16_t z2[3] = {0, 0, 0};
    CHECK(audio_first_nonzero_frame_s16(z2, 3) == 3, "s16: all null returns 3");

    FILE *out = tmpfile();
    CHECK(out != NULL, "tmpfile");
    char buf[8] = "abcdefgh";
    size_t n = audio_write_all(out, buf, 8);
    CHECK(n == 8, "write_all writes all bytes");
    CHECK(fseek(out, 0, SEEK_SET) == 0, "rewind");
    char back[8] = {0};
    CHECK(fread(back, 1, 8, out) == 8 && memcmp(back, buf, 8) == 0, "write_all content");
    fclose(out);

    printf(failures ? "AUDIO_CAPTURE_SIM FAIL %d\n" : "AUDIO_CAPTURE_SIM PASS\n", failures);
    return failures ? 1 : 0;
}
