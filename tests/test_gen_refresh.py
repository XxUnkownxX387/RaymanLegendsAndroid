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

    def test_old_cache_then_new_id(self) -> None:
        """Ancien cache (objets + .ok de l'ancien id) puis nouvel id du builder.

        Le stamp contient GAMELIB_ID, le nettoyage est forcé quand il change, et chaque
        marqueur .ok porte désormais le stamp complet : même si un ancien .o/.ok survit
        au nettoyage, unit_done le rejette et gamelib_entry est recompilé puis relié.
        Après la liaison, l'id embarqué dans la .so est vérifié avant d'écrire le .id.
        """
        gb = read(REPO_ROOT / "runtime" / "gamebuild.c")
        # Le stamp distingue l'ancien et le nouvel id (GAMELIB_ID + flags + ids du jeu + mods).
        self.assertIn('int k = snprintf(out, n, "%s %08x", GAMELIB_ID, h);', gb)
        self.assertIn('-DGAMELIB_ID=\\"" GAMELIB_ID "\\"', gb)
        # Le .ok n'est plus un simple témoin vide : il contient le stamp et unit_done le compare.
        self.assertIn("static bool unit_done(const Unit *u, const char *stamp)", gb)
        self.assertIn("same_text(ok, stamp)", gb)
        self.assertIn("static void mark_done(const Unit *u, const char *stamp)", gb)
        self.assertIn("fputs(stamp, f);", gb)
        self.assertIn("if (resume && unit_done(&units.u[next], stamp))", gb)
        self.assertIn("mark_done(u, stamp);", gb)
        # L'entrée est toujours dans les unités et un id changé (resume faux) purge le cache.
        self.assertIn('add_unit(&units, t.entry, work, "gamelib_entry");', gb)
        self.assertIn("if (!resume) plat_remove_tree(work);", gb)
        # Après édition de liens, l'id est lu dans la .so produite AVANT d'écrire le .id.
        self.assertLess(gb.index("gamelib_file_has_id(tmp, base"), gb.index('fprintf(f, "%s\\n", want)'))
        self.assertIn("the game code built has the wrong id", gb)
        self.assertIn("remove(tmp);", gb)

    def test_game_code_present_checks_the_library_not_only_its_id_file(self) -> None:
        bs = read(REPO_ROOT / "app" / "src" / "main" / "java" / "com" / "raylegends" / "beta" / "BuildService.java")
        self.assertIn("libraryHasEmbeddedId(lib, expected)", bs)
        self.assertIn("buf[i + needle.length] == 0", bs)
        self.assertIn("The .id file is only a claim", bs)


if __name__ == "__main__":
    unittest.main()
