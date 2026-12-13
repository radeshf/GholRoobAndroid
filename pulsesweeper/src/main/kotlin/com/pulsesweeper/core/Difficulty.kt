package com.pulsesweeper.core

/** Board presets. Boards are transposed automatically to fit portrait / landscape screens. */
enum class Difficulty(
    val label: String,
    val cols: Int,
    val rows: Int,
    val mines: Int,
    /** Score multiplier. */
    val multiplier: Int,
    /** Seconds under which the speed bonus is awarded. */
    val parTimeSec: Int,
    val tagline: String,
) {
    EASY("Easy", 9, 9, 10, 1, 60, "Warm-up ping"),
    MEDIUM("Medium", 16, 16, 40, 2, 200, "Deep sweep"),
    HARD("Hard", 30, 16, 99, 3, 480, "Full minefield");

    fun next(): Difficulty = values()[(ordinal + 1) % values().size]
    fun previous(): Difficulty = values()[(ordinal + values().size - 1) % values().size]
}
