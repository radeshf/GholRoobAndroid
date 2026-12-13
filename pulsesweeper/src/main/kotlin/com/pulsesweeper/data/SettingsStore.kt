package com.pulsesweeper.data

import android.content.Context
import com.pulsesweeper.i18n.Language

/** Tiny SharedPreferences wrapper for the player's in-game choices. */
internal class SettingsStore(context: Context) {

    private val prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    /** The language the player picked with the in-game toggle, or null when they never did. */
    var language: Language?
        get() = Language.fromTag(prefs.getString(KEY_LANGUAGE, null))?.takeIf { it != Language.AUTO }
        set(value) {
            val editor = prefs.edit()
            if (value == null || value == Language.AUTO) editor.remove(KEY_LANGUAGE) else editor.putString(KEY_LANGUAGE, value.tag)
            editor.apply()
        }

    var sound: Boolean?
        get() = if (prefs.contains(KEY_SOUND)) prefs.getBoolean(KEY_SOUND, true) else null
        set(value) {
            val editor = prefs.edit()
            if (value == null) editor.remove(KEY_SOUND) else editor.putBoolean(KEY_SOUND, value)
            editor.apply()
        }
    private companion object {
        const val PREFS = "pulsesweeper_settings"
        const val KEY_LANGUAGE = "language"
        const val KEY_SOUND = "sound"
    }
}
