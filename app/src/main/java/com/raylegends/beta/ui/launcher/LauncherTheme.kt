package com.raylegends.beta.ui.launcher

import android.content.Context
import android.content.SharedPreferences
import android.graphics.Typeface
import com.raylegends.beta.R

/** Les quatre présentations du lanceur : deux styles de base et deux mondes secrets. */
enum class LauncherStyle(val key: String, val label: String) {
    NORMAL("", "Normal"),
    GACHA("g", "Gacha"),
    VERT("vert", "Monde vert"),
    BLEU("bleu", "Monde bleu"),
    ;

    val isWorld: Boolean get() = this == VERT || this == BLEU
}

data class LauncherTheme(
    val id: String,
    val name: String,
    val accent: Int,
)

/** Thèmes, accents et noms exactement repris de la maquette HTML. */
object LauncherThemes {
    val normal = listOf(
        LauncherTheme("", "Crépuscule", 0xFFD9FF43.toInt()),
        LauncherTheme("neon", "Espace", 0xFFC9A8FF.toInt()),
        LauncherTheme("indus", "Sakura", 0xFFFF9AB5.toInt()),
        LauncherTheme("pop", "Pop", 0xFFFFE600.toInt()),
    )
    val gacha = listOf(
        LauncherTheme("", "Nuit dorée", 0xFFFFC21C.toInt()),
        LauncherTheme("trou", "Singularité", 0xFFFF9A4D.toInt()),
        LauncherTheme("abysse", "Abysse", 0xFF38F5C9.toInt()),
        LauncherTheme("lune", "Lune écarlate", 0xFFFF3D55.toInt()),
        LauncherTheme("grille", "Hologramme", 0xFF4DFCFF.toInt()),
        LauncherTheme("orage", "Orage", 0xFF8FB4FF.toInt()),
    )
    val vert = listOf(
        LauncherTheme("v1", "Réacteur toxique", 0xFFB6FF00.toInt()),
        LauncherTheme("v2", "Pluie de code", 0xFF00FF77.toInt()),
        LauncherTheme("v3", "Temple de jade", 0xFF7DFFC9.toInt()),
    )
    val bleu = listOf(
        LauncherTheme("b1", "Invocation", 0xFF128CFF.toInt()),
        LauncherTheme("b2", "Platine", 0xFF5FE4FF.toInt()),
        LauncherTheme("b3", "Astrolabe", 0xFF4DB8FF.toInt()),
    )

    fun list(style: LauncherStyle): List<LauncherTheme> = when (style) {
        LauncherStyle.NORMAL -> normal
        LauncherStyle.GACHA -> gacha
        LauncherStyle.VERT -> vert
        LauncherStyle.BLEU -> bleu
    }

    fun pick(style: LauncherStyle, index: Int): LauncherTheme {
        val values = list(style)
        return values[((index % values.size) + values.size) % values.size]
    }
}

/**
 * Préférences natives du lanceur. Les clés reprennent celles du localStorage de la
 * maquette (`style`, `world`, `theme`, `theme_g`, `theme_vert`, `theme_bleu`) pour que
 * la migration WebView -> natif soit directe.
 */
class LauncherStore(context: Context) {
    private val prefs: SharedPreferences =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    val filesDir = context.applicationContext.filesDir

    var style: String
        get() = prefs.getString(KEY_STYLE, "") ?: ""
        set(value) = prefs.edit().putString(KEY_STYLE, value).apply()

    var world: String
        get() = prefs.getString(KEY_WORLD, "") ?: ""
        set(value) = prefs.edit().putString(KEY_WORLD, value).apply()

    fun themeIndex(style: LauncherStyle): Int = when (style) {
        LauncherStyle.NORMAL -> prefs.getInt(KEY_THEME, 0)
        LauncherStyle.GACHA -> prefs.getInt(KEY_THEME_G, 0)
        LauncherStyle.VERT -> prefs.getInt(KEY_THEME_VERT, 0)
        LauncherStyle.BLEU -> prefs.getInt(KEY_THEME_BLEU, 0)
    }

    fun setThemeIndex(style: LauncherStyle, index: Int) {
        val count = LauncherThemes.list(style).size
        val safe = ((index % count) + count) % count
        val key = when (style) {
            LauncherStyle.NORMAL -> KEY_THEME
            LauncherStyle.GACHA -> KEY_THEME_G
            LauncherStyle.VERT -> KEY_THEME_VERT
            LauncherStyle.BLEU -> KEY_THEME_BLEU
        }
        prefs.edit().putInt(key, safe).apply()
    }

    fun activeStyle(): LauncherStyle = when {
        world == "vert" -> LauncherStyle.VERT
        world == "bleu" -> LauncherStyle.BLEU
        style == "g" -> LauncherStyle.GACHA
        else -> LauncherStyle.NORMAL
    }

    var sound: Boolean
        get() = prefs.getBoolean(KEY_SOUND, true)
        set(value) = prefs.edit().putBoolean(KEY_SOUND, value).apply()

    var musicOn: Boolean
        get() = prefs.getBoolean(KEY_MUSIC_ON, false)
        set(value) = prefs.edit().putBoolean(KEY_MUSIC_ON, value).apply()

    var migratedFromWebView: Boolean
        get() = prefs.getBoolean(KEY_MIGRATED, false)
        set(value) = prefs.edit().putBoolean(KEY_MIGRATED, value).apply()

    fun applyMigrationValues(values: Map<String, String?>) {
        values["style"]?.let { raw ->
            if (raw.isEmpty() || raw == "g") style = raw
        }
        values["world"]?.let { raw ->
            if (raw.isEmpty() || raw == "vert" || raw == "bleu") world = raw
        }
        values["theme"]?.toIntOrNull()?.let { setThemeIndex(LauncherStyle.NORMAL, it) }
        values["theme_g"]?.toIntOrNull()?.let { setThemeIndex(LauncherStyle.GACHA, it) }
        values["theme_vert"]?.toIntOrNull()?.let { setThemeIndex(LauncherStyle.VERT, it) }
        values["theme_bleu"]?.toIntOrNull()?.let { setThemeIndex(LauncherStyle.BLEU, it) }
        values["sound"]?.let { sound = it != "0" }
        values["music_on"]?.let { musicOn = it == "1" }
    }

    // --- Galerie, personnage et éditeur (repris tels quels de la WebView) ---

    private val mediaDir get() = java.io.File(filesDir, "launcher_media").apply { mkdirs() }

    var picsJson: String
        get() = readFile(java.io.File(mediaDir, "pics2.json"))
        set(value) = writeFile(java.io.File(mediaDir, "pics2.json"), value)

    var heroData: String
        get() = readFile(java.io.File(mediaDir, "hero.txt"))
        set(value) = writeFile(java.io.File(mediaDir, "hero.txt"), value)

    var fxJson: String
        get() = readFile(java.io.File(mediaDir, "fx.json"))
        set(value) = writeFile(java.io.File(mediaDir, "fx.json"), value)

    private fun readFile(file: java.io.File): String =
        if (file.isFile) runCatching { file.readText(Charsets.UTF_8) }.getOrDefault("") else ""

    private fun writeFile(file: java.io.File, value: String) {
        runCatching {
            if (value.isEmpty()) file.delete() else file.writeText(value, Charsets.UTF_8)
        }
    }

    companion object {
        const val PREFS_NAME = "rl_launcher_native"
        private const val KEY_STYLE = "style"
        private const val KEY_WORLD = "world"
        private const val KEY_THEME = "theme"
        private const val KEY_THEME_G = "theme_g"
        private const val KEY_THEME_VERT = "theme_vert"
        private const val KEY_THEME_BLEU = "theme_bleu"
        private const val KEY_SOUND = "sound"
        private const val KEY_MUSIC_ON = "music_on"
        private const val KEY_MIGRATED = "migrated_from_webview"
    }
}

/** Polices Saira embarquées (dérivées des woff2 de la maquette, licence OFL). */
class LauncherFonts(context: Context) {
    private val res = context.applicationContext.resources
    val light: Typeface = res.getFont(R.font.saira_light)
    val regular: Typeface = res.getFont(R.font.saira_regular)
    val medium: Typeface = res.getFont(R.font.saira_medium)
    val semibold: Typeface = res.getFont(R.font.saira_semibold)
    val bold: Typeface = res.getFont(R.font.saira_bold)
    val extrabold: Typeface = res.getFont(R.font.saira_extrabold)
    val black: Typeface = res.getFont(R.font.saira_black)
    val blackItalic: Typeface = res.getFont(R.font.saira_black_italic)
}
