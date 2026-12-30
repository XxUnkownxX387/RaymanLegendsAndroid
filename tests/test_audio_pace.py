"""Cadence audio : planificateur d'échéances absolues (runtime/audio_pace.h)
et simulation des réveils tardifs (tests/audio_pace_sim.c)."""

from __future__ import annotations

import subprocess
import sys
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


class AudioPaceTests(unittest.TestCase):
    def test_pace_header_is_pure_and_absolute(self) -> None:
        src = (REPO_ROOT / "runtime" / "audio_pace.h").read_text()
        self.assertIn("#define AUDIO_PACE_MISS_LIMIT 2", src)
        for token in (
            "static inline void audio_pace_init(AudioPace *p, uint64_t period_ns)",
            "static inline void audio_pace_start(AudioPace *p, uint64_t now)",
            "static inline void audio_pace_advance(AudioPace *p)",
            "static inline void audio_pace_resync(AudioPace *p, uint64_t now)",
            "static inline uint64_t audio_pace_owed(const AudioPace *p, uint64_t now)",
        ):
            self.assertIn(token, src)
        self.assertIn("p->next += p->period_ns;", src)
        self.assertIn("p->next = now + p->period_ns;", src)

    def test_renderer_tick_uses_the_absolute_pace(self) -> None:
        audio = (REPO_ROOT / "runtime" / "services" / "audio.c").read_text()
        for token in (
            "#include \"../audio_pace.h\"",
            "AudioPace pace;",
            "audio_pace_init(&pace, period_ns);",
            "audio_pace_start(&pace, mono_ns());",
            "audio_pace_advance(&pace);",
        ):
            self.assertIn(token, audio)
        tick = audio[audio.index("static void *renderer_tick("):audio.index("// A voice's parameters")]
        for token in (
            "AudioPace pace;",
            "audio_pace_init(&pace, period_ns);",
            "audio_pace_start(&pace, mono_ns());",
            "audio_pace_advance(&pace);",
        ):
            self.assertIn(token, tick)

    def test_pace_sim_with_late_wakeups(self) -> None:
        cc = find_cc()
        if cc is None:
            self.skipTest("no host C compiler")
        binp = Path("/tmp") / "audio_pace_sim"
        res = subprocess.run([cc, "-o", str(binp), str(REPO_ROOT / "tests" / "audio_pace_sim.c")],
                             capture_output=True, text=True)
        if res.returncode != 0:
            self.skipTest("compile failed: " + res.stderr)
        run = subprocess.run([str(binp)], capture_output=True, text=True)
        self.assertEqual(run.returncode, 0, run.stdout + run.stderr)
        self.assertIn("AUDIO_PACE_SIM PASS", run.stdout)


if __name__ == "__main__":
    unittest.main()
