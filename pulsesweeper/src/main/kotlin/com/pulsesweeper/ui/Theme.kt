package com.pulsesweeper.ui

/** Neon-sonar palette shared with the web build. */
internal object Theme {
    val BG_TOP = 0xFF151036.toInt()
    val BG_BOTTOM = 0xFF07051A.toInt()
    val PANEL = 0xF2140F38.toInt()
    val PANEL_STROKE = 0x66A78BFA
    val SCRIM = 0xB307051A.toInt()

    val TILE_TOP = 0xFF5A46D6.toInt()
    val TILE_BOTTOM = 0xFF3A2A9C.toInt()
    val TILE_SIDE = 0xFF1C1450.toInt()
    val TILE_HOVER_TOP = 0xFF7462F2.toInt()
    val TILE_HOVER_BOTTOM = 0xFF4A38C0.toInt()
    val BOARD = 0xE009071C.toInt()

    val CYAN = 0xFF67E8F9.toInt()
    val VIOLET = 0xFFA78BFA.toInt()
    val PINK = 0xFFF472B6.toInt()
    val AMBER = 0xFFFDE68A.toInt()
    val TEAL = 0xFF5EEAD4.toInt()
    val ROSE = 0xFFFB7185.toInt()
    val TEXT = 0xFFEDE9FE.toInt()
    val TEXT_DIM = 0xFF9C94C9.toInt()

    val UNZOOM_COMPLETED_COLOR = 0xFF050312.toInt()
    

    val NUMBER_COLORS = intArrayOf(
        0xFFFFFFFF.toInt(),
        0xFF38BDF8.toInt(),
        0xFF4ADE80.toInt(),
        0xFFF472B6.toInt(),
        0xFFA78BFA.toInt(),
        0xFFFB923C.toInt(),
        0xFF2DD4BF.toInt(),
        0xFFFACC15.toInt(),
        0xFFF8FAFC.toInt(),
    )

    val DIFFICULTY_COLORS = intArrayOf(0xFF22D3EE.toInt(), 0xFFA78BFA.toInt(), 0xFFF472B6.toInt())
    val CONFETTI = intArrayOf(0xFF22D3EE.toInt(), VIOLET, PINK, 0xFFFACC15.toInt(), 0xFF4ADE80.toInt(), 0xFFFB923C.toInt())
    val FIRE = intArrayOf(0xFFFFF7ED.toInt(), 0xFFFDE68A.toInt(), 0xFFFB923C.toInt(), 0xFFF97316.toInt(), 0xFFEF4444.toInt(), PINK)
    val DEBRIS = intArrayOf(0xFF6D5BF0.toInt(), 0xFF4C3BB8.toInt(), 0xFF8B7CF6.toInt(), 0xFF3B2A9E.toInt(), 0xFFA5B4FC.toInt())
}
