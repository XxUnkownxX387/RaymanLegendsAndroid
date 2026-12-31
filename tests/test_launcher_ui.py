"""Contrats du lanceur WebView embarqué (`assets/launcher/index.html`).

L'accueil officiel est la maquette WebView. Les pages Galerie, Réglages, Dossier,
Journal et construction restent dans `assets/launcher/index.html`, embarqué hors
ligne et branchées sur Android par le pont JavaScript `window.RayLegends`.
La migration inverse (natif Compose -> WebView) se fait une fois via `getNativeState()`
si la période native a été initialisée et pas encore restaurée.
Le secours automatique bascule sur `Screen.LEGACY_HOME` si la WebView échoue.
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
NATIVE_DATA = KOTLIN / "ui" / "NativeLauncherData.kt"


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
        cls.native_data = read(NATIVE_DATA)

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
            "launcherPlay(): String",
            "launcherVersionName(): String",
            "launcherVersionLine(): String",
            "launcherGameDirInfo(): String",
            "launcherChooseGameDir",
            "launcherJournal(): String",
            "launcherExportLog(): String",
            "launcherSettings(): String",
            "launcherSetSetting(id: String, value: String): Boolean",
            "launcherBuildState(): String",
            "launcherStartBuild",
            "launcherCopyBuildLog(): String",
            "launcherSafeInsets(): String",
            "launcherNativeState(): String?",
        ):
            self.assertIn(method, self.webview, f"pont absent de LauncherHost : {method}")
        for js_method in (
            "play()",
            "getVersionName()",
            "getGameDirInfo()",
            "getJournal()",
            "exportLog()",
            "getSettings()",
            "setSetting(id: String, value: String)",
            "getBuildState()",
            "startBuild()",
            "copyBuildLog()",
            "getInsets(): String",
            "getNativeState(): String?",
        ):
            self.assertIn(js_method, self.webview, f"méthode JS absente : {js_method}")
        self.assertIn("class MainActivity : Activity(), LauncherHost", self.main)
        self.assertIn("override fun launcherPlay(): String", self.main)
        self.assertIn("override fun launcherNativeState(): String?", self.main)
        self.assertIn("override fun launcherSafeInsets(): String", self.main)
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

    def test_old_native_screen_stays_reachable_as_fallback(self) -> None:
        # Les boutons « Ancien écran » et « Quitter le plein écran » sont retirés de l'interface.
        self.assertNotIn("Ancien écran", self.index)
        self.assertNotIn('id="legacy"', self.index)
        self.assertNotIn('id="full"', self.index)
        self.assertNotIn("Quitter le plein", self.index)
        # L'ancien écran natif reste joignable **uniquement en secours automatique** (WebView failure).
        self.assertIn("onWebViewFailure", self.main)
        self.assertIn("Screen.LEGACY_HOME", self.main)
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
        # Plage de la musique : fichier utilisateur uniquement (IndexedDB `ownMusic`).
        self.assertIn("let song,on=false,musicOn=false;", self.index)
        self.assertIn("function play(){if(song)song.play().catch(()=>{})}", self.index)
        self.assertIn("id=\"music\"", self.index)
        self.assertIn("id=\"own\"", self.index)
        # Aucune nappe de synthèse par défaut : le bloc musique ne crée pas d'oscillateur.
        music_pos = self.index.index("// musique : uniquement")
        bridge_pos = self.index.index("// pont Android + données réelles")
        music_block = self.index[music_pos:bridge_pos]
        self.assertNotIn("createOscillator", music_block)
        self.assertNotIn("AudioContext", music_block)
        self.assertNotIn("nappe de synthé", self.index)
        # Plus de bascule plein écran dans la maquette : barres toujours masquées côté Android.
        self.assertNotIn("fullscreenOn", self.index)
        self.assertNotIn("call('setFullscreen'", self.index)
        self.assertNotIn("documentElement.requestFullscreen", self.index)

    def test_fullscreen_permanent_and_safe_area(self) -> None:
        # Android : Activity (pas ComponentActivity), encoche incluse (ALWAYS) et barres masquées en boucle.
        self.assertIn("class MainActivity : Activity()", self.main)
        self.assertIn("LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS", self.main)
        self.assertIn("LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES", self.main)
        self.assertIn("window.setDecorFitsSystemWindows(false)", self.main)
        self.assertIn("WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout()", self.main)
        self.assertIn("override fun onWindowFocusChanged(hasFocus: Boolean)", self.main)
        self.assertIn("hideSystemBars()", self.main)
        self.assertIn("WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE", self.main)
        # Pages WebView : #backdrop plein écran + #app remplissant 100% de l'écran physique.
        self.assertIn("viewport-fit=cover", self.index)
        self.assertIn('<div id="backdrop"></div>', self.index)
        self.assertIn("function syncBackdrop()", self.index)
        self.assertIn("const fit=()=>{", self.index)
        self.assertIn("Math.max(vw/915, vh/412)", self.index)
        self.assertIn("getInsets", self.index)
        self.assertIn('--safe-l', self.index)
        self.assertIn('--safe-t', self.index)
        self.assertIn('--safe-r', self.index)
        self.assertIn('--safe-b', self.index)
        self.assertIn("override fun launcherSafeInsets(): String", self.main)
        self.assertIn('JSONObject()', self.main)

    def test_native_to_webview_migration_once(self) -> None:
        # Migration inverse : lecture unique des données natives via getNativeState()
        # si `migrated_from_webview` est vrai et pas encore restauré.
        self.assertIn("restored_from_native", self.index)
        self.assertIn("getNativeState", self.index)
        self.assertIn("migrated_from_webview", self.native_data)
        self.assertIn("KEY_MIGRATED", self.native_data)
        self.assertIn("launcherNativeState(): String?", self.webview)
        self.assertIn("fun launcherNativeState(): String?", self.main)
        self.assertIn("NativeLauncherData.read(this)", self.main)

    def test_no_compose_or_androidx_in_launcher(self) -> None:
        # Le paquet ui/launcher a été supprimé, plus de Compose dans le lanceur.
        self.assertNotIn("@Composable", self.webview)
        self.assertNotIn("androidx.compose", self.webview)
        self.assertNotIn("ComposeView", self.main)
        self.assertNotIn("NativeLauncherHome", self.main)
        self.assertNotIn("LauncherHomeSession", self.main)
        self.assertNotIn("LauncherStore", self.main)

    def test_launcher_assets_add_no_images_or_music(self) -> None:
        forbidden = {".png", ".jpg", ".jpeg", ".webp", ".gif", ".bmp", ".svg", ".wav", ".mp3", ".ogg", ".m4a", ".flac"}
        for path in LAUNCHER_DIR.rglob("*"):
            if path.is_file():
                self.assertNotIn(path.suffix.lower(), forbidden, f"média embarqué inattendu : {path}")


if __name__ == "__main__":
    unittest.main()