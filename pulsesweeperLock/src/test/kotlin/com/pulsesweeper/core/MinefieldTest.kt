package com.pulsesweeper.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

class MinefieldTest {

    @Test
    fun firstRevealIsAlwaysSafeAndOpensAPocket() {
        repeat(200) { seed ->
            val field = Minefield(9, 9, 10, Random(seed))
            val res = field.reveal(40)
            assertEquals(-1, res.exploded)
            assertTrue(field.status == Minefield.Status.PLAYING || field.status == Minefield.Status.WON)
            assertEquals(0, field.adjacentMines(40))
            for (n in field.neighbors[40]) assertFalse(field.isMine(n))
            assertTrue(res.revealed.size >= 9)
        }
    }

    @Test
    fun placesExactMineCount() {
        val field = Minefield(30, 16, 99, Random(1))
        field.reveal(0)
        assertEquals(99, (0 until field.size).count { field.isMine(it) })
    }

    @Test
    fun revealDistancesStartAtZeroAndNeverDecrease() {
        val field = Minefield(16, 16, 40, Random(3))
        val res = field.reveal(field.index(8, 8))
        assertEquals(0, res.revealed.first().distance)
        assertTrue(res.revealed.zipWithNext().all { (a, b) -> b.distance >= a.distance })
    }

    @Test
    fun flagsToggleAndCount() {
        val field = Minefield(9, 9, 10, Random(5))
        field.reveal(40)
        val hidden = (0 until field.size).first { !field.isRevealed(it) }
        assertEquals(1, field.toggleFlag(hidden))
        assertEquals(1, field.flagCount)
        assertEquals(field.mineCount - 1, field.minesLeft)
        assertEquals(-1, field.toggleFlag(hidden))
        assertEquals(0, field.flagCount)
    }

    @Test
    fun flaggedTilesCannotBeRevealed() {
        val field = Minefield(9, 9, 10, Random(9))
        field.reveal(40)
        val hidden = (0 until field.size).first { !field.isRevealed(it) }
        field.toggleFlag(hidden)
        val res = field.reveal(hidden)
        assertTrue(res.revealed.isEmpty())
        assertEquals(-1, res.exploded)
    }

    @Test
    fun unsatisfiedChordReturnsHint() {
        val field = Minefield(9, 9, 10, Random(11))
        field.reveal(40)
        val number = (0 until field.size).firstOrNull { i ->
            field.isRevealed(i) && field.adjacentMines(i) > 0 && field.neighbors[i].any { !field.isRevealed(it) }
        } ?: return
        val res = field.chord(number)
        assertTrue(res.hint.isNotEmpty())
        assertEquals(-1, res.exploded)
    }

    @Test
    fun revealingEverySafeTileWinsAndAutoFlags() {
        val field = Minefield(9, 9, 10, Random(21))
        field.reveal(40)
        for (i in 0 until field.size) if (!field.isMine(i) && !field.isRevealed(i)) field.reveal(i)
        assertEquals(Minefield.Status.WON, field.status)
        assertEquals(field.mineCount, field.flagCount)
        assertTrue(field.isOver)
    }

    @Test
    fun hittingAMineLoses() {
        val field = Minefield(9, 9, 10, Random(33))
        field.reveal(40)
        val mine = (0 until field.size).first { field.isMine(it) }
        val res = field.reveal(mine)
        assertEquals(mine, res.exploded)
        assertEquals(Minefield.Status.LOST, field.status)
        assertEquals(mine, field.explodedIndex)
    }
}

class ScoreKeeperTest {

    @Test
    fun comboGrowsInsideWindowAndExpires() {
        val s = ScoreKeeper(1)
        s.reveal(1, 0f)
        s.reveal(1, 1f)
        val g = s.reveal(1, 2f)
        assertEquals(1.5f, g.combo, 0.0001f)
        assertTrue(g.comboUp)
        assertTrue(s.tick(10f))
        assertEquals(1f, s.combo, 0.0001f)
    }

    @Test
    fun pointsScaleWithMultiplierAndCombo() {
        val s = ScoreKeeper(3)
        assertEquals(300, s.reveal(10, 0f).points)
    }

    @Test
    fun timeBonusNeverNegative() {
        val s = ScoreKeeper(2)
        assertEquals(0, s.timeBonus(999f, 60))
        assertEquals(1000, s.timeBonus(10f, 60))
    }
}
