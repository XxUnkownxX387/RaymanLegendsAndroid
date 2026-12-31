"""Garde-fou du menu d'accueil (missions D à K).

Ces tests sont statiques : ils vérifient la structure des sources Kotlin, les
métadonnées des trois illustrations fournies, l'absence de déformation, et la
conservation du pont JNI, de la navigation, des paramètres et du diagnostic.

Mission K remplace les anciens tests qui figeaient le décor Canvas par des
vérifications de la nouvelle couche d'artwork. Les garde-fous JNI, navigation,
absence de faux lancement et diagnostic restent inchangés.
"""

from __future__ import annotations

import hashlib
import re
import struct
import unittest
from pathlib import Path

REPO_ROOT = Path(__file__).resolve().parents[1]
APP = REPO_ROOT / "app" / "src" / "main" / "java" / "com" / "raylegends" / "beta"
UI = APP / "ui"
MAIN = APP / "MainActivity.kt"
SCREENS = UI / "Screens.kt"
THEME = UI / "Theme.kt"
ARTWORK = UI / "Artwork.kt"
BACKDROP = UI / "ArtworkBackdropView.kt"
GRADLE = REPO_ROOT / "app" / "build.gradle.kts"
MANIFEST = REPO_ROOT / "app" / "src" / "main" / "AndroidManifest.xml"
BRIDGE = REPO_ROOT / "runtime" / "jni" / "android_bridge.cpp"
MAIN_ROOT = REPO_ROOT / "app" / "src" / "main"
DRAWABLE = MAIN_ROOT / "res" / "drawable-nodpi"
TOOLS = REPO_ROOT / "tools"

IMAGE_SUFFIXES = {".png", ".jpg", ".jpeg", ".webp", ".gif", ".svg", ".9.png"}

# Les trois seules images autorisées : nom, largeur, hauteur, type PNG, octets, SHA-256.
EXPECTED_ASSETS = {
    "home_backdrop.png": (
        1672,
        941,
        2,  # RGB, opaque
        2_134_883,
        "0dea71cfc31184cc9c0b2a45141a878902eecc0f6ab033c537730b7bd22c5593",
    ),
    "logo_rayman_legends.png": (
        2095,
        751,
        6,  # RGBA, alpha conservé
        1_623_708,
        "1c10a69afa86a38f7f7033c3244a5dae375d812b96f61b05c7fea283de1f00ff",
    ),
    "emblem_medallion.png": (
        1273,
        1236,
        6,  # RGBA, alpha conservé
        1_283_280,
        "67d95ebdee02e430ffff1f9caed7dbfd122ddb188d4a513399becc59446a2aba",
    ),
}

# Couches de l'icône adaptative, dérivées du médaillon fourni (aucun redessin).
EXPECTED_LAUNCHER_ICONS = {
    "app/src/main/res/mipmap-xxxhdpi/ic_launcher_foreground.png": (432, 432, 6),
    "app/src/main/res/mipmap-xxxhdpi/ic_launcher_monochrome.png": (432, 432, 6),
}

EXPECTED_ASSET_PATHS = sorted(
    [f"app/src/main/res/drawable-nodpi/{name}" for name in EXPECTED_ASSETS]
    + list(EXPECTED_LAUNCHER_ICONS)
)


def read(path: Path) -> str:
    return path.read_text(encoding="utf-8")


def png_metadata(path: Path) -> dict[str, int | str]:
    """Lit l'en-tête PNG sans dépendance externe."""
    data = path.read_bytes()
    if data[:8] != b"\x89PNG\r\n\x1a\n":
        raise AssertionError(f"signature PNG invalide : {path}")
    chunk_length, chunk_type = struct.unpack(">I4s", data[8:16])
    if chunk_type != b"IHDR":
        raise AssertionError(f"en-tête IHDR absent : {path}")
    width, height, bit_depth, color_type = struct.unpack(">IIBB", data[16:26])
    return {
        "bytes": len(data),
        "width": width,
        "height": height,
        "bit_depth": bit_depth,
        "color_type": color_type,
        "sha256": hashlib.sha256(data).hexdigest(),
        "chunk_length": chunk_length,
    }


class HomeUiTests(unittest.TestCase):
    def test_ui_sources_exist(self) -> None:
        expected = [
            "Theme.kt",
            "Glyphs.kt",
            "GlowButton.kt",
            "UiKit.kt",
            "Screens.kt",
            "Artwork.kt",
            "ArtworkBackdropView.kt",
        ]
        for name in expected:
            self.assertTrue((UI / name).is_file(), f"composant UI absent : {name}")
        self.assertTrue((APP / "SettingsStore.kt").is_file())

    def test_legacy_canvas_views_are_kept_but_not_used(self) -> None:
        for name in ("IllustratedBackgroundView.kt", "RaymanView.kt", "EmblemView.kt"):
            self.assertTrue((UI / name).is_file(), f"vue historique supprimée : {name}")
        screens = read(SCREENS)
        home = screens.split("fun home(", 1)[1].split("fun playInfo(", 1)[0]
        for token in ("IllustratedBackgroundView", "RaymanView", "EmblemView"):
            self.assertNotIn(token, home, f"ancienne vue Canvas encore utilisée : {token}")
        self.assertNotIn("IllustratedBackgroundView", read(MAIN))

    def test_home_is_the_launch_screen(self) -> None:
        main = read(MAIN)
        self.assertIn("show(Screen.HOME", main)
        self.assertNotIn("setContentView(surfaceView)", main)
        self.assertIn("Screen.DIAGNOSTIC", main)

    def test_native_bridge_is_preserved(self) -> None:
        main = read(MAIN)
        for token in (
            "nativeStart",
            "nativeStop",
            'System.loadLibrary("rl_runtime")',
        ):
            self.assertIn(token, main)
        bridge = read(BRIDGE)
        self.assertIn("Java_com_raylegends_beta_MainActivity_nativeStart", bridge)
        self.assertIn("Java_com_raylegends_beta_MainActivity_nativeStop", bridge)

    def test_diagnostic_does_not_launch_vulkan_surface(self) -> None:
        main = read(MAIN)
        for token in ("SurfaceView", "SurfaceHolder", "startNative", "surfaceCreated", "surfaceDestroyed"):
            self.assertNotIn(token, main)
        onCreate = main.split("override fun onCreate", 1)[1].split("private fun show", 1)[0]
        self.assertNotIn("nativeStart(", onCreate)
        self.assertIn("background.visibility = if (target == Screen.DIAGNOSTIC) View.GONE", main)

    def test_screens_and_navigation_exist(self) -> None:
        screens = read(SCREENS)
        match = re.search(r"enum class Screen\s*\{([^}]*)\}", screens)
        self.assertIsNotNone(match, "enum Screen absente")
        for name in ("HOME", "PLAY_INFO", "SETTINGS", "DIAGNOSTIC"):
            self.assertIn(name, match.group(1))
        main = read(MAIN)
        self.assertIn("history.addLast", main)
        self.assertIn("removeLastOrNull", main)
        self.assertIn("finishAndRemoveTask", main)

    def test_required_actions_are_present(self) -> None:
        screens = read(SCREENS)
        for literal in (
            'const val Play = "PLAY"',
            'const val Settings = "SETTINGS"',
            'const val Diagnostics = "DIAGNOSTICS"',
            'const val Quit = "QUIT"',
            'const val Back = "Retour"',
        ):
            self.assertIn(literal, screens)

    def test_play_action_does_not_fake_a_launch(self) -> None:
        screens = read(SCREENS)
        self.assertIn("Moteur en cours d'intégration", screens)
        self.assertIn("Aucun lancement n'est simulé.", screens)
        self.assertNotIn("Jeu lancé", screens)
        # Le texte de PLAY_INFO annonce le socle installé et l'absence du jeu.
        self.assertIn(
            "Le socle Android (interface + runtime natif de diagnostic) est installé",
            screens,
        )
        self.assertIn("n'est pas inclus dans l'APK", screens)

    def test_settings_only_expose_implemented_options(self) -> None:
        screens = read(SCREENS)
        self.assertIn("keepScreenOn", screens)
        self.assertIn("store.animations", screens)
        self.assertIn("Copy.FutureNote", screens)
        store = read(APP / "SettingsStore.kt")
        self.assertIn("PREFS_NAME", store)
        self.assertIn("prefs.edit()", store)

    def test_palette_matches_the_brief(self) -> None:
        theme = read(THEME).lower()
        for color in ("0xffffc53d", "0xff8b5cf6", "0xff38bdf8", "0xff1b1038"):
            self.assertIn(color, theme, f"couleur absente de la palette : {color}")

    def test_responsive_layout_uses_weights_and_scale(self) -> None:
        theme = read(THEME)
        self.assertIn("widthDp", theme)
        self.assertIn("heightDp", theme)
        self.assertIn("coerceIn(0.90f, 1.45f)", theme)
        self.assertIn("adaptiveWidth", theme)
        screens = read(SCREENS)
        self.assertIn("ScrollView", screens)
        self.assertIn("widthDp < ui.heightDp", screens)
        self.assertIn("0.46f", screens)
        self.assertIn("0.88f", screens)
        main = read(MAIN)
        self.assertIn("onConfigurationChanged", main)

    def test_version_is_read_from_package_manager(self) -> None:
        main = read(MAIN)
        self.assertIn("packageManager.getPackageInfo", main)
        self.assertIn("versionName", main)
        self.assertIn("longVersionCode", main)

    def test_diagnostic_is_explicitly_labelled(self) -> None:
        screens = read(SCREENS)
        self.assertIn("DIAGNOSTIC VULKAN", screens)
        self.assertIn("#FF7A1A", screens)
        self.assertIn("aucune logique de jeu", screens)

    def test_no_androidx_or_new_dependency(self) -> None:
        gradle = read(GRADLE)
        # Aucune dépendance AndroidX, Compose, ni bibliothèque de chargement d'images tierce.
        for forbidden in (
            "androidx.core",
            "androidx.lifecycle",
            "androidx.savedstate",
            "androidx.viewmodel",
            "androidx.compose",
            "compose-bom",
            "activity-compose",
            "coil",
            "glide",
            "picasso",
            "fresco",
        ):
            self.assertNotIn(forbidden, gradle)
        for loader in ("coil", "glide", "picasso", "fresco"):
            self.assertNotIn(loader, read(ARTWORK).lower())
        # Vérifie que le plugin Compose a été retiré.
        root_gradle = read(REPO_ROOT / "build.gradle.kts")
        self.assertNotIn("kotlin-compose", root_gradle)
        self.assertNotIn("kotlin.plugin.compose", root_gradle)
        # gradle.properties doit avoir android.useAndroidX=false
        props = read(REPO_ROOT / "gradle.properties")
        self.assertIn("android.useAndroidX=false", props)

    # --- Mission K : les trois assets fournis ---------------------------------

    def test_only_provided_and_derived_images_are_tracked(self) -> None:
        offenders = sorted(
            path.relative_to(REPO_ROOT).as_posix()
            for path in MAIN_ROOT.rglob("*")
            if path.is_file() and path.suffix.lower() in IMAGE_SUFFIXES
        )
        self.assertEqual(
            offenders,
            EXPECTED_ASSET_PATHS,
            f"seules les illustrations fournies et les couches dérivées sont autorisées : {offenders}",
        )
        # Le dossier assets porte la police DejaVu (copiée par GameActivity)
        # et les licences des composants tiers.
        self.assertTrue((MAIN_ROOT / "assets").is_dir(), "dossier assets attendu")
        self.assertTrue(
            (MAIN_ROOT / "assets" / "res" / "DejaVuSans.ttf").is_file(),
            "DejaVuSans.ttf absent",
        )
        for name in ("runtime.txt", "libadrenotools.txt", "imgui.txt", "DejaVu.txt"):
            self.assertTrue(
                (MAIN_ROOT / "assets" / "licenses" / name).is_file(),
                f"licence absente : {name}",
            )

    def test_asset_metadata_and_alpha_are_preserved(self) -> None:
        for name, (width, height, color_type, byte_size, sha) in EXPECTED_ASSETS.items():
            path = DRAWABLE / name
            self.assertTrue(path.is_file(), f"illustration absente : {name}")
            info = png_metadata(path)
            self.assertEqual((info["width"], info["height"]), (width, height), name)
            self.assertEqual(info["bit_depth"], 8, name)
            self.assertEqual(info["color_type"], color_type, name)
            self.assertEqual(info["bytes"], byte_size, name)
            self.assertEqual(info["sha256"], sha, f"contenu modifié : {name}")

    def test_transparency_is_kept_for_logo_and_emblem(self) -> None:
        for name in ("logo_rayman_legends.png", "emblem_medallion.png"):
            self.assertEqual(png_metadata(DRAWABLE / name)["color_type"], 6, name)
        self.assertEqual(png_metadata(DRAWABLE / "home_backdrop.png")["color_type"], 2)

    def test_artwork_loader_uses_bounded_decoding(self) -> None:
        artwork = read(ARTWORK)
        for token in (
            "R.drawable.home_backdrop",
            "R.drawable.logo_rayman_legends",
            "R.drawable.emblem_medallion",
            "BitmapFactory",
            "inJustDecodeBounds",
            "inSampleSize",
            "inPreferredConfig",
            "RGB_565",
            "ARGB_8888",
            "heightForWidth",
            "widthForHeight",
            "LogoAspect",
            "EmblemAspect",
            "BackdropAspect",
        ):
            self.assertIn(token, artwork)
        self.assertNotIn("createScaledBitmap", artwork)
        self.assertNotIn("assets/", artwork)

    def test_images_are_loaded_not_drawn_programmatically(self) -> None:
        backdrop = read(BACKDROP)
        for token in (
            "Matrix",
            "drawBitmap",
            "setScale(scale, scale)",
            "OVERSCAN",
            "drawParticles",
            "PARTICLE_COUNT",
        ):
            self.assertIn(token, backdrop)
        # Le fond reste une image ; les cercles servent uniquement aux particules.
        self.assertNotIn("drawPath(", backdrop)
        self.assertNotIn("Path()", backdrop)
        self.assertIn("drawCircle(", backdrop)
        artwork = read(ARTWORK)
        self.assertIn("loadInto", artwork)
        self.assertIn("Thread {", artwork)
        self.assertIn("view.post", artwork)

    def test_no_deformation_in_dimension_calculations(self) -> None:
        artwork = read(ARTWORK)
        self.assertIn("const val BackdropAspect = BACKDROP_WIDTH.toFloat() / BACKDROP_HEIGHT", artwork)
        self.assertIn("const val LogoAspect = LOGO_WIDTH.toFloat() / LOGO_HEIGHT", artwork)
        self.assertIn("const val EmblemAspect = EMBLEM_WIDTH.toFloat() / EMBLEM_HEIGHT", artwork)
        backdrop = read(BACKDROP)
        self.assertIn("max(viewWidth / bmp.width, viewHeight / bmp.height) * OVERSCAN", backdrop)
        self.assertNotIn("setScale(scaleX", backdrop)
        screens = read(SCREENS)
        home = screens.split("fun home(", 1)[1].split("fun playInfo(", 1)[0]
        self.assertIn("ImageView.ScaleType.FIT_CENTER", home)
        self.assertIn("adjustViewBounds = false", home)
        self.assertIn("Artwork.heightForWidth", home)
        self.assertIn("Artwork.heightForWidth(emblemWidth, Artwork.EmblemAspect)", home)
        self.assertGreaterEqual(home.count("Artwork.Logo"), 1)
        self.assertGreaterEqual(home.count("Artwork.Emblem"), 2)

    def test_portrait_uses_a_focused_crop_of_the_same_backdrop(self) -> None:
        backdrop = read(BACKDROP)
        self.assertIn("focusX = if (portrait) 0.42f else 0.50f", backdrop)
        self.assertIn("focusY = if (portrait) 0.50f else 0.46f", backdrop)
        self.assertIn("portrait = height > width", backdrop)
        artwork = read(ARTWORK)
        self.assertEqual(artwork.count("R.drawable.home_backdrop"), 1)
        self.assertNotIn("home_backdrop_portrait", artwork)
        screens = read(SCREENS)
        self.assertIn("homePortrait(", screens)
        self.assertIn("homeLandscape(", screens)

    def test_backdrop_motion_is_bounded_and_allocation_free(self) -> None:
        backdrop = read(BACKDROP)
        for token in (
            "DRIFT_X = 0.009f",
            "DRIFT_Y = 0.004f",
            "OVERSCAN = 1.02f",
            "BREATHE = 0.0018f",
            "PARTICLE_COUNT = 28",
            "seedParticles",
            "drawParticles",
            "ValueAnimator",
            "areAnimatorsEnabled",
        ):
            self.assertIn(token, backdrop)
        draw_section = backdrop.split("override fun onDraw", 1)[1]
        self.assertNotIn("Random", draw_section)
        self.assertNotIn("Bitmap.createBitmap", draw_section)
        self.assertNotIn("FloatArray(", draw_section)

    def test_backdrop_dim_and_diagnostic_visibility(self) -> None:
        main = read(MAIN)
        self.assertIn("background.dimAmount = when (target)", main)
        self.assertIn("Screen.SETTINGS -> 0.46f", main)
        self.assertIn("Screen.PLAY_INFO -> 0.24f", main)
        self.assertIn("Screen.HOME -> 0f", main)
        self.assertIn("background.visibility = if (target == Screen.DIAGNOSTIC) View.GONE", main)

    def test_animations_setting_reaches_the_new_backdrop(self) -> None:
        backdrop = read(BACKDROP)
        self.assertIn("animationsEnabled", backdrop)
        self.assertIn("startMotion()", backdrop)
        self.assertIn("stopMotion()", backdrop)
        main = read(MAIN)
        self.assertIn("background.animationsEnabled = store.animations", main)
        screens = read(SCREENS)
        self.assertIn(
            "PulseDotView(activity).apply { animationsEnabled = animations }", screens,
        )

    # --- Missions D/F/G conservées : honnêteté, navigation, identité ----------

    def test_copy_reports_real_progress(self) -> None:
        screens = read(SCREENS)
        for literal in (
            'const val StatusLine = "PRÉ-ALPHA · RUNTIME NATIF INSTALLÉ"',
            'const val EngineOff = "RUNTIME NATIF INSTALLÉ"',
            'const val ProgressInterfaceValue = "Opérationnelle"',
            'const val ProgressNavValue = "Implémentée"',
            'const val ProgressSettingsValue = "Base disponible"',
            'const val ProgressRuntimeValue = "Runtime natif intégré"',
            'const val ProgressGameValue = "Pas encore jouable"',
            'const val ProgressNextValue = "Intégration du jeu"',
            "const val PlayTitle = \"Moteur en cours d'intégration\"",
            'const val PlaySocle = "Socle Android (interface + runtime natif) : installé"',
            'const val PlayEngine = "Moteur de jeu : non intégré"',
            'const val PlayData = "Données de jeu : non incluses"',
            'const val PlayInfoAccess = "Informations du jeu"',
            'const val LaunchRuntime = "Lancer le runtime SDL"',
        ):
            self.assertIn(literal, screens)
        self.assertNotIn("Jeu lancé", screens)
        self.assertNotIn('"Moteur intégré"', screens)
        # Les anciens avertissements de moteur non intégré sont retirés.
        self.assertNotIn("MOTEUR NON INTÉGRÉ", screens)

    def test_home_buttons_and_navigation_preserved(self) -> None:
        screens = read(SCREENS)
        for literal in (
            "GlowButton(activity, Copy.Play, Glyph.PLAY, ButtonStyle.PRIMARY, onPlay)",
            "GlowButton(activity, Copy.Settings, Glyph.GEAR, ButtonStyle.SECONDARY, onSettings)",
            "GlowButton(activity, Copy.Diagnostics, Glyph.INFO, ButtonStyle.SECONDARY, onDiagnostic)",
            "GlowButton(activity, Copy.Quit, Glyph.EXIT, ButtonStyle.GHOST, onQuit)",
        ):
            self.assertIn(literal, screens)
        main = read(MAIN)
        self.assertIn("private fun handleBack", main)
        self.assertIn("::openDiagnostic", main)
        self.assertIn("finishAndRemoveTask", main)

    def test_press_feedback_is_kept(self) -> None:
        button = read(UI / "GlowButton.kt")
        self.assertIn("scaleX(0.975f)", button)
        self.assertIn("overlayPaint", button)
        self.assertIn("pressProgress", button)

    def test_buttons_have_layered_glow_and_ripple(self) -> None:
        button = read(UI / "GlowButton.kt")
        for token in (
            "glowPaint",
            "glossPaint",
            "ripplePaint",
            "badgePaint",
            "clipPath.addRoundRect",
            "HapticFeedbackConstants",
            "animatePress",
        ):
            self.assertIn(token, button)
        self.assertIn("ValueAnimator.areAnimatorsEnabled()", button)

    def test_settings_uses_custom_animated_toggle(self) -> None:
        uikit = read(UI / "UiKit.kt")
        for token in (
            "class ToggleSwitchView",
            "setOnCheckedChangeListener",
            "onInitializeAccessibilityNodeInfo",
            "info.isCheckable",
            "animateTo",
        ):
            self.assertIn(token, uikit)
        screens = read(SCREENS)
        self.assertIn("ToggleSwitchView(activity)", screens)
        self.assertNotIn("Switch(activity)", screens)
        self.assertIn("UiKit.glassRow", screens)
        self.assertIn("UiKit.sectionHeader", screens)

    def test_micro_motion_respects_animations(self) -> None:
        uikit = read(UI / "UiKit.kt")
        for token in (
            "object MicroMotion",
            "WeakHashMap",
            "ValueAnimator.areAnimatorsEnabled()",
            "onViewDetachedFromWindow",
        ):
            self.assertIn(token, uikit)
        screens = read(SCREENS)
        self.assertIn("MicroMotion.float(", screens)
        self.assertIn("amplitudeDp = if (resId == Artwork.Emblem) 2.4f else 1.1f", screens)

    def test_debug_and_release_identities_are_separate(self) -> None:
        gradle = read(GRADLE)
        self.assertIn('applicationId = "com.raylegends.beta"', gradle)
        self.assertIn('applicationIdSuffix = ".debug"', gradle)
        self.assertIn('namespace = "com.raylegends.beta"', gradle)

    def test_natural_palette_replaces_violet_dominance(self) -> None:
        theme = read(THEME)
        for token in (
            "LeafGreen", "LeafLight", "Turquoise", "ForestDeep",
            "CanopyDeep", "WarmCoral", "Lagoon",
        ):
            self.assertIn(token, theme)
        self.assertIn("BackgroundTop = 0xFF071C26", theme)
        screens = read(SCREENS)
        self.assertIn("0x332DD4BF", screens)
        self.assertIn("Palette.LeafLight", screens)

    def test_adaptive_launcher_icon_is_declared(self) -> None:
        manifest = read(MANIFEST)
        self.assertIn('android:icon="@mipmap/ic_launcher"', manifest)
        self.assertIn('android:roundIcon="@mipmap/ic_launcher_round"', manifest)
        res = REPO_ROOT / "app" / "src" / "main" / "res"
        for name in ("ic_launcher.xml", "ic_launcher_round.xml"):
            adaptive = read(res / "mipmap-anydpi" / name)
            self.assertIn("<adaptive-icon", adaptive)
            self.assertIn("@drawable/ic_launcher_background", adaptive)
            self.assertIn("@mipmap/ic_launcher_foreground", adaptive)
            self.assertIn("@mipmap/ic_launcher_monochrome", adaptive)
            self.assertIn("<monochrome", adaptive)
        background = read(res / "drawable" / "ic_launcher_background.xml")
        self.assertIn("<gradient", background)
        self.assertIn('android:type="radial"', background)
        self.assertIn('android:type="linear"', background)
        for relative, (width, height, color_type) in EXPECTED_LAUNCHER_ICONS.items():
            path = REPO_ROOT / relative
            self.assertTrue(path.is_file(), f"couche d'icône absente : {relative}")
            info = png_metadata(path)
            self.assertEqual((info["width"], info["height"]), (width, height), relative)
            self.assertEqual(info["bit_depth"], 8, relative)
            self.assertEqual(info["color_type"], color_type, relative)

    def test_launcher_icon_is_derived_from_the_medallion(self) -> None:
        generator = read(TOOLS / "generate_launcher_icon.py")
        for token in (
            "emblem_medallion.png",
            "ic_launcher_foreground.png",
            "ic_launcher_monochrome.png",
            "CANVAS = 432",
            "CONTENT_HEIGHT = 330",
            'getchannel("A")',
            "LANCZOS",
        ):
            self.assertIn(token, generator)
        self.assertNotIn("ImageDraw", generator)
        self.assertNotIn("ellipse(", generator)
        self.assertNotIn("polygon(", generator)

    def test_launcher_monochrome_reuses_the_foreground_alpha(self) -> None:
        try:
            from PIL import Image
        except ImportError:  # pragma: no cover - dépend de l'environnement
            self.skipTest("Pillow non installé")
        foreground = Image.open(
            REPO_ROOT / "app" / "src" / "main" / "res" / "mipmap-xxxhdpi"
            / "ic_launcher_foreground.png"
        )
        monochrome = Image.open(
            REPO_ROOT / "app" / "src" / "main" / "res" / "mipmap-xxxhdpi"
            / "ic_launcher_monochrome.png"
        )
        self.assertEqual(
            foreground.getchannel("A").tobytes(),
            monochrome.getchannel("A").tobytes(),
            "la couche monochrome doit réutiliser exactement l'alpha du médaillon",
        )

    def test_manifest_keeps_landscape_and_single_activity(self) -> None:
        manifest = read(MANIFEST)
        self.assertIn('android:screenOrientation="sensorLandscape"', manifest)
        self.assertIn('android:name=".MainActivity"', manifest)
        self.assertNotIn("BOTW", manifest)
        # Activité SDL du runtime natif, sans intent-filter (lancée par le menu).
        self.assertIn('android:name=".GameActivity"', manifest)
        self.assertIn('android:exported="false"', manifest)
        self.assertIn("android.permission.MANAGE_EXTERNAL_STORAGE", manifest)
        # Le jeu est aussi en paysage (sensorLandscape) et ne doit pas être recréé
        # à la rotation (configChanges), sinon SDLActivity.onCreate verrouille l'app.
        game = manifest[manifest.index('android:name=".GameActivity"'):]
        self.assertIn('android:screenOrientation="sensorLandscape"', game)
        self.assertIn('android:configChanges="orientation|screenSize|screenLayout|keyboardHidden|uiMode"', game)

    def test_game_activity_forces_landscape_orientation(self) -> None:
        ga = read(APP / "GameActivity.java")
        self.assertIn(
            "public void setOrientationBis(int w, int h, boolean resizable, String hint) {",
            ga,
        )
        self.assertIn(
            'super.setOrientationBis(w, h, resizable, "LandscapeLeft LandscapeRight");',
            ga,
        )

    def test_game_activity_propagates_rotation_without_recreation(self) -> None:
        ga = read(APP / "GameActivity.java")
        self.assertIn("import android.content.res.Configuration;", ga)
        self.assertIn("public void onConfigurationChanged(Configuration newConfig) {", ga)
        self.assertIn("super.onConfigurationChanged(newConfig);", ga)
        self.assertIn("SDLActivity.getCurrentRotation()", ga)
        self.assertIn("SDLActivity.onNativeRotationChanged(rotation);", ga)

    def test_no_reference_to_the_visual_reference_project(self) -> None:
        for path in APP.rglob("*.kt"):
            self.assertNotIn("botw", read(path).lower(), f"référence tierce dans {path.name}")

    def test_old_identity_is_not_reintroduced(self) -> None:
        legacy = "io." + "github." + "xxunkownxx387" + ".raylegends"
        for path in APP.rglob("*.kt"):
            self.assertNotIn(legacy, read(path))


    # --- Étape A : activité SDL GameActivity et runtime natif --------------

    GAME_ACTIVITY = REPO_ROOT / "app" / "src" / "main" / "java" / "com" / "raylegends" / "beta" / "GameActivity.java"

    def test_game_activity_exists(self) -> None:
        self.assertTrue(self.GAME_ACTIVITY.is_file(), "GameActivity.java absent")
        text = read(self.GAME_ACTIVITY)
        self.assertIn("package com.raylegends.beta;", text)
        self.assertIn("extends SDLActivity", text)
        self.assertIn('return new String[] { "SDL3", "shaderc_shared", "main" };', text)
        for env in (
            "LARECOMP_NATIVE_LIB_DIR",
            "LARECOMP_APP",
            "LARECOMP_NO_LAUNCHER",
            "LARECOMP_GAME_DIR",
        ):
            self.assertIn(env, text)

    def test_game_activity_jni_stubs_match_the_native_surface(self) -> None:
        text = read(self.GAME_ACTIVITY)
        for literal in (
            "public static void vibrateDevice(int amplitude, int ms)",
            "public static void gameRunning(boolean on)",
            "public static void setMulticastLock(boolean on)",
            "public static void setWifiLock(boolean on)",
            "public static float maxRefreshRate()",
            "public static boolean driverErrorDialog(String msg)",
            "public static int openLog(boolean on)",
            "public static void closeLog()",
            "public static void importBnp(String path)",
            "public static void importModInPlace(String path)",
            "public static void importMod(String path)",
            "public static void importCheat(String path)",
        ):
            self.assertIn(literal, text)
        self.assertIn("public void showCoopVoiceTest()", text)
        self.assertIn("public int coopVoiceCommand(int a, int b, int c)", text)

    def test_main_activity_opens_the_game_activity(self) -> None:
        main = read(MAIN)
        for token in (
            "private fun openGame()",
            "private fun canManageAllFilesAccess(): Boolean {",
            "import android.os.Environment",
            "isExternalStorageManager",
            "startActivity(Intent(this, GameActivity::class.java))",
            "Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION",
        ):
            self.assertIn(token, main)

    def test_gradle_declares_debug_suffix_and_dep_libs(self) -> None:
        gradle = read(GRADLE)
        self.assertIn('applicationIdSuffix = ".debug"', gradle)
        self.assertIn("android/deps/out", gradle)
        self.assertIn("useLegacyPackaging = true", gradle)

    def test_copy_launch_affordances_are_present(self) -> None:
        screens = read(SCREENS)
        self.assertIn(
            "GlowButton(activity, Copy.LaunchRuntime, Glyph.PLAY, ButtonStyle.SECONDARY, onLaunch)",
            screens,
        )
        self.assertIn(
            "GlowButton(activity, Copy.PlayInfoAccess, Glyph.INFO, ButtonStyle.SECONDARY, onOpenPlayInfo)",
            screens,
        )


if __name__ == "__main__":
    unittest.main()
