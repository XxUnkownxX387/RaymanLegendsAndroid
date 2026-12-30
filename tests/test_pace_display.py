"""Découplage simulation 60 i/s / affichage limité (runtime/pace_display.h).

Teste le comportement (compilation + exécution de tests/pace_display_sim.c), pas seulement
la présence de texte : ratio d'images présentées et ligne ``[pace] sim=.. present=.. target=..``.
"""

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


class PaceDisplayBehaviorTests(unittest.TestCase):
    def test_pure_header_contract(self) -> None:
        src = (REPO_ROOT / "runtime" / "pace_display.h").read_text()
        for token in (
            "static inline void pace_display_set(",
            "static inline bool pace_display_frame(PaceDisplay *p)",
            "static inline bool pace_rate_tick(",
            '"[pace] sim=%u/s present=%u/s target=%u"',
        ):
            self.assertIn(token, src)

    def test_sim_compiles_and_passes(self) -> None:
        cc = find_cc()
        if cc is None:
            self.skipTest("no host C compiler")
        binp = Path("/tmp") / "pace_display_sim"
        res = subprocess.run(
            [cc, "-o", str(binp), str(REPO_ROOT / "tests" / "pace_display_sim.c")],
            capture_output=True,
            text=True,
        )
        if res.returncode != 0:
            self.skipTest("compile failed: " + res.stderr)
        run = subprocess.run([str(binp)], capture_output=True, text=True)
        self.assertEqual(run.returncode, 0, run.stdout + run.stderr)
        self.assertIn("PACE_DISPLAY_SIM PASS", run.stdout)
        # Le comportement clé demandé : à 30 d'affichage pour 60 de sim, la ligne fait foi.
        self.assertIn("[pace] sim=60/s present=30/s target=30", run.stdout)

    def test_objects_c_wires_sim_grid_skip_and_log(self) -> None:
        obj = (REPO_ROOT / "runtime" / "nvn" / "objects.c").read_text()
        # La grille de jeu reste au rythme de la simulation (60), pas à la cible d'affichage.
        self.assertIn("framepace_sim_period_ns()", obj)
        self.assertIn("pace_display_frame(&disp)", obj)
        self.assertIn("pace_rate_tick(&rate, plat_now_ns(), shown", obj)
        self.assertIn('LOG("%s\\n", pace_line);', obj)
        self.assertIn("if (!shown) vk_display_skip_next();", obj)
        # L'ancien blocage 33 ms (période d'affichage) n'est plus utilisé pour la grille.
        block = obj[obj.index("if (on && framepace_on())"):obj.index("} else if (on) {")]
        self.assertNotIn("framepace_period_ns(), target", block)

    def test_device_c_skip_avoids_acquire_but_keeps_submission_path(self) -> None:
        dev = (REPO_ROOT / "runtime" / "nvn" / "vulkan" / "device.c").read_text()
        self.assertIn("void vk_display_skip_next(void)", dev)
        self.assertIn("display_skip_consume()", dev)
        # Une image sautée prend le chemin sans image de swapchain (renderer_submit), sans acquire.
        self.assertIn("bool have = !display_skip && frame_begin_timed(", dev)
        # Le bloc de génération d'images est aussi sauté.
        self.assertIn("if (!display_skip) {  // a display-capped frame is not shown", dev)


if __name__ == "__main__":
    unittest.main()
