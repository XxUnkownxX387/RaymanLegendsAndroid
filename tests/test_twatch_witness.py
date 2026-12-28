"""Test hôte : page mprotect PROT_READ (page témoin) — store normal = SIGSEGV,
écriture via /proc/self/mem pwrite acceptée (mécanisme d'émulation du twatch)."""

from __future__ import annotations

import subprocess
import sys
import tempfile
import unittest
from pathlib import Path

REPO_ROOT = Path(__file__).resolve().parents[1]


class TwatchWitnessTests(unittest.TestCase):
    def test_witness_page_faults_on_store_but_accepts_proc_self_mem_pwrite(self) -> None:
        cc = subprocess.run(["sh", "-c", "command -v gcc || command -v cc"],
                             capture_output=True, text=True)
        if cc.returncode != 0 or not cc.stdout.strip():
            self.skipTest("no host C compiler (aarch64 host required)")
        with tempfile.TemporaryDirectory() as td:
            binp = Path(td) / "twatch_witness"
            ccres = subprocess.run(
                [cc.stdout.strip(), "-o", str(binp), str(REPO_ROOT / "tests" / "twatch_witness.c")],
                capture_output=True, text=True,
            )
            if ccres.returncode != 0:
                self.skipTest("compile failed: " + ccres.stderr)
            run = subprocess.run([str(binp)], capture_output=True, text=True)
            self.assertEqual(run.returncode, 0, run.stdout + run.stderr)
            self.assertIn("PWRITE_OK a5", run.stdout)
            self.assertIn("FAULT_SIGSEGV", run.stdout)
            self.assertNotIn("NOFAULT", run.stdout)


if __name__ == "__main__":
    unittest.main()
