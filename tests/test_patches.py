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
        self.assertEqual(
            set(patches.patches_for(self.BUILD)),
            {0x7000a0a150, 0x7000a0a158, 0x7000a0adf4, 0x7000a0b018, 0x7000a0b0a8,
             0x7000a0b1a0, 0x7000823f88},
        )
        self.assertEqual(patches.patches_for("00000000000000000000000000000000"), {})
        self.assertEqual(patches.patches_for(""), {})
        # Main 1.2 du dump (build id NSO f466da1d...) : aucun des 7 patchs n'est appliqué.
        self.assertEqual(len(patches.PATCHES_RAYMAN_1_0_0), 7)
        self.assertEqual(patches.patches_for("f466da1d713533c2e75f8d19d31909b6"), {})
        self.assertEqual(patches.patches_for("f466da1d713533c2"), {})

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

    def test_free_insertion_patches_trace_before_original_load(self) -> None:
        sites = {
            0x7000a0adf4: ("0xa0adf4", 0xf94002a8, 21),
            0x7000a0b018: ("0xa0b018", 0xf9400288, 20),
            0x7000a0b0a8: ("0xa0b0a8", 0xf9400288, 20),
            0x7000a0b1a0: ("0xa0b1a0", 0xf94002a8, 21),
        }
        gen = FakeGen(self.BUILD, {a - 0x7000000000: word for a, (_, word, _) in sites.items()})
        table = patches.patches_for(self.BUILD)
        for addr, (where, word, slot) in sites.items():
            src = table[addr](gen, addr)
            call = f'rt_tls_free_pre(c, "{where}", c->x[19], c->x[{slot}], (uint32_t)c->x[8])'
            self.assertIn(call, src)
            self.assertIn(f"uint64_t ea = c->x[{slot}]; uint64_t v = LD64(ea); c->x[8] = (uint64_t)(v);", src)
            self.assertLess(src.index("rt_tls_free_pre"), src.index("LD64(ea)"))

    def test_post_9f1c24_patch_logs_then_keeps_original_load(self) -> None:
        gen = FakeGen(self.BUILD, {0x823f88: 0xf9404674})
        src = patches.patches_for(self.BUILD)[0x7000823f88](gen, 0x7000823f88)
        self.assertIn("rt_tls_9f1c24_post(c);", src)
        self.assertIn("uint64_t ea = c->x[19] + 0x88ull;", src)
        self.assertIn("uint64_t v = LD64(ea); c->x[20] = (uint64_t)(v);", src)
        self.assertLess(src.index("rt_tls_9f1c24_post"), src.index("LD64(ea)"))

    def test_tls_patch_rejects_wrong_instruction(self) -> None:
        addresses = (0x7000a0a150, 0x7000a0a158, 0x7000a0adf4, 0x7000a0b018,
                     0x7000a0b0a8, 0x7000a0b1a0, 0x7000823f88)
        gen = FakeGen(self.BUILD, {a - 0x7000000000: 0 for a in addresses})
        table = patches.patches_for(self.BUILD)
        for addr in addresses:
            with self.assertRaises(AssertionError):
                table[addr](gen, addr)


if __name__ == "__main__":
    unittest.main()
