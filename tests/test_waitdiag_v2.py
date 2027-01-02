"""Simulation hôte du modèle WAITDIAG v2 (export complet, 6000 hitches, causes, envoyeurs)."""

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


class WaitDiagV2SimulationTests(unittest.TestCase):
    def test_waitdiag_model_is_header_only_and_dynamic(self) -> None:
        h = (REPO_ROOT / "runtime" / "waitdiag.h").read_text()
        for token in (
            "static inline WaitDiagCause waitdiag_classify(",
            "static inline char *waitdiag_session_export(const WaitDiagSession *s)",
            "static inline int waitdiag_session_record_hitch(WaitDiagSession *s, const WaitDiagHitch *in)",
            "static inline void waitdiag_session_apply_send(WaitDiagSession *s, const WaitDiagSendEvent *e, int is_hitch)",
            "static inline void waitdiag_aggregate_jobs(WaitDiagHitch *h, const WaitDiagJobEvent *jobs, uint32_t n)",
            "#define WAITDIAG_JOB_TOP 10",
            "[EXPORT_CONTROL] hitches_seen=%llu hitches_summarized=%u sends_captured=%llu ",
            "[HITCH_SUMMARY] frame=%llu period=%.1fms cause=%s game_sleep=%.1fms qempty=%d ",
            "[CAUSE_TOTALS]",
            "[JOB_CONTROL] jobs_captured=%llu hitches_with_jobs=%u top_functions=%d",
            "[JOB_SUMMARY] frame=%llu jobs=%llu total_ms=%.2f exec_ms=%.2f blocked_ms=%.2f",
            "[JOB_TOP] frame=%llu rank=%u func=%llx jobs=%llu total_ms=%.2f avg_ms=%.2f ",
            "blocked_kinds=%s",
            "[SENDER_TABLE] senders=%u sends_to_game_queue=%llu",
            "[SENDER_ROW] tid=%llu lr=%llx sends=%llu sends_hitch=%llu ",
            "[NO_SENDS]",
            "[EXPORT_NOTE]",
            "cette_file", "autre_attente", "calcul", "GPU", "inconnu",
        ):
            self.assertIn(token, h)
        for old in ("WAIT_DIAG_MAX_SLEEPS", "WAIT_DIAG_MAX_SENDS", "char out[32768]"):
            self.assertNotIn(old, h)

    def test_waitdiag_simulation_export(self) -> None:
        cc = find_cc()
        if cc is None:
            self.skipTest("no host C compiler")
        binp = Path("/tmp") / "waitdiag_sim"
        res = subprocess.run(
            [cc, "-std=gnu11", "-O2", "-Wall", "-Wextra", "-o", str(binp),
             str(REPO_ROOT / "tests" / "waitdiag_sim.c")],
            capture_output=True, text=True,
        )
        if res.returncode != 0:
            self.fail("compile failed: " + res.stderr)
        run = subprocess.run([str(binp)], capture_output=True, text=True)
        self.assertEqual(run.returncode, 0, run.stdout + run.stderr)
        self.assertIn("WAITDIAG_SIM PASS", run.stdout)


if __name__ == "__main__":
    unittest.main()
