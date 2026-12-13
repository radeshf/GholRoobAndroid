package com.pulsesweeper.core

import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Arcade scoring on top of classic rules (identical to the web build):
 * - each safe tile = 10 pts x difficulty multiplier x combo
 * - acting again within [comboWindowSec] grows the combo from x1 to x5
 * - clearing the board adds a clear bonus and a par-time speed bonus.
 */
class ScoreKeeper(
    private val multiplier: Int,
    private val comboWindowSec: Float = COMBO_WINDOW_SEC,
) {
    data class Gain(val points: Int, val combo: Float, val comboUp: Boolean)

    var score: Int = 0
        private set
    var tilePoints: Int = 0
        private set
    var combo: Float = 1f
        private set
    var bestCombo: Float = 1f
        private set
    var streak: Int = 0
        private set
    private var lastAction = -1000f

    fun reveal(count: Int, now: Float): Gain {
        if (now - lastAction > comboWindowSec) streak = 0
        streak++
        lastAction = now
        val next = min(MAX_COMBO, 1f + ((streak - 1) / 2) * 0.5f)
        val up = next > combo
        combo = next
        bestCombo = max(bestCombo, next)
        val points = (count * BASE_POINTS * multiplier * next).roundToInt()
        score += points
        tilePoints += points
        return Gain(points, next, up)
    }

    /** Remaining fraction (1..0) of the combo window, for the HUD bar. */
    fun comboRemaining(now: Float): Float =
        if (streak == 0) 0f else (1f - (now - lastAction) / comboWindowSec).coerceIn(0f, 1f)

    /** @return true when the combo just expired. */
    fun tick(now: Float): Boolean {
        if (streak > 0 && now - lastAction > comboWindowSec) {
            streak = 0
            combo = 1f
            return true
        }
        return false
    }

    fun winBonus(): Int = 500 * multiplier

    fun timeBonus(elapsedSec: Float, parSec: Int): Int =
        max(0, ((parSec - elapsedSec) * 10f * multiplier).roundToInt())

    fun addBonus(points: Int) {
        score += points
    }

    /** Bonus for completing one 8x8 section in infinite mode. */
    fun sectionBonus(): Int = SECTION_BONUS * multiplier

    /** Restores a saved run (infinite mode). The combo itself always restarts at x1. */
    fun restore(score: Int, tilePoints: Int, bestCombo: Float) {
        this.score = score
        this.tilePoints = tilePoints
        this.bestCombo = max(1f, bestCombo)
    }

    companion object {
        const val BASE_POINTS = 10
        const val SECTION_BONUS = 150
        const val MAX_COMBO = 5f
        const val COMBO_WINDOW_SEC = 3f

        fun formatCombo(c: Float): String =
            if (c % 1f == 0f) c.toInt().toString() else String.format(java.util.Locale.US, "%.1f", c)
    }
}
