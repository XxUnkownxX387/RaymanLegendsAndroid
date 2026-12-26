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

    private companion object {
        const val PREFS_NAME = "rl_ui_settings"
        const val KEY_KEEP_SCREEN_ON = "keep_screen_on"
        const val KEY_ANIMATIONS = "interface_animations"
    }
}
