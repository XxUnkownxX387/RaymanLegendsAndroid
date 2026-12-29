"""Rafraîchissement des assets gen (gen.id) et des caches d'objets du code de jeu.

Après une mise à jour de l'APK : les assets gen (outils de génération) sont re-extraits
quand le gen.id de l'APK change (stamp .stamp), et les objets du build du code de jeu
(carnet de travail .gamebuild / work) sont invalidés quand l'id du builder (GAMELIB_ID)
change.
"""

from __future__ import annotations

import unittest
from pathlib import Path

REPO_ROOT = Path(__file__).resolve().parents[1]


def read(path: Path) -> str:
    return path.read_text(encoding="utf-8")


class GenRefreshTests(unittest.TestCase):
    def test_unpack_gen_reextracts_when_the_stamp_changes(self) -> None:
        s = read(REPO_ROOT / "app" / "src" / "main" / "java" / "com" / "raylegends" / "beta" / "BuildService.java")
        self.assertIn("if (st.isFile() && stamp.equals(readSmall(st))) return;", s)
        self.assertIn("deleteTree(dir);", s)
        self.assertIn('copyAssetTree(am, "gen", dir);', s)

    def test_gamebuild_object_cache_is_invalidated_by_the_builder_id(self) -> None:
        gb = read(REPO_ROOT / "runtime" / "gamebuild.c")
        # le stamp du build porte l'id du builder (GAMELIB_ID) et ses flags
        self.assertIn('int k = snprintf(out, n, "%s %08x", GAMELIB_ID, h);', gb)
        # quand le stamp change, le travail (objets, caches zig) est retiré sur Android
        self.assertIn("if (!resume) plat_remove_tree(work);", gb)


if __name__ == "__main__":
    unittest.main()
