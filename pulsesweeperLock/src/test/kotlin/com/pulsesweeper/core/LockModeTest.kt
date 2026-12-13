package com.pulsesweeper.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream

class LockModeTest {

    private fun started(seed: Long, lock: Boolean): InfiniteField {
        val f = InfiniteField(seed, InfiniteField.DEFAULT_DENSITY, lock)
        f.reveal(0, 0)
        return f
    }

    /** First mine at least [minDist] tiles away from the start, so it sits in some other section. */
    private fun farMine(f: InfiniteField, minDist: Int = 10): Pair<Int, Int> {
        for (r in minDist..80) for (x in -r..r) for (y in -r..r) {
            if ((Math.abs(x) == r || Math.abs(y) == r) && f.isMine(x, y) && !f.isRevealed(x, y)) return x to y
        }
        error("no mine")
    }

    private fun roundTrip(f: InfiniteField): InfiniteField {
        val bytes = ByteArrayOutputStream().also { DataOutputStream(it).use { o -> f.writeTo(o) } }.toByteArray()
        return InfiniteField.readFrom(DataInputStream(ByteArrayInputStream(bytes)))
    }

    @Test
    fun defaultRuleStillEndsTheRun() {
        val f = started(1, lock = false)
        val (mx, my) = farMine(f)
        val r = f.reveal(mx, my)
        assertTrue(r.exploded)
        assertNull(r.locked)
        assertEquals(InfiniteField.Status.LOST, f.status)
        assertEquals(0, f.lockedSections)
    }

    @Test
    fun mineLocksOnlyItsSectionAndTheRunContinues() {
        val f = started(1, lock = true)
        val (mx, my) = farMine(f)
        val r = f.reveal(mx, my)
        assertTrue(r.exploded)
        assertEquals(InfiniteField.SectionRef(mx shr 3, my shr 3), r.locked)
        assertEquals(InfiniteField.Status.PLAYING, f.status)
        assertFalse(f.isOver)
        assertEquals(1, f.lockedSections)
        assertTrue(f.isSectionLocked(mx shr 3, my shr 3))
        assertEquals(InfiniteField.SectionStatus.LOCKED, f.sectionStatus(mx shr 3, my shr 3))
        // every mine of that section was flagged for the player
        for (ly in 0 until 8) for (lx in 0 until 8) {
            val x = (mx shr 3) * 8 + lx
            val y = (my shr 3) * 8 + ly
            if (f.isMine(x, y)) assertTrue(f.isFlagged(x, y))
        }
        // the rest of the world still plays
        assertFalse(f.reveal(0, 1).exploded)
    }

    @Test
    fun lockedSectionIsFrozen() {
        val f = started(2, lock = true)
        val (mx, my) = farMine(f)
        f.reveal(mx, my)
        val sx = mx shr 3
        val sy = my shr 3
        val flagsBefore = f.flagCount
        val revealedBefore = f.revealedCount
        for (ly in 0 until 8) for (lx in 0 until 8) {
            val x = sx * 8 + lx
            val y = sy * 8 + ly
            assertTrue(f.reveal(x, y) === InfiniteField.ActionResult.NONE)
            assertEquals(0, f.toggleFlag(x, y))
            assertTrue(f.chord(x, y) === InfiniteField.ActionResult.NONE)
        }
        assertEquals(flagsBefore, f.flagCount)
        assertEquals(revealedBefore, f.revealedCount)
        assertFalse(f.isSectionComplete(sx, sy))
    }

    @Test
    fun floodFillNeverEntersALockedSection() {
        for (seed in 0L until 30L) {
            val f = started(seed, lock = true)
            val (mx, my) = farMine(f, 12)
            f.reveal(mx, my)
            val lockedKey = (mx shr 3) to (my shr 3)
            // open lots of tiles around it
            for (x in -60..60) for (y in -60..60) {
                if (!f.isMine(x, y) && !f.isRevealed(x, y)) {
                    val r = f.reveal(x, y)
                    for (h in r.revealed) assertTrue((h.x shr 3) to (h.y shr 3) != lockedKey)
                }
            }
        }
    }

    @Test
    fun sectionStatusCoversAllCases() {
        val f = started(5, lock = true)
        assertEquals(InfiniteField.SectionStatus.UNTOUCHED, f.sectionStatus(500, 500))
        assertEquals(InfiniteField.SectionStatus.IN_PROGRESS, f.sectionStatus(0, 0))
        // finish section (0,0)
        for (y in 0 until 8) for (x in 0 until 8) if (!f.isMine(x, y) && !f.isRevealed(x, y)) f.reveal(x, y)
        assertEquals(InfiniteField.SectionStatus.COMPLETE, f.sectionStatus(0, 0))
    }

    @Test
    fun lockedStateSurvivesSaveAndLoad() {
        val f = started(7, lock = true)
        val (mx, my) = farMine(f)
        f.reveal(mx, my)
        val g = roundTrip(f)
        assertTrue(g.lockOnMine)
        assertEquals(1, g.lockedSections)
        assertTrue(g.isSectionLocked(mx shr 3, my shr 3))
        assertEquals(f.flagCount, g.flagCount)
        assertEquals(InfiniteField.Status.PLAYING, g.status)
    }

    /** Hand-written bytes in the ORIGINAL (version 1) layout: old saves must keep loading. */
    @Test
    fun versionOneSavesStillLoad() {
        val bytes = ByteArrayOutputStream()
        DataOutputStream(bytes).use { o ->
            o.writeInt(0x50534946); o.writeInt(1)
            o.writeLong(42L); o.writeFloat(0.17f)
            o.writeByte(1)                       // PLAYING
            o.writeBoolean(true); o.writeInt(0); o.writeInt(0)
            o.writeLong(9); o.writeInt(0); o.writeInt(0)
            o.writeBoolean(false); o.writeInt(0); o.writeInt(0)
            o.writeInt(1)                        // one section
            o.writeLong(InfiniteField.sectionKey(0, 0))
            o.writeLong(0x0000_0007_0707L.shl(0)); o.writeLong(0L)
            o.writeBoolean(false)
        }
        val f = InfiniteField.readFrom(DataInputStream(ByteArrayInputStream(bytes.toByteArray())))
        assertEquals(42L, f.seed)
        assertFalse(f.lockOnMine)
        assertEquals(0, f.lockedSections)
        assertEquals(InfiniteField.Status.PLAYING, f.status)
        assertNotNull(f.sectionStatus(0, 0))
        assertTrue(f.isRevealed(0, 0))
    }
}
