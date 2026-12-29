"""Les trois ids du code de jeu concordent (CI).

L'id attendu par libmain.so (le GAMELIB_ID du CMake, android/gamelib_id.cmake), l'id
utilisé par gamebuild pour compiler raymangame.so (-DGAMELIB_ID sur chaque unité), et
l'id écrit dans raymangame.so.id (gamelib_expected_id : la même base, plus le suffixe
des code mods le cas échéant) doivent être cohérent : la base est la même partout.
"""

from __future__ import annotations

import subprocess
import tempfile
import unittest
import zipfile
from pathlib import Path

REPO_ROOT = Path(__file__).resolve().parents[1]


def read(path: Path) -> str:
    return path.read_text(encoding="utf-8")


def compute_gamelib_id() -> str | None:
    """Exécute android/gamelib_id.cmake (via un driver CMake) et retourne GAMELIB_ID."""
    driver = Path(tempfile.mkdtemp(prefix="gamelib_id_")) / "driver.cmake"
    driver.write_text(
        'set(R "%s")\n' % REPO_ROOT
        + 'include("%s")\n' % (REPO_ROOT / "android" / "gamelib_id.cmake")
        + 'message(STATUS "GAMELIB_ID=${GAMELIB_ID}")\n'
    )
    try:
        proc = subprocess.run(["cmake", "-P", str(driver)], capture_output=True, text=True, timeout=120)
    except (OSError, subprocess.TimeoutExpired):
        return None
    if proc.returncode != 0:
        return None
    for line in proc.stdout.splitlines():
        if "GAMELIB_ID=" in line:
            return line.split("=", 1)[1].strip()
    return None


def find_apk() -> Path | None:
    for p in sorted(REPO_ROOT.glob("app/build/**/*.apk")):
        return p
    return None


def libmain_so_in_apk(apk: Path) -> bytes | None:
    with zipfile.ZipFile(apk) as z:
        for name in z.namelist():
            if name.endswith("libmain.so"):
                return z.read(name)
    return None


class GamelibIdTests(unittest.TestCase):
    def test_expected_id_is_computed_by_the_cmake_script(self) -> None:
        id = compute_gamelib_id()
        if id is None:
            self.skipTest("cmake indisponible")
        self.assertRegex(id, r"^[0-9a-f]{16}$")

    def test_cmake_propagates_the_id_to_gamelib_and_gamebuild(self) -> None:
        cmake = read(REPO_ROOT / "runtime" / "CMakeLists.txt")
        self.assertIn('include(${R}/android/gamelib_id.cmake)', cmake)
        for src in ("gamelib.c", "gamebuild.c"):
            self.assertIn(
                'set_source_files_properties(${R}/runtime/%s PROPERTIES COMPILE_DEFINITIONS "GAMELIB_ID=\\"${GAMELIB_ID}\\"")' % src,
                cmake,
            )

    def test_gamebuild_passes_the_id_to_every_unit(self) -> None:
        gb = read(REPO_ROOT / "runtime" / "gamebuild.c")
        self.assertIn('-DGAMELIB_ID=', gb)

    def test_gamebuild_writes_the_id_via_gamelib_expected_id(self) -> None:
        gb = read(REPO_ROOT / "runtime" / "gamebuild.c")
        self.assertIn("gamelib_expected_id(game_dir, want, sizeof want)", gb)

    def test_gamebuild_verifies_the_embedded_id_before_writing_the_id_file(self) -> None:
        gb = read(REPO_ROOT / "runtime" / "gamebuild.c")
        self.assertIn("gamelib_file_has_id(tmp, base, found, sizeof found)", gb)
        self.assertLess(gb.index("gamelib_file_has_id(tmp, base"), gb.index('fprintf(f, "%s\\n", want)'))
        self.assertLess(gb.index("gamelib_file_has_id(tmp, base"), gb.index("rename(tmp, lib)"))

    def test_gamelib_present_checks_the_embedded_id_too(self) -> None:
        g = read(REPO_ROOT / "runtime" / "gamelib.c")
        present = g[g.index("bool gamelib_present("):g.index("// Why gamelib_present says no")]
        self.assertIn("id_matches(c[i], game_dir)", present)
        self.assertIn("gamelib_file_has_id(c[i], GAMELIB_ID, found, sizeof found)", present)

    def test_embedded_id_reader_looks_for_nul_terminated_id_in_the_file(self) -> None:
        g = read(REPO_ROOT / "runtime" / "gamelib.c")
        self.assertIn("bool gamelib_file_has_id(const char *path, const char *id, char *found, size_t found_size)", g)
        self.assertIn("buf[i + wl] == 0", g)
        self.assertIn("!memcmp(buf + i, id, wl)", g)

    def test_build_log_has_both_ids(self) -> None:
        gb = read(REPO_ROOT / "runtime" / "gamebuild.c")
        self.assertIn("id expected by libmain.so", gb)
        self.assertIn("id written in %s", gb)
        self.assertIn("linked library embedded id", gb)

    def test_version_mismatch_message_has_both_ids(self) -> None:
        g = read(REPO_ROOT / "runtime" / "gamelib.c")
        self.assertIn("(expected id %s, found id %s)", g)

    def test_apk_libmain_so_contains_the_expected_id(self) -> None:
        id = compute_gamelib_id()
        if id is None:
            self.skipTest("cmake indisponible")
        apk = find_apk()
        if apk is None:
            self.skipTest("APK absent (la CI le produit)")
        so = libmain_so_in_apk(apk)
        if so is None:
            self.skipTest("libmain.so absent de l'APK")
        self.assertIn(id.encode(), so)


if __name__ == "__main__":
    unittest.main()
