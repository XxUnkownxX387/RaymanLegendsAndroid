"""Contrôles statiques des patches de traduction Rayman (tools/patches.py)."""

from __future__ import annotations

import struct
import sys
import unittest
from pathlib import Path

REPO_ROOT = Path(__file__).resolve().parents[1]
sys.path.insert(0, str(REPO_ROOT / "tools"))

import patches  # noqa: E402


class FakeNso:
    def __init__(self, words: dict[int, int]) -> None:
        self.image = bytearray(0x1000000)
        for offset, word in words.items():
            struct.pack_into("<I", self.image, offset, word)


class FakeGen:
    def __init__(self, build_id: str, words: dict[int, int]) -> None:
        self.nso = type("Nso", (), {"image": FakeNso(words).image, "build_id": build_id})()
        self.base = 0x7000000000


class PatchTests(unittest.TestCase):
    BUILD = patches.BUILD_RAYMAN_MAIN

    def test_build_id_gate(self) -> None:
        self.assertEqual(set(patches.patches_for(self.BUILD)), {0x7000a0a150, 0x7000a0a158})
        self.assertEqual(patches.patches_for("00000000000000000000000000000000"), {})
        self.assertEqual(patches.patches_for(""), {})

    def test_tls_patches_call_runtime_then_keep_original_loads(self) -> None:
        gen = FakeGen(self.BUILD, {0xa0a150: 0xf9400268, 0xa0a158: 0xf9400109})
        table = patches.patches_for(self.BUILD)
        slot = table[0x7000a0a150](gen, 0x7000a0a150)
        head = table[0x7000a0a158](gen, 0x7000a0a158)
        self.assertIn("kernel_tls_check_slot(c, \"0xa0a150\")", slot)
        self.assertIn("LD64(ea)", slot)
        self.assertIn("c->x[8]", slot)
        self.assertIn("kernel_tls_check_head(c, \"0xa0a158\")", head)
        self.assertIn("LD64(ea)", head)
        self.assertIn("c->x[9]", head)
        self.assertLess(slot.index("kernel_tls_check_slot"), slot.index("LD64"))
        self.assertLess(head.index("kernel_tls_check_head"), head.index("LD64"))

    def test_tls_patch_rejects_wrong_instruction(self) -> None:
        gen = FakeGen(self.BUILD, {0xa0a150: 0x00000000, 0xa0a158: 0x00000000})
        table = patches.patches_for(self.BUILD)
        with self.assertRaises(AssertionError):
            table[0x7000a0a150](gen, 0x7000a0a150)
        with self.assertRaises(AssertionError):
            table[0x7000a0a158](gen, 0x7000a0a158)


if __name__ == "__main__":
    unittest.main()
