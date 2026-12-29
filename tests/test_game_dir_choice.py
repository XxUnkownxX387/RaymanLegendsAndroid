"""Contrats du choix libre du dossier du jeu.

Le chemin codé en dur (l'ancien dossier EXTRACTED) est remplacé par un choix
libre : bouton « Choisir le dossier du jeu » (réglages et écran d'échec de
construction), validation du dossier (exefs/main + romfs/), persistance et
utilisation partout (construction, lancement).
"""

from __future__ import annotations

import unittest
from pathlib import Path

REPO_ROOT = Path(__file__).resolve().parents[1]
APP = REPO_ROOT / "app" / "src" / "main" / "java" / "com" / "raylegends" / "beta"
UI = APP / "ui"
MAIN = APP / "MainActivity.kt"
SCREENS = UI / "Screens.kt"
GAME_DIR = APP / "GameDir.java"
GAME_ACTIVITY = APP / "GameActivity.java"
BUILD_SERVICE = APP / "BuildService.java"


def read(path: Path) -> str:
    return path.read_text(encoding="utf-8")


class GameDirChoiceTests(unittest.TestCase):
    def test_game_dir_class_exists(self) -> None:
        self.assertTrue(GAME_DIR.is_file(), "GameDir.java absent")

    def test_game_dir_resolves_and_persists(self) -> None:
        text = read(GAME_DIR)
        for literal in (
            "public static final String DEFAULT",
            "public static String get(Context context)",
            "public static void set(Context context, String path)",
            'private static final String KEY_GAME_DIR = "game_dir"',
        ):
            self.assertIn(literal, text, f"absent de GameDir.java : {literal}")
        # Le dossier choisi est mémorisé dans les SharedPreferences (rl_ui_settings).
        self.assertIn('context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)', text)

    def test_game_dir_problems_check_exefs_main_and_romfs(self) -> None:
        text = read(GAME_DIR)
        self.assertIn('"exefs/main"', text)
        self.assertIn('"romfs"', text)
        # Le main choisi est vérifié compatible (signature NSO0).
        self.assertIn("NSO0", text)
        self.assertIn("public static List<String> problems(String path)", text)
        # Le chemin est utilisé tel quel (File), jamais découpé : espaces et crochets OK.
        self.assertIn("new File(dirPath)", text)
        self.assertNotIn("split(", text)

    def test_game_dir_does_not_delete_anything(self) -> None:
        text = read(GAME_DIR)
        self.assertNotIn("delete", text)

    def test_hardcoded_game_dir_path_is_gone(self) -> None:
        text = read(GAME_ACTIVITY)
        self.assertNotIn("/storage/emulated/0/MASU/EXTRACTED/01005FF002E2A000", text)
        self.assertNotIn("public static final String GAME_DIR", text)
        self.assertIn("GameDir.get(this)", text)

    def test_build_service_uses_the_chosen_game_dir(self) -> None:
        text = read(BUILD_SERVICE)
        self.assertIn("new File(GameDir.get(ctx))", text)

    def test_copy_declares_the_choose_button_label(self) -> None:
        text = read(SCREENS)
        self.assertIn('const val GameDirChoose = "Choisir le dossier du jeu"', text)
        self.assertIn('const val GameDirCurrent = "Dossier du jeu :"', text)

    def test_settings_has_the_choose_button(self) -> None:
        text = read(SCREENS)
        self.assertIn("onChooseGameDir: () -> Unit", text)
        self.assertIn(
            "GlowButton(activity, Copy.GameDirChoose, Glyph.NEXT, ButtonStyle.SECONDARY, onChooseGameDir)",
            text,
        )
        # L'écran affiche le dossier courant.
        self.assertIn("GameDir.get(activity)", text)

    def test_build_view_has_the_choose_button_shown_on_error(self) -> None:
        text = read(SCREENS)
        self.assertIn("onChooseGameDir: () -> Unit", text)
        self.assertIn("val chooseGameDirButton: GlowButton", text)
        self.assertIn(
            "chooseGameDirButton = GlowButton(activity, Copy.GameDirChoose, Glyph.NEXT, ButtonStyle.SECONDARY, onChooseGameDir)",
            text,
        )
        # Visible uniquement sur l'écran d'échec de construction.
        self.assertIn("chooseGameDirButton.visibility = View.VISIBLE", text)
        self.assertIn("chooseGameDirButton.visibility = View.GONE", text)

    def test_main_activity_has_the_choose_game_dir_dialog(self) -> None:
        text = read(MAIN)
        self.assertIn("private fun chooseGameDir()", text)
        self.assertIn("EditText(this)", text)
        self.assertIn("GameDir.get(this)", text)
        self.assertIn("GameDir.problems(path)", text)
        self.assertIn("GameDir.set(this, path)", text)
        # Le dialogue signale clairement ce qui manque.
        self.assertIn("setTitle(\"Dossier incomplet\")", text)
        # Le choix est transmis aux écrans Paramètres et Construction.
        self.assertIn("::chooseGameDir,", text)

    def test_main_activity_passes_the_chooser_to_settings_and_build(self) -> None:
        text = read(MAIN)
        self.assertIn("Screens.settings(", text)
        self.assertIn("::chooseGameDir", text)
        self.assertIn("Screens.buildView(", text)
        self.assertIn("::chooseGameDir", text)


if __name__ == "__main__":
    unittest.main()
