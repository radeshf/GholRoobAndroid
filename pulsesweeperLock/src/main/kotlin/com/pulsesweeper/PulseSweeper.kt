package com.pulsesweeper

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.os.Bundle
import com.pulsesweeper.core.Difficulty
import com.pulsesweeper.data.HighScoreStore
import com.pulsesweeper.data.InfiniteStore
import com.pulsesweeper.i18n.Language
import com.pulsesweeper.ui.PulseSweeperActivity
import com.pulsesweeper.ui.PulseSweeperView

/**
 * Public entry point of the Pulse Sweeper library.
 *
 * ```
 * // Full-screen, zero setup:
 * PulseSweeper.launch(context, PulseSweeperConfig(playerName = "Alex"))
 *
 * // Persian UI, or let the device / the player's in-game toggle decide (default):
 * PulseSweeper.launch(context, PulseSweeperConfig(language = Language.FA))
 *
 * // Embedded anywhere (XML, Fragment, Compose AndroidView):
 * val view = PulseSweeper.createView(context)
 * ```
 */
object PulseSweeper {

    /** Optional global listener used by [PulseSweeperActivity]. Clear it when your host screen is destroyed. */
    @JvmStatic
    var listener: PulseSweeperListener? = null

    /** Opens the full-screen game activity. */
    @JvmStatic
    @JvmOverloads
    fun launch(context: Context, config: PulseSweeperConfig = PulseSweeperConfig()) {
        val intent = Intent(context, PulseSweeperActivity::class.java)
            .putExtra(PulseSweeperActivity.EXTRA_CONFIG, config.toBundle())
        if (context !is Activity) intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        context.startActivity(intent)
    }

    /** Creates an embeddable, self-contained game view (menus, HUD, pause, game over, high scores). */
    @JvmStatic
    @JvmOverloads
    fun createView(context: Context, config: PulseSweeperConfig = PulseSweeperConfig()): PulseSweeperView =
        PulseSweeperView(context).also { it.config = config }

    /** Access to the local, offline high-score table. */
    @JvmStatic
    fun highScores(context: Context): HighScoreStore = HighScoreStore(context)

    /** True when an unfinished Infinite-mode map is saved and can be continued. */
    @JvmStatic
    fun hasInfiniteProgress(context: Context): Boolean = InfiniteStore(context).hasSave()

    /** Deletes the saved Infinite-mode map (the player starts a fresh one next time). */
    @JvmStatic
    fun clearInfiniteProgress(context: Context) = InfiniteStore(context).clear()
}

/** Host-app configuration. Everything is optional. */
data class PulseSweeperConfig(
    val playerName: String = "PLAYER",
    val startDifficulty: Difficulty = Difficulty.EASY,
    val soundEnabled: Boolean = true,
    val hapticsEnabled: Boolean = true,
    /** Shows an EXIT button on the start screen (calls [PulseSweeperListener.onExit] / finishes the activity). */
    val showExitButton: Boolean = true,
    val keepScreenOn: Boolean = true,
    /**
     * UI language. [Language.AUTO] (default) uses the player's saved choice, otherwise the device language
     * (Persian devices get Persian, everything else English). Forcing [Language.EN] / [Language.FA] overrides both.
     */
    val language: Language = Language.AUTO,
    /** Shows the EN / فارسی switch on the start screen. */
    val showLanguageButton: Boolean = true,
    /**
     * Infinite mode rule for a new map. true (default): hitting a mine only locks that 8x8 section and the
     * run continues. false: hitting a mine ends the run. Saved maps keep the rule they started with.
     */
    val lockSectionOnMine: Boolean = true,
) {
    fun toBundle(): Bundle = Bundle().apply {
        putString(KEY_NAME, playerName)
        putString(KEY_DIFFICULTY, startDifficulty.name)
        putBoolean(KEY_SOUND, soundEnabled)
        putBoolean(KEY_HAPTICS, hapticsEnabled)
        putBoolean(KEY_EXIT, showExitButton)
        putBoolean(KEY_SCREEN_ON, keepScreenOn)
        putString(KEY_LANGUAGE, language.tag)
        putBoolean(KEY_LANGUAGE_BUTTON, showLanguageButton)
        putBoolean(KEY_LOCK_ON_MINE, lockSectionOnMine)
    }

    companion object {
        private const val KEY_NAME = "player_name"
        private const val KEY_DIFFICULTY = "difficulty"
        private const val KEY_SOUND = "sound"
        private const val KEY_HAPTICS = "haptics"
        private const val KEY_EXIT = "show_exit"
        private const val KEY_SCREEN_ON = "screen_on"
        private const val KEY_LANGUAGE = "language"
        private const val KEY_LANGUAGE_BUTTON = "show_language_button"
        private const val KEY_LOCK_ON_MINE = "lock_on_mine"

        @JvmStatic
        fun fromBundle(bundle: Bundle?): PulseSweeperConfig {
            if (bundle == null) return PulseSweeperConfig()
            val difficulty = bundle.getString(KEY_DIFFICULTY)
                ?.let { name -> Difficulty.values().firstOrNull { it.name == name } }
                ?: Difficulty.EASY
            return PulseSweeperConfig(
                playerName = bundle.getString(KEY_NAME) ?: "PLAYER",
                startDifficulty = difficulty,
                soundEnabled = bundle.getBoolean(KEY_SOUND, true),
                hapticsEnabled = bundle.getBoolean(KEY_HAPTICS, true),
                showExitButton = bundle.getBoolean(KEY_EXIT, true),
                keepScreenOn = bundle.getBoolean(KEY_SCREEN_ON, true),
                language = Language.fromTag(bundle.getString(KEY_LANGUAGE)) ?: Language.AUTO,
                showLanguageButton = bundle.getBoolean(KEY_LANGUAGE_BUTTON, true),
                lockSectionOnMine = bundle.getBoolean(KEY_LOCK_ON_MINE, true),
            )
        }
    }
}

/** Callbacks for the host app (analytics, rewards, navigation). All methods are optional. */
interface PulseSweeperListener {
    fun onGameStarted(difficulty: Difficulty) {}

    /** Infinite mode started; [resumed] is true when a saved map was continued. */
    fun onInfiniteStarted(resumed: Boolean) {}

    /** The player completed an 8x8 section in Infinite mode ([totalSections] so far in this run). */
    fun onSectionCleared(totalSections: Int) {}

    /** A mine locked an 8x8 section (only when [PulseSweeperConfig.lockSectionOnMine] is on). */
    fun onSectionLocked(totalLocked: Int) {}

    fun onGameFinished(result: GameResult) {}
    fun onExit() {}
}

data class GameResult(
    /** The chosen preset; in Infinite mode this is [Difficulty.HARD] as a placeholder, check [infinite]. */
    val difficulty: Difficulty,
    val won: Boolean,
    val score: Int,
    val timeSec: Float,
    val tilePoints: Int,
    val winBonus: Int,
    val timeBonus: Int,
    val bestCombo: Float,
    val revealed: Int,
    /** Safe tiles on the board; in Infinite mode (no fixed board) this simply equals [revealed]. */
    val totalSafe: Int,
    /** 1-based rank in the local high-score table, or -1 when it did not place. */
    val highScoreRank: Int = -1,
    /** True for an Infinite-mode run. It ends only by hitting a mine, so [won] is always false then. */
    val infinite: Boolean = false,
    /** Completed 8x8 sections (Infinite mode only). */
    val sectionsCleared: Int = 0,
    /** Points earned from section bonuses (Infinite mode only). */
    val sectionBonus: Int = 0,
)
