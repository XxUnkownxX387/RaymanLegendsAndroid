package com.raylegends.beta.ui

import android.content.Context
import android.content.SharedPreferences
import org.json.JSONObject
import java.io.File
import java.nio.charset.Charset

/**
 * Helper pour la migration inverse : lecture des données natives (SharedPreferences
 * `rl_launcher_native` + fichiers `launcher_media/{pics2.json,hero.txt,fx.json}`)
 * et injection unique dans le localStorage WebView via `getNativeState()`.
 *
 * Ne fait rien si :
 * - la migration native n'a jamais eu lieu (pas de flag `migrated_from_webview`)
 * - la restauration WebView a déjà été faite (flag `restored_from_native` dans localStorage)
 *
 * Cela évite d'écraser des réglages WebView plus récents à chaque lancement.
 */
object NativeLauncherData {

    private const val PREFS_NAME = "rl_launcher_native"
    private const val KEY_MIGRATED = "migrated_from_webview"
    private const val MEDIA_DIR = "launcher_media"
    private const val PICS_FILE = "pics2.json"
    private const val HERO_FILE = "hero.txt"
    private const val FX_FILE = "fx.json"

    fun read(context: Context): String? {
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        if (!prefs.getBoolean(KEY_MIGRATED, false)) {
            return null // Pas de période native initialisée -> rien à restaurer
        }
        val json = JSONObject()
        val values = JSONObject()
        prefs.getString("style", "").let { s -> if (s != null && s.isNotEmpty()) values.put("style", s) }
        prefs.getString("world", "").let { s -> if (s != null && s.isNotEmpty()) values.put("world", s) }
        prefs.getInt("theme", 0).let { if (it != 0) values.put("theme", it) }
        prefs.getInt("theme_g", 0).let { if (it != 0) values.put("theme_g", it) }
        prefs.getInt("theme_vert", 0).let { if (it != 0) values.put("theme_vert", it) }
        prefs.getInt("theme_bleu", 0).let { if (it != 0) values.put("theme_bleu", it) }
        prefs.getBoolean("sound", true).let { values.put("sound", if (it) "1" else "0") }
        prefs.getBoolean("music_on", false).let { values.put("music_on", if (it) "1" else "0") }
        json.put("values", values)

        val mediaDir = File(context.applicationContext.filesDir, MEDIA_DIR)
        File(mediaDir, PICS_FILE).let { if (it.isFile) json.put("pics", it.readText(Charset.forName("UTF-8"))) }
        File(mediaDir, HERO_FILE).let { if (it.isFile) json.put("hero", it.readText(Charset.forName("UTF-8"))) }
        File(mediaDir, FX_FILE).let { if (it.isFile) json.put("fx", it.readText(Charset.forName("UTF-8"))) }

        return json.toString()
    }
}