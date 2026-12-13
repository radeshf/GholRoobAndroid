package com.pulsesweeper.i18n

/** UI language of the game. Texts are drawn on a canvas, so the library ships its own string table. */
enum class Language(val tag: String) {
    /** Use the player's saved choice, otherwise the device language (Persian devices get [FA], others [EN]). */
    AUTO("auto"),
    EN("en"),
    FA("fa");

    companion object {
        @JvmStatic
        fun fromTag(tag: String?): Language? = values().firstOrNull { it.tag == tag }
    }
}
