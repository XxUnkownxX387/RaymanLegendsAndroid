"""Garde-fou : aucun fichier de jeu ni secret ne doit être suivi par Git,
et le contrôle anti-jeu (`scripts/rlcheck.py`) doit être vert."""

from __future__ import annotations

import subprocess
import sys
import unittest
from pathlib import Path

REPO_ROOT = Path(__file__).resolve().parents[1]
sys.path.insert(0, str(REPO_ROOT / "scripts"))

import rlcheck  # noqa: E402

FORBIDDEN_SUFFIXES = {
    ".nso", ".nro", ".nca", ".nsp", ".xci", ".xcz", ".kip",
    ".ipk", ".bik", ".binka", ".pck", ".bnk", ".wem",
}

FORBIDDEN_NAMES = {"prod.keys", "title.keys", "console.dat"}

# Keystores et leur encodage Base64 : jamais versionnés, même en fixture.
FORBIDDEN_SECRET_SUFFIXES = (
    ".jks", ".keystore", ".p12",
    ".jks.b64", ".keystore.b64", ".p12.b64",
)

# Chemins relatifs autorisés malgré certains critères (polices d'exemple de imgui).
ALLOWED_REPO_FILES = {
    "third_party/imgui/misc/fonts/Karla-Regular.ttf",
}


class RepoHygieneTests(unittest.TestCase):
    def test_no_game_files_tracked(self) -> None:
        result = subprocess.run(
            ["git", "ls-files"],
            cwd=REPO_ROOT,
            check=True,
            capture_output=True,
            text=True,
        )
        offenders: list[str] = []
        for line in result.stdout.splitlines():
            path = Path(line)
            if (
                path.suffix.lower() in FORBIDDEN_SUFFIXES
                or path.name in FORBIDDEN_NAMES
                or path.name.endswith(FORBIDDEN_SECRET_SUFFIXES)
            ):
                offenders.append(line)
        self.assertEqual(offenders, [], f"fichiers interdits suivis par Git : {offenders}")


class AntiGameControlTests(unittest.TestCase):
    """Le script de contrôle anti-jeu doit être vert sur le dépôt."""

    def test_rlcheck_script_exists(self) -> None:
        self.assertTrue((REPO_ROOT / "scripts" / "rlcheck.py").is_file())

    def test_repo_has_no_violation(self) -> None:
        self.assertEqual(rlcheck.check_repo(), [])

    def test_gradle_config_is_declared(self) -> None:
        self.assertEqual(rlcheck.check_gradle_config(), [])

    def test_forbidden_patterns_are_detected(self) -> None:
        cases = {
            "dump.nso": True,
            "x.nca": True,
            "y.xci": True,
            "z.nsp": True,
            "w.ipk": True,
            "romfs/main": True,
            "exefs/main": True,
            "hot_functions_a.txt": True,
            "gen_a.c": True,
            "build/gen_a.c": True,
            "botwgame.so": True,
            "storage/emulated/0/dump": True,
            "res/Karla-Regular.ttf": True,
            "res/Baloo.ttf": True,
            "artwork_botw.png": True,
        }
        for rel, expected in cases.items():
            self.assertEqual(
                bool(rlcheck.check_repo_file(rel)),
                expected,
                f"cas inattendu pour {rel}",
            )

    def test_allowed_paths_have_no_violation(self) -> None:
        for rel in sorted(ALLOWED_REPO_FILES):
            self.assertEqual(rlcheck.check_repo_file(rel), [], f"cas inattendu pour {rel}")

    def test_rlcheck_passes_end_to_end(self) -> None:
        result = subprocess.run(
            [sys.executable, str(REPO_ROOT / "scripts" / "rlcheck.py")],
            capture_output=True,
            text=True,
        )
        self.assertEqual(
            result.returncode,
            0,
            f"rlcheck a échoué : {result.stdout}{result.stderr}",
        )


if __name__ == "__main__":
    unittest.main()
