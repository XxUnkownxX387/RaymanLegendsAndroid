"""Essai de sommeil jeu raccourci (50 µs) : réglage indépendant, site unique, export et borne."""

from __future__ import annotations

import shutil
import subprocess
import unittest
from pathlib import Path

REPO_ROOT = Path(__file__).resolve().parents[1]


def read(rel: str) -> str:
    return (REPO_ROOT / rel).read_text(encoding="utf-8")


class GameSleepShorteningTests(unittest.TestCase):
    def test_setting_is_off_by_default_and_independent(self) -> None:
        sh = read("runtime/settings.h")
        sc = read("runtime/settings.c")
        kc = read("runtime/kernel.c")
        kt = read("app/src/main/java/com/raylegends/beta/ui/GameSettingsSection.kt")
        self.assertIn("bool game_sleep_50us;", sh)
        self.assertIn(".game_sleep_50us = false,", sc)
        self.assertIn('else if (!strcmp(key, "game_sleep_50us")) g_settings.game_sleep_50us = atoi(val) != 0;', sc)
        self.assertIn("bool settings_game_sleep_50us(void) { return g_settings.game_sleep_50us; }", sc)
        self.assertIn("g_settings.game_sleep_50us = d->game_sleep_50us;", sc)
        self.assertIn('fprintf(f, "game_sleep_50us = %d\\n", g_settings.game_sleep_50us ? 1 : 0);', sc)
        self.assertIn("extern __attribute__((weak)) bool settings_game_sleep_50us(void);", kc)
        self.assertIn('GSetting("game_sleep_50us"', kt)
        # Independent of wait_diag.
        self.assertNotIn(".wait_diag = true", sc)
        self.assertNotIn("game_sleep_50us = 1", sc)

    def test_shortening_is_only_the_target_game_site_and_keeps_core_handling(self) -> None:
        kc = read("runtime/kernel.c")
        sleep_case = kc[kc.index("case 0x0B: {  // SleepThread"):kc.index("case 0x0C: {  // GetThreadPriority")]
        self.assertIn("settings_game_sleep_50us && settings_game_sleep_50us()", sleep_case)
        self.assertIn("t_cur == g_game_thread", sleep_case)
        self.assertIn("lr == MAIN_BASE + 0x8581f8", sleep_case)
        self.assertIn("game_sleep_effective_ns(shorten_game_sleep, ns)", sleep_case)
        self.assertIn("uint64_t d = end - now < 50000000 ? end - now : 50000000;", sleep_case)
        self.assertIn("nanosleep(&ts, NULL);", sleep_case)
        self.assertIn("game_sleep_note_shortened(actual);", sleep_case)
        # The shortening decision must not depend on wait_diag_on/settings_wait_diag.
        cond = sleep_case[sleep_case.index("bool shorten_game_sleep"):sleep_case.index("uint64_t sleep_ns")]
        self.assertNotIn("wait_diag", cond)
        self.assertNotIn("waitdiag", cond)
        # No futex, condvar or polling loop added for this experiment.
        for forbidden in ("job_poll_fix", "futex", "pthread_cond", "condvar"):
            self.assertNotIn(forbidden, sleep_case)
        self.assertNotIn("while (", sleep_case[sleep_case.index("uint64_t start = plat_now_ns();"):
                                             sleep_case.index("uint64_t actual = plat_now_ns() - start;")])
        # Core 0 release/acquire around blocking SVCs is untouched in rt_svc.
        self.assertIn("if (blocks) core0_release(t_cur);", kc)
        self.assertIn("if (blocks) core0_acquire(t_cur);", kc)
        self.assertIn("bool blocks = svc_blocks(imm);", kc)
        # Header contract used by the host simulation.
        gh = read("runtime/game_sleep.h")
        for token in (
            "#define GAME_SLEEP_SHORT_NS 50000ull",
            "#define GAME_SLEEP_TARGET_LR_OFFSET 0x8581f8ull",
            "static inline bool game_sleep_short_applies(",
            "static inline uint64_t game_sleep_effective_ns(",
            "static inline uint64_t game_sleep_slice_ns(",
        ):
            self.assertIn(token, gh)

    def test_export_reports_shortened_calls_even_when_wait_diag_off(self) -> None:
        kc = read("runtime/kernel.c")
        wh = read("runtime/waitdiag.h")
        main = read("app/src/main/java/com/raylegends/beta/MainActivity.kt")
        self.assertIn("waitdiag_fill_sleep_short(&copy);", kc)
        self.assertIn("waitdiag_sleep_short_export(short_count, short_total, short_max)", kc)
        self.assertIn("[SLEEP_SHORT] shortened=%llu total_real_ms=%.3f max_ms=%.3f", wh)
        self.assertIn("static inline char *waitdiag_sleep_short_export(", wh)
        self.assertIn("sleep_short_count = src->sleep_short_count;", kc)
        self.assertIn("nativeOnlySleepShort", main)
        self.assertIn("startsWith(\"[SLEEP_SHORT]\")", main)

    def test_each_shortened_call_lasts_at_most_a_few_ms(self) -> None:
        cc = None
        for name in ("clang", "gcc", "cc"):
            if shutil.which(name):
                cc = name
                break
        if cc is None:
            self.skipTest("no host C compiler")
        binp = Path("/tmp") / "game_sleep_sim"
        res = subprocess.run(
            [cc, "-std=gnu11", "-O2", "-Wall", "-Wextra", "-o", str(binp),
             str(REPO_ROOT / "tests" / "game_sleep_sim.c")],
            capture_output=True, text=True,
        )
        if res.returncode != 0:
            self.fail("compile failed: " + res.stderr)
        run = subprocess.run([str(binp)], capture_output=True, text=True)
        self.assertEqual(run.returncode, 0, run.stdout + run.stderr)
        self.assertIn("GAME_SLEEP_SIM PASS", run.stdout)


if __name__ == "__main__":
    unittest.main()
