"""Contrats du lanceur WebView embarqué (`assets/launcher/index.html`).

La maquette est affichée hors ligne dans une WebView et branchée sur le réel par le pont
JavaScript `window.RayLegends` : jeu/construction, version, dossier, journal, plein écran,
réglages complets avec recherche et écran de construction.
"""

from __future__ import annotations

import unittest
from pathlib import Path

REPO_ROOT = Path(__file__).resolve().parents[1]
MAIN = REPO_ROOT / "app" / "src" / "main"
ASSETS = MAIN / "assets"
LAUNCHER_DIR = ASSETS / "launcher"
INDEX = LAUNCHER_DIR / "index.html"
KOTLIN = MAIN / "java" / "com" / "raylegends" / "beta"
MAIN_ACTIVITY = KOTLIN / "MainActivity.kt"
LAUNCHER_WEBVIEW = KOTLIN / "ui" / "LauncherWebView.kt"
SETTINGS_SECTION = KOTLIN / "ui" / "GameSettingsSection.kt"
SCREENS = KOTLIN / "ui" / "Screens.kt"
GAME_DIR = KOTLIN / "GameDir.java"


def read(path: Path) -> str:
    return path.read_text(encoding="utf-8")


class LauncherUiTests(unittest.TestCase):
    @classmethod
    def setUpClass(cls) -> None:
        cls.index = read(INDEX)
        cls.webview = read(LAUNCHER_WEBVIEW)
        cls.main = read(MAIN_ACTIVITY)
        cls.settings = read(SETTINGS_SECTION)
        cls.screens = read(SCREENS)
        cls.game_dir = read(GAME_DIR)

    def test_launcher_is_embedded_offline(self) -> None:
        self.assertTrue(INDEX.is_file())
        self.assertIn("fonts/Saira-Variable.woff2", self.index)
        self.assertIn("fonts/Saira-Italic-900.woff2", self.index)
        self.assertNotIn("fonts.googleapis.com", self.index)
        self.assertNotIn("https://fonts", self.index)
        self.assertTrue((LAUNCHER_DIR / "fonts" / "Saira-Variable.woff2").is_file())
        self.assertTrue((ASSETS / "licenses" / "Saira-OFL.txt").is_file())
        self.assertIn('addJavascriptInterface(Bridge(), "RayLegends")', self.webview)
        self.assertIn('const val ASSET_URL = ASSET_PREFIX + "index.html"', self.webview)
        self.assertIn("loadUrl(ASSET_URL)", self.webview)
        self.assertIn("return !url.startsWith(ASSET_PREFIX)", self.webview)

    def test_bridge_exposes_all_real_wiring(self) -> None:
        for method in (
            "launcherOpenLegacy",
            "launcherPlay(): String",
            "launcherVersionName(): String",
            "launcherVersionLine(): String",
            "launcherGameDirInfo(): String",
            "launcherChooseGameDir",
            "launcherJournal(): String",
            "launcherExportLog(): String",
            "launcherIsFullscreen(): Boolean",
            "launcherSetFullscreen(on: Boolean)",
            "launcherSettings(): String",
            "launcherSetSetting(id: String, value: String): Boolean",
            "launcherBuildState(): String",
            "launcherStartBuild",
            "launcherCopyBuildLog(): String",
        ):
            self.assertIn(method, self.webview, f"pont absent de LauncherHost : {method}")
        for js_method in (
            "openLegacy",
            "play()",
            "getVersionName()",
            "getGameDirInfo()",
            "getJournal()",
            "exportLog()",
            "setFullscreen(on: Boolean)",
            "getSettings()",
            "setSetting(id: String, value: String)",
            "getBuildState()",
            "startBuild()",
            "copyBuildLog()",
        ):
            self.assertIn(js_method, self.webview, f"méthode JS absente : {js_method}")
        self.assertIn("class MainActivity : Activity(), LauncherHost", self.main)
        self.assertIn("override fun launcherPlay(): String", self.main)
        self.assertIn("GameActivity::class.java", self.main)
        self.assertIn("BuildService.gameCodePresent(this)", self.main)
        self.assertIn("BuildService.start(this)", self.main)
        self.assertIn("GameDir.inspectMain(dir)", self.main)
        self.assertIn("GameDir.problems(dir)", self.main)
        self.assertIn("GameSettingsSection.schemaJson(this)", self.main)
        self.assertIn("GameSettingsSection.writeSetting(this, id, value)", self.main)
        self.assertIn("copyBuildLogToClipboard()", self.main)
        self.assertIn('Os.setenv("LARECOMP_AUDIO_TAPS", "0", true)', self.main)
        self.assertIn("BuildService.logText(this)", self.main)
        self.assertIn("BuildService.getState()", self.main)
        self.assertIn("BuildService.getPercent()", self.main)
        self.assertIn("BuildService.getStep()", self.main)
        self.assertIn("BuildService.getError()", self.main)

    def test_no_simulated_controls_fake_data_or_unknown_warning(self) -> None:
        for forbidden in (
            "TEST_MANETTES",
            "Lancement simulé",
            "Version 1.0.2",
            "1.0.2",
            "version non reconnue",
            "main non reconnu",
        ):
            self.assertNotIn(forbidden, self.index, f"contenu retiré encore présent : {forbidden}")
        self.assertNotIn("TEST_MANETTES", self.screens)
        self.assertNotIn("GameDirMainUnknownWarning", self.screens)
        self.assertNotIn("Avertissement : main non reconnu", self.game_dir)
        self.assertNotIn("Id de build inconnu", self.game_dir)
        self.assertIn("Version du main détectée : build ", self.game_dir)
        # Le joueur n'est plus une simulation de 2,4 s : il appelle le pont réel.
        self.assertNotIn("id=\"go\"", self.index)
        self.assertIn("const action=call('play');", self.index)
        self.assertIn("if(action==='build')show('build');", self.index)

    def test_settings_are_complete_grouped_and_searchable(self) -> None:
        self.assertIn("fun schemaJson(context: Context): String", self.settings)
        self.assertIn("fun writeSetting(context: Context, id: String, value: String): Boolean", self.settings)
        self.assertIn("GameSettingsSchema.GROUPS", self.settings)
        self.assertIn('for ((group, settings) in GameSettingsSchema.GROUPS)', self.settings)
        self.assertIn('o.put("value", rawValue(file, s))', self.settings)
        self.assertIn('o.put("options", opts)', self.settings)
        # Réglages de l'application exposés avec le même pont.
        for app_key in (
            '"app.keepScreenOn"',
            '"app.animations"',
            '"app.audioExport"',
        ):
            self.assertIn(app_key, self.main)
        # Page Réglages : recherche + rendu dynamique par catégories, thème/musique conservés.
        self.assertIn('id="setSearch"', self.index)
        self.assertIn("function loadSet()", self.index)
        self.assertIn("function applySetFilter()", self.index)
        self.assertIn("parseCall('getSettings')", self.index)
        self.assertIn("call('setSetting'", self.index)
        self.assertIn("sgroupwrap", self.index)
        self.assertIn('id="theme"', self.index)
        self.assertIn('id="music"', self.index)
        # Plus de faux réglages statiques ni de gestionnaire factice.
        self.assertNotIn("querySelectorAll('.row button')", self.index)
        self.assertNotIn("Effets sonores<button", self.index)
        self.assertNotIn("Images par seconde<button", self.index)

    def test_build_screen_is_wired_to_build_service(self) -> None:
        self.assertIn('id="build"', self.index)
        self.assertIn('id="buildBar"', self.index)
        self.assertIn('id="buildPct"', self.index)
        self.assertIn('id="buildStep"', self.index)
        self.assertIn('id="buildError"', self.index)
        for label in ("Réessayer", "Copier le journal", "Retour"):
            self.assertIn(label, self.index)
        self.assertIn("function loadBuild()", self.index)
        self.assertIn("function pollBuild()", self.index)
        self.assertIn("parseCall('getBuildState')", self.index)
        self.assertIn("call('startBuild')", self.index)
        self.assertIn("call('copyBuildLog')", self.index)
        self.assertIn("copyBuildLogToClipboard", self.main)
        self.assertIn('"state", BuildService.getState()', self.main)
        self.assertIn('"percent", BuildService.getPercent()', self.main)
        self.assertIn('"step", BuildService.getStep()', self.main)
        self.assertIn('"error", BuildService.getError()', self.main)
        # Le lanceur garde sa page de construction au lieu de basculer sur l'écran natif.
        self.assertIn("if (fromLauncher) {\n            refreshLauncher(\"build\")", self.main)

    def test_old_native_screen_stays_reachable(self) -> None:
        self.assertIn('<button id="legacy">Ancien écran</button>', self.index)
        self.assertIn("$('legacy').onclick=()=>{call('openLegacy')};", self.index)
        self.assertIn("override fun launcherOpenLegacy() = show(Screen.LEGACY_HOME)", self.main)
        self.assertIn("LEGACY_HOME", self.screens)
        self.assertIn("fun home(", self.screens)
        self.assertIn("private fun homeLandscape(", self.screens)
        self.assertIn("private fun homePortrait(", self.screens)
        self.assertIn("fun settings(", self.screens)
        self.assertIn("fun buildView(", self.screens)

    def test_choices_persist_after_restart(self) -> None:
        for token in (
            "localStorage.getItem('sound')",
            "localStorage.getItem('music_on')",
            "localStorage.setItem('music_on'",
            "localStorage.getItem('pics2')",
            "localStorage.setItem('pics2'",
            "localStorage.getItem('hero')",
            "localStorage.getItem('fx')",
            "localStorage.getItem(k)",
            "indexedDB.open('rl_launcher',1)",
            "idbPut('ownMusic'",
            "restoreSong()",
        ):
            self.assertIn(token, self.index, f"persistance absente : {token}")
        # Plein écran branché sur les barres système Android, pas sur l'API Fullscreen Web.
        self.assertIn("fullscreenOn=!fullscreenOn", self.index)
        self.assertIn("call('setFullscreen',fullscreenOn)", self.index)
        self.assertNotIn("documentElement.requestFullscreen", self.index)

    def test_launcher_assets_add_no_images_or_music(self) -> None:
        forbidden = {".png", ".jpg", ".jpeg", ".webp", ".gif", ".bmp", ".svg", ".wav", ".mp3", ".ogg", ".m4a", ".flac"}
        for path in LAUNCHER_DIR.rglob("*"):
            if path.is_file():
                self.assertNotIn(path.suffix.lower(), forbidden, f"média embarqué inattendu : {path}")


if __name__ == "__main__":
    unittest.main()
