"""Contrats du lanceur (accueil natif Compose + pages WebView de repli).

L'accueil officiel est `NativeLauncherHome` (Canvas Compose). Les pages Galerie, Réglages,
Dossier, Journal et construction restent dans `assets/launcher/index.html`, embarqué hors
ligne et branché sur Android par le pont JavaScript `window.RayLegends`. L'état de la
maquette est migré une fois vers `LauncherStore`, puis synchronisé à chaque retour de page.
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
LAUNCHER_PKG = KOTLIN / "ui" / "launcher"
NATIVE_HOME = LAUNCHER_PKG / "NativeLauncherHome.kt"
RENDERER = LAUNCHER_PKG / "LauncherHomeRenderer.kt"
LAYOUT = LAUNCHER_PKG / "LauncherLayout.kt"
SESSION = LAUNCHER_PKG / "LauncherHomeSession.kt"
THEME = LAUNCHER_PKG / "LauncherTheme.kt"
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
        cls.native_home = read(NATIVE_HOME)
        cls.renderer = read(RENDERER)
        cls.layout = read(LAYOUT)
        cls.session = read(SESSION)
        cls.theme = read(THEME)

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
            "launcherImportState(state: String): Boolean",
            "launcherSafeInsets(): String",
            "launcherClosePage()",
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
            "importState(state: String): Boolean",
            "getInsets(): String",
            "closePage()",
        ):
            self.assertIn(js_method, self.webview, f"méthode JS absente : {js_method}")
        self.assertIn(
            "class MainActivity : ComponentActivity(), LauncherHost, LauncherHomeActions",
            self.main,
        )
        self.assertIn("override fun launcherPlay(): String", self.main)
        self.assertIn("override fun launcherImportState(state: String): Boolean", self.main)
        self.assertIn("override fun launcherSafeInsets(): String", self.main)
        self.assertIn("override fun launcherClosePage()", self.main)
        self.assertIn("fun importState(state: String): Boolean", self.webview)
        self.assertIn("fun getInsets(): String", self.webview)
        self.assertIn("fun closePage()", self.webview)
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
        # Les boutons « Ancien écran » et « Quitter le plein écran » sont retirés de l'interface.
        self.assertNotIn("Ancien écran", self.index)
        self.assertNotIn('id="legacy"', self.index)
        self.assertNotIn('id="full"', self.index)
        self.assertNotIn("Quitter le plein", self.index)
        # L'ancien écran natif reste joignable par le pont (repli), sans bouton visible.
        self.assertIn("override fun launcherOpenLegacy() = show(Screen.LEGACY_HOME)", self.main)
        self.assertIn("override fun onOpenLegacy() = launcherOpenLegacy()", self.main)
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
        # Android : ComponentActivity, encoche incluse (ALWAYS) et barres masquées en boucle.
        self.assertIn("ComponentActivity()", self.main)
        self.assertIn("LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS", self.main)
        self.assertIn("LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES", self.main)
        self.assertIn("window.setDecorFitsSystemWindows(false)", self.main)
        self.assertIn("WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout()", self.main)
        self.assertIn("override fun onWindowFocusChanged(hasFocus: Boolean)", self.main)
        self.assertIn("hideSystemBars()", self.main)
        self.assertIn("WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE", self.main)
        # Le fond couvre tout, la scène tient dans la zone sûre.
        self.assertIn("fun cover(width: Float, height: Float)", self.layout)
        self.assertIn("fun fit(width: Float, height: Float, insets: LauncherInsets)", self.layout)
        self.assertIn("fun toLogical(framing: LauncherFraming", self.layout)
        self.assertIn("LauncherViewport.cover(width, height)", self.renderer)
        self.assertIn("LauncherViewport.fit(width, height, insets)", self.renderer)
        self.assertIn("drawBackdrop", self.renderer)
        self.assertNotIn("drawFloatingButtons", self.renderer)
        self.assertNotIn("fullOff", self.layout)
        self.assertNotIn("fullOn", self.layout)
        # Pages WebView : #backdrop plein écran + #app ajustée hors encoche via getInsets.
        self.assertIn("viewport-fit=cover", self.index)
        self.assertIn('<div id="backdrop"></div>', self.index)
        self.assertIn("function syncBackdrop()", self.index)
        self.assertIn("const fit=()=>{const i=safeInsets()", self.index)
        self.assertIn("getInsets", self.index)
        self.assertIn('setProperty(\'--ox\'', self.index)
        self.assertIn('setProperty(\'--oy\'', self.index)
        self.assertIn("override fun launcherSafeInsets(): String", self.main)
        self.assertIn('JSONObject()', self.main)

    def test_native_home_compose_and_migration_bridge(self) -> None:
        # Accueil natif Compose : dessin en phase draw, boucle avecFrameNanos, média hors fil UI.
        self.assertIn("@Composable", self.native_home)
        self.assertIn("Canvas(", self.native_home)
        self.assertIn("withFrameNanos", self.native_home)
        self.assertIn("Dispatchers.IO", self.native_home)
        self.assertIn("LauncherMediaLoader.load", self.native_home)
        self.assertIn("LauncherViewport.fit", self.native_home)
        self.assertIn("LauncherViewport.toLogical", self.native_home)
        self.assertIn("drawIntoCanvas", self.native_home)
        self.assertIn("if (!paused)", self.native_home)
        self.assertIn("LauncherHomeSession", self.native_home)
        self.assertIn("ComposeView(this)", self.main)
        self.assertIn("NativeLauncherHome(session = session, insets = homeInsets.value)", self.main)
        # Migration WebView -> natif : import unique puis destruction de la WebView cachée.
        self.assertIn("function collectState()", self.index)
        self.assertIn("call('importState',collectState())", self.index)
        self.assertIn("exportState:()=>collectState()", self.index)
        self.assertIn("window.RL={", self.index)
        self.assertIn("show:id=>", self.index)
        self.assertIn("fit:()=>fit()", self.index)
        self.assertIn("fun exportState(onState:", self.webview)
        self.assertIn("decodeJsString", self.webview)
        self.assertIn("fun showPage(page: String)", self.webview)
        self.assertIn("override fun launcherImportState(state: String): Boolean", self.main)
        self.assertIn("if (launcherStore.migratedFromWebView) return false", self.main)
        self.assertIn("launcherStore.migratedFromWebView = true", self.main)
        self.assertIn("destroyMigrationView()", self.main)
        self.assertIn("applyMigrationValues(map)", self.main)
        self.assertIn("picsJson", self.main)
        self.assertIn("heroData", self.main)
        self.assertIn("fxJson", self.main)
        # Les pages restent accessibles en overlay WebView, la session native est mise en pause.
        self.assertIn("openLauncherPage(page: String)", self.main)
        self.assertIn("closeLauncherPage(sync: Boolean)", self.main)
        self.assertIn("homeSession?.setPausedValue(true)", self.main)
        self.assertIn("syncFromLauncherWebView(view)", self.main)

    def test_launcher_assets_add_no_images_or_music(self) -> None:
        forbidden = {".png", ".jpg", ".jpeg", ".webp", ".gif", ".bmp", ".svg", ".wav", ".mp3", ".ogg", ".m4a", ".flac"}
        for path in LAUNCHER_DIR.rglob("*"):
            if path.is_file():
                self.assertNotIn(path.suffix.lower(), forbidden, f"média embarqué inattendu : {path}")


if __name__ == "__main__":
    unittest.main()
