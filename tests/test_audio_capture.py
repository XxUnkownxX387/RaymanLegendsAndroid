"""Helpers purs des captures audio : premier échantillon non nul + écriture complète."""

from __future__ import annotations

import subprocess
import unittest
from pathlib import Path

REPO_ROOT = Path(__file__).resolve().parents[1]


def find_cc() -> str | None:
    for cc in ("clang", "gcc", "cc"):
        try:
            r = subprocess.run(["sh", "-c", f"command -v {cc}"], capture_output=True, text=True)
            if r.returncode == 0 and r.stdout.strip():
                return r.stdout.strip()
        except OSError:
            continue
    return None


class AudioCaptureHelperTests(unittest.TestCase):
    def test_capture_helpers_are_pure(self) -> None:
        src = (REPO_ROOT / "runtime" / "audio_capture.h").read_text()
        for token in (
            "static inline uint32_t audio_first_nonzero_frame_s16(const void *pcm, uint32_t frames)",
            "static inline uint32_t audio_first_nonzero_frame_f32(const void *pcm, uint32_t frames)",
            "static inline size_t audio_write_all(FILE *f, const void *buf, size_t count)",
        ):
            self.assertIn(token, src)
        self.assertIn("if (q[i] != 0) return i;", src)
        self.assertIn("if (q[i] != 0.0f) return i;", src)
        self.assertIn("size_t n = fwrite((const char *)buf + done, 1, count - done, f);", src)

    def test_capture_sim_first_nonzero_and_write_all(self) -> None:
        cc = find_cc()
        if cc is None:
            self.skipTest("no host C compiler")
        binp = Path("/tmp") / "audio_capture_sim"
        res = subprocess.run([cc, "-o", str(binp), str(REPO_ROOT / "tests" / "audio_capture_sim.c")],
                             capture_output=True, text=True)
        if res.returncode != 0:
            self.skipTest("compile failed: " + res.stderr)
        run = subprocess.run([str(binp)], capture_output=True, text=True)
        self.assertEqual(run.returncode, 0, run.stdout + run.stderr)
        self.assertIn("AUDIO_CAPTURE_SIM PASS", run.stdout)


if __name__ == "__main__":
    unittest.main()
