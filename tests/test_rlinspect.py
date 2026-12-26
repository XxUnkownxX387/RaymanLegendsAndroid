"""Tests de rlinspect sur des fixtures synthétiques (aucune donnée de jeu)."""

from __future__ import annotations

import json
import struct
import sys
import tempfile
import unittest
from pathlib import Path

REPO_ROOT = Path(__file__).resolve().parents[1]
sys.path.insert(0, str(REPO_ROOT / "tools"))
sys.path.insert(0, str(REPO_ROOT / "scripts"))

from rlinspect import cli  # noqa: E402
from rlinspect.npdm import NpdmError, parse_npdm  # noqa: E402
from rlinspect.nso import (  # noqa: E402
    NsoError,
    parse_nso_file,
    parse_nso_header,
    scan_nvn_symbols,
)
from rlinspect.romfs import inventory_romfs  # noqa: E402

MODULE_ID = bytes(range(0x20))


def build_nso_header(flags: int = 0, text_size: int = 0x1000) -> bytes:
    header = bytearray(0x100)
    header[0:4] = b"NSO0"
    struct.pack_into("<I", header, 0x04, 0)          # version
    struct.pack_into("<I", header, 0x08, 0)          # reserved
    struct.pack_into("<I", header, 0x0C, flags)
    struct.pack_into("<III", header, 0x10, 0x100, 0, text_size)
    struct.pack_into("<I", header, 0x1C, 0x100)      # module name offset
    struct.pack_into("<III", header, 0x20, 0x100 + text_size, 0x1000, 0x200)
    struct.pack_into("<I", header, 0x2C, 0x10)       # module name size
    struct.pack_into("<III", header, 0x30, 0x100 + text_size + 0x200, 0x2000, 0x300)
    struct.pack_into("<I", header, 0x3C, 0x400)      # bss
    header[0x40:0x60] = MODULE_ID
    struct.pack_into("<III", header, 0x60, text_size, 0x200, 0x300)
    struct.pack_into("<II", header, 0x88, 0x10, 0x20)
    struct.pack_into("<II", header, 0x90, 0x30, 0x40)
    struct.pack_into("<II", header, 0x98, 0x50, 0x60)
    return bytes(header)


def sac_entry(name: str, server: bool = False) -> bytes:
    if not 1 <= len(name) <= 7:
        raise ValueError("les fixtures utilisent des noms de 7 caractères maximum")
    entry = bytearray(8)
    entry[0] = (len(name) - 1) | (0x80 if server else 0)
    entry[1:1 + len(name)] = name.encode("ascii")
    return bytes(entry)


def build_npdm(services: list[tuple[str, bool]]) -> bytes:
    aci_offset = 0x80
    aci = bytearray(0x100)
    aci[0:4] = b"ACI0"
    struct.pack_into("<Q", aci, 0x10, 0x0100000000010000)

    sac_offset = 0x40
    payload = b"".join(sac_entry(name, server) for name, server in services)
    aci[sac_offset:sac_offset + len(payload)] = payload
    struct.pack_into("<II", aci, 0x28, sac_offset, len(payload))
    struct.pack_into("<II", aci, 0x30, 0, 0)

    meta = bytearray(0x80)
    meta[0:4] = b"META"
    meta[0x0C] = 0x07  # is64 + address space 3
    meta[0x0E] = 0x2C
    struct.pack_into("<I", meta, 0x18, 1)
    struct.pack_into("<I", meta, 0x1C, 0x100000)
    meta[0x20:0x2B] = b"Application"
    struct.pack_into("<II", meta, 0x70, aci_offset, len(aci))
    struct.pack_into("<II", meta, 0x78, 0, 0)

    return bytes(meta + aci)


class NsoTests(unittest.TestCase):
    def test_parses_header(self) -> None:
        info = parse_nso_header(build_nso_header(), size=0x800, display_name="main")
        self.assertEqual(info["container"], "NSO0")
        self.assertEqual(info["module_id"], MODULE_ID.hex())
        self.assertEqual(info["segments"]["text"]["size"], 0x1000)
        self.assertEqual(info["segments"]["bss_size"], 0x400)
        self.assertFalse(info["compressed"]["text"])

    def test_reports_compression(self) -> None:
        info = parse_nso_header(build_nso_header(flags=0b101), size=0x800)
        self.assertTrue(info["compressed"]["text"])
        self.assertTrue(info["compressed"]["data"])
        self.assertTrue(info["notes"])

    def test_rejects_bad_magic(self) -> None:
        with self.assertRaises(NsoError):
            parse_nso_header(b"NOPE" + bytes(0x100), size=0x200)

    def test_rejects_truncated_header(self) -> None:
        with self.assertRaises(NsoError):
            parse_nso_header(b"NSO0" + bytes(0x20), size=0x24)

    def test_scan_nvn_symbols_uncompressed(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            path = Path(tmp) / "main"
            text = bytearray(0x1000)
            token = b"nvnBootstrapLoader\x00"
            text[0x40:0x40 + len(token)] = token
            noise = b"not-a-symbol\x00"
            text[0x80:0x80 + len(noise)] = noise
            sentence = b"nvn is a graphics api\x00"
            text[0xC0:0xC0 + len(sentence)] = sentence
            path.write_bytes(
                build_nso_header() + bytes(text) + bytes(0x200) + bytes(0x300)
            )

            info = parse_nso_file(path)
            scan = scan_nvn_symbols(path, info)
            self.assertIsNone(scan["skipped_reason"])
            self.assertIn("nvnBootstrapLoader", scan["candidates"])
            self.assertNotIn("not-a-symbol", scan["candidates"])
            self.assertNotIn("nvn is a graphics api", scan["candidates"])
            self.assertGreater(scan["scanned_bytes"], 0)

    def test_scan_nvn_symbols_skips_compressed(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            path = Path(tmp) / "main"
            path.write_bytes(build_nso_header(flags=0b001) + bytes(0x800))
            info = parse_nso_file(path)
            scan = scan_nvn_symbols(path, info)
            self.assertEqual(scan["candidates"], [])
            self.assertIn("compress", scan["skipped_reason"])


class NpdmTests(unittest.TestCase):
    def test_parses_services(self) -> None:
        data = build_npdm([("fsp-srv", False), ("hid", True), ("audout", False)])
        info = parse_npdm(data, size=len(data))
        self.assertEqual(info["name"], "Application")
        self.assertEqual(info["program_id"], "0100000000010000")
        self.assertTrue(info["is_64_bit"])
        self.assertEqual(
            [(item["name"], item["server"]) for item in info["services"]],
            [("fsp-srv", False), ("hid", True), ("audout", False)],
        )

    def test_rejects_bad_magic(self) -> None:
        with self.assertRaises(NpdmError):
            parse_npdm(b"NOPE" + bytes(0x7C), size=0x80)


class RomfsTests(unittest.TestCase):
    def test_inventory(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            (root / "data").mkdir()
            (root / "data" / "bundle.ipk").write_bytes(b"x" * 10)
            (root / "intro.bik").write_bytes(b"y" * 5)
            (root / "localisation.loc8").write_bytes(b"z" * 3)
            (root / "data" / "scene.ckd").write_bytes(b"w" * 2)

            info = inventory_romfs(root)
            self.assertEqual(info["file_count"], 4)
            self.assertEqual(info["total_bytes"], 20)
            self.assertEqual(len(info["bundles_ipk"]), 1)
            self.assertEqual(len(info["movies_bik"]), 1)
            self.assertEqual(len(info["localisation"]), 1)
            self.assertEqual(info["known_extensions"]["ckd"], 1)


class CliTests(unittest.TestCase):
    def test_end_to_end_json(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            exefs = root / "exefs"
            romfs = root / "romfs"
            exefs.mkdir()
            romfs.mkdir()

            (exefs / "main").write_bytes(build_nso_header() + bytes(0x700))
            (exefs / "main.npdm").write_bytes(build_npdm([("fsp-srv", False), ("hid", True)]))
            (romfs / "bundle.ipk").write_bytes(b"a" * 42)

            out = root / "report.json"
            code = cli.main(
                ["--exefs", str(exefs), "--romfs", str(romfs), "--out", str(out)]
            )
            self.assertEqual(code, 0)

            report = json.loads(out.read_text(encoding="utf-8"))
            self.assertEqual(report["schema"], "rlinspect/1")
            self.assertEqual(len(report["exefs"]["nso"]), 1)
            self.assertIn("nvn_scan", report["exefs"]["nso"][0])
            self.assertEqual(report["exefs"]["npdm"][0]["services"][0]["name"], "fsp-srv")
            self.assertEqual(report["romfs"]["bundles_ipk"][0]["size"], 42)
            self.assertTrue(report["limitations"])

            # Aucun contenu brut ne doit apparaître dans le rapport.
            serialized = json.dumps(report)
            self.assertNotIn("aaaa", serialized)

    def test_missing_source_is_reported(self) -> None:
        report = cli.build_report(None, None)
        self.assertTrue(any("Aucune source" in item for item in report["warnings"]))


class AntiGameControlTests(unittest.TestCase):
    """Le contrôle anti-jeu (`scripts/rlcheck.py`) doit être vert sans APK
    (la vérification se limite à la config Gradle)."""

    def test_rlcheck_repo_is_clean(self) -> None:
        import rlcheck

        self.assertEqual(rlcheck.check_repo(), [])

    def test_rlcheck_config_without_apk(self) -> None:
        import rlcheck
        from unittest.mock import patch

        # Isole le test du dossier de build (un APK peut exister après assembleDebug).
        with patch.object(rlcheck, "find_apks", return_value=[]):
            self.assertEqual(rlcheck.check_gradle_config(), [])
            self.assertEqual(rlcheck.find_apks(), [])

    def test_rlcheck_apk_accepts_libs_under_arm64_dir(self) -> None:
        import rlcheck
        import zipfile
        from unittest.mock import patch

        with tempfile.TemporaryDirectory() as td:
            apk = Path(td) / "fake.apk"
            with zipfile.ZipFile(apk, "w") as z:
                for lib in sorted(rlcheck.EXPECTED_APK_LIBS):
                    z.writestr(f"lib/arm64-v8a/{lib}", b"")
            with patch.object(rlcheck, "apk_manifest_package", return_value="com.raylegends.beta"):
                violations = rlcheck.check_apk(apk)
            self.assertEqual(violations, [])

    def test_rlcheck_apk_flags_missing_lib(self) -> None:
        import rlcheck
        import zipfile
        from unittest.mock import patch

        with tempfile.TemporaryDirectory() as td:
            apk = Path(td) / "fake.apk"
            with zipfile.ZipFile(apk, "w") as z:
                for lib in sorted(rlcheck.EXPECTED_APK_LIBS)[:-1]:
                    z.writestr(f"lib/arm64-v8a/{lib}", b"")
            with patch.object(rlcheck, "apk_manifest_package", return_value="com.raylegends.beta"):
                violations = rlcheck.check_apk(apk)
            self.assertTrue(any("libshaderc_shared.so" in v for v in violations), violations)


if __name__ == "__main__":
    unittest.main()
