package com.raylegends.beta

import android.content.Context

/**
 * Réglages réellement implémentés par le menu.
 *
 * Les futurs réglages graphiques, audio et de commandes viendront s'ajouter ici sans
 * changer la structure de l'écran de paramètres.
 */
class SettingsStore(context: Context) {

    private val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    var keepScreenOn: Boolean
        get() = prefs.getBoolean(KEY_KEEP_SCREEN_ON, true)
        set(value) = prefs.edit().putBoolean(KEY_KEEP_SCREEN_ON, value).apply()

    var animations: Boolean
        get() = prefs.getBoolean(KEY_ANIMATIONS, true)
        set(value) = prefs.edit().putBoolean(KEY_ANIMATIONS, value).apply()

    var audioExport: Boolean
        get() = prefs.getBoolean(KEY_AUDIO_EXPORT, false)
        set(value) = prefs.edit().putBoolean(KEY_AUDIO_EXPORT, value).apply()

    var waitDiag: Boolean
        get() = prefs.getBoolean(KEY_WAIT_DIAG, false)
        set(value) = prefs.edit().putBoolean(KEY_WAIT_DIAG, value).apply()

    private companion object {
        const val PREFS_NAME = "rl_ui_settings"
        const val KEY_KEEP_SCREEN_ON = "keep_screen_on"
        const val KEY_ANIMATIONS = "interface_animations"
        const val KEY_AUDIO_EXPORT = "audio_export"
        const val KEY_WAIT_DIAG = "wait_diag"
    }
}
