"""Garde-fou : aucun fichier de jeu ni secret ne doit être suivi par Git."""

from __future__ import annotations

import subprocess
import unittest
from pathlib import Path

REPO_ROOT = Path(__file__).resolve().parents[1]

FORBIDDEN_SUFFIXES = {
    ".nso", ".nro", ".nca", ".nsp", ".xci", ".xcz", ".ncz", ".kip",
    ".ipk", ".bik", ".binka", ".pck", ".bnk", ".wem",
    ".keys", ".xbe", ".xex", ".nand",
}

FORBIDDEN_NAMES = {"prod.keys", "title.keys", "console.dat"}

# Keystores et leur encodage Base64 : jamais versionnés, même en fixture.
FORBIDDEN_SECRET_SUFFIXES = (
    ".jks", ".keystore", ".p12",
    ".jks.b64", ".keystore.b64", ".p12.b64",
)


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


if __name__ == "__main__":
    unittest.main()
