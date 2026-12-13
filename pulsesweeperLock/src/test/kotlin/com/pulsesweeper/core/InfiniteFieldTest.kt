package com.pulsesweeper.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.IOException

class InfiniteFieldTest {

    private fun roundTrip(f: InfiniteField): InfiniteField {
        val bytes = ByteArrayOutputStream().also { DataOutputStream(it).use { o -> f.writeTo(o) } }.toByteArray()
        return InfiniteField.readFrom(DataInputStream(ByteArrayInputStream(bytes)))
    }

    @Test
    fun minesAreDeterministicPerSeed() {
        val a = InfiniteField(42)
        val b = InfiniteField(42)
        val c = InfiniteField(43)
        var diff = 0
        for (x in -40..40) for (y in -40..40) {
            assertEquals(a.isMine(x, y), b.isMine(x, y))
            if (a.isMine(x, y) != c.isMine(x, y)) diff++
        }
        assertTrue("different seeds should give different maps", diff > 500)
    }

    @Test
    fun densityIsRoughlyRequested() {
        val f = InfiniteField(7, 0.17f)
        var mines = 0
        var total = 0
        for (x in -150..149) for (y in -150..149) {
            total++
            if (f.isMine(x, y)) mines++
        }
        val ratio = mines.toDouble() / total
        assertEquals(0.17, ratio, 0.01)
    }

    @Test
    fun adjacencyMatchesBruteForceAcrossSectionBordersAndNegatives() {
        val f = InfiniteField(99)
        for (x in -20..20) for (y in -20..20) {
            var n = 0
            for (dx in -1..1) for (dy in -1..1) if ((dx != 0 || dy != 0) && f.isMine(x + dx, y + dy)) n++
            assertEquals("($x,$y)", n, f.adjacentMines(x, y))
        }
    }

    @Test
    fun firstRevealIsSafeOpensAPocketAnywhere() {
        val spots = listOf(0 to 0, -1 to -1, 7 to 8, -123 to 456, 100000 to -100000)
        for (seed in 0L until 60L) for ((x, y) in spots) {
            val f = InfiniteField(seed)
            val r = f.reveal(x, y)
            assertFalse(r.exploded)
            assertEquals(InfiniteField.Status.PLAYING, f.status)
            assertEquals(0, f.adjacentMines(x, y))
            for (dx in -1..1) for (dy in -1..1) assertFalse(f.isMine(x + dx, y + dy))
            assertTrue(r.revealed.size >= 9)
            assertEquals(0, r.revealed.first().distance)
            assertTrue(r.revealed.zipWithNext().all { (a, b) -> b.distance >= a.distance })
        }
    }

    @Test
    fun floodFillNeverExceedsCapAndFlagsTruncation() {
        // 5% density percolates: a single reveal would run away without the cap.
        val f = InfiniteField(5, 0.05f)
        val r = f.reveal(0, 0)
        assertTrue(r.revealed.size <= InfiniteField.FLOOD_CAP)
        assertTrue(r.truncated)
        assertEquals(r.revealed.size.toLong(), f.revealedCount)
    }

    @Test
    fun hittingAMineLosesAndFreezesTheBoard() {
        val f = InfiniteField(11)
        f.reveal(0, 0)
        var mx = 0
        var my = 0
        loop@ for (x in -30..30) for (y in -30..30) if (f.isMine(x, y)) { mx = x; my = y; break@loop }
        val r = f.reveal(mx, my)
        assertTrue(r.exploded)
        assertEquals(mx, r.explodedX)
        assertEquals(my, r.explodedY)
        assertEquals(InfiniteField.Status.LOST, f.status)
        assertTrue(f.hasExploded)
        assertEquals(0, f.toggleFlag(mx + 1, my))
        assertTrue(f.reveal(mx + 2, my) === InfiniteField.ActionResult.NONE)
    }

    @Test
    fun flagsToggleBlockRevealAndAreCounted() {
        val f = InfiniteField(3)
        f.reveal(0, 0)
        val (hx, hy) = firstHidden(f)
        assertEquals(1, f.toggleFlag(hx, hy))
        assertEquals(1, f.flagCount)
        assertTrue(f.isFlagged(hx, hy))
        assertTrue(f.reveal(hx, hy).revealed.isEmpty())
        assertEquals(-1, f.toggleFlag(hx, hy))
        assertEquals(0, f.flagCount)
        assertEquals(0, f.toggleFlag(0, 0)) // revealed
    }

    @Test
    fun unsatisfiedChordHintsAndSatisfiedChordOpensNeighbours() {
        var ran = 0
        for (seed in 0L until 30L) {
            val f = InfiniteField(seed)
            f.reveal(0, 0)
            var number: Pair<Int, Int>? = null
            loop@ for (x in -12..12) for (y in -12..12) {
                if (f.isRevealed(x, y) && f.adjacentMines(x, y) > 0 && hasHiddenNeighbour(f, x, y)) { number = x to y; break@loop }
            }
            val (nx, ny) = number ?: continue
            val hint = f.chord(nx, ny)
            assertTrue(hint.hint.isNotEmpty())
            assertFalse(hint.exploded)
            // Flag exactly the neighbouring mines, then the chord must open the rest.
            for (dx in -1..1) for (dy in -1..1) if ((dx != 0 || dy != 0) && f.isMine(nx + dx, ny + dy)) f.toggleFlag(nx + dx, ny + dy)
            val ok = f.chord(nx, ny)
            assertFalse(ok.exploded)
            assertTrue(ok.hint.isEmpty())
            for (dx in -1..1) for (dy in -1..1) if (!f.isMine(nx + dx, ny + dy)) assertTrue(f.isRevealed(nx + dx, ny + dy))
            ran++
        }
        assertTrue("scenario must actually run", ran >= 10)
    }

    @Test
    fun chordWithAWrongFlagExplodes() {
        var ran = 0
        for (seed in 0L until 40L) {
            val f = InfiniteField(seed)
            f.reveal(0, 0)
            loop@ for (x in -12..12) for (y in -12..12) {
                if (!f.isRevealed(x, y) || f.adjacentMines(x, y) == 0) continue
                val around = (-1..1).flatMap { dx -> (-1..1).map { dy -> (x + dx) to (y + dy) } }.filter { (a, b) -> a != x || b != y }
                val mines = around.filter { (a, b) -> f.isMine(a, b) }
                val safeHidden = around.filter { (a, b) -> !f.isMine(a, b) && !f.isRevealed(a, b) }
                if (safeHidden.isEmpty() || mines.isEmpty()) continue
                // Flag all mines but one, plus one safe tile: the count matches but one flag is wrong.
                for (m in mines.drop(1)) f.toggleFlag(m.first, m.second)
                f.toggleFlag(safeHidden[0].first, safeHidden[0].second)
                val r = f.chord(x, y)
                assertTrue(r.exploded)
                assertEquals(InfiniteField.Status.LOST, f.status)
                ran++
                break@loop
            }
        }
        assertTrue("scenario must actually run", ran >= 10)
    }

    @Test
    fun completingASectionFlagsItsMinesLocksItAndIsReportedOnce() {
        val f = InfiniteField(8)
        f.reveal(0, 0)
        val completed = ArrayList<InfiniteField.SectionRef>()
        // Reveal every safe tile of section (0, 0), whatever floods along the way.
        for (y in 0 until 8) for (x in 0 until 8) {
            if (!f.isMine(x, y) && !f.isRevealed(x, y)) completed += f.reveal(x, y).completed
        }
        // The first reveal may already have completed it as well.
        val first = f.isSectionComplete(0, 0)
        assertTrue(first)
        assertTrue(f.completedSections >= 1)
        for (y in 0 until 8) for (x in 0 until 8) {
            if (f.isMine(x, y)) {
                assertTrue("mine ($x,$y) auto-flagged", f.isFlagged(x, y))
                assertEquals("flags are locked", 0, f.toggleFlag(x, y))
            } else {
                assertTrue(f.isRevealed(x, y))
            }
        }
        assertTrue(completed.count { it == InfiniteField.SectionRef(0, 0) } <= 1)
    }

    @Test
    fun completionIsDetectedInNegativeSectionsAndCountedExactlyOnce() {
        val f = InfiniteField(1234)
        f.reveal(-3, -3)
        val reported = HashSet<InfiniteField.SectionRef>()
        var duplicates = 0
        for (sy in -2..1) for (sx in -2..1) {
            for (ly in 0 until 8) for (lx in 0 until 8) {
                val x = sx * 8 + lx
                val y = sy * 8 + ly
                if (!f.isMine(x, y) && !f.isRevealed(x, y) && !f.isFlagged(x, y)) {
                    for (c in f.reveal(x, y).completed) if (!reported.add(c)) duplicates++
                }
            }
        }
        assertEquals(0, duplicates)
        assertTrue(reported.isNotEmpty())
        for (s in reported) assertTrue(f.isSectionComplete(s.sx, s.sy))
        var complete = 0
        for (sy in -2..1) for (sx in -2..1) if (f.isSectionComplete(sx, sy)) complete++
        assertTrue(complete >= reported.size)
        assertTrue(f.completedSections >= complete)
    }

    @Test
    fun aWrongFlagOnASafeTileKeepsASectionIncomplete() {
        val f = InfiniteField(8)
        f.reveal(0, 0)
        var target: Pair<Int, Int>? = null
        loop@ for (y in 0 until 8) for (x in 0 until 8) if (!f.isMine(x, y) && !f.isRevealed(x, y)) { target = x to y; break@loop }
        val (tx, ty) = target ?: return
        f.toggleFlag(tx, ty)
        for (y in 0 until 8) for (x in 0 until 8) if (!f.isMine(x, y) && !f.isRevealed(x, y) && !f.isFlagged(x, y)) f.reveal(x, y)
        assertFalse(f.isSectionComplete(0, 0))
        f.toggleFlag(tx, ty)
        f.reveal(tx, ty)
        assertTrue(f.isSectionComplete(0, 0))
    }

    @Test
    fun saveAndLoadRestoresEverything() {
        val f = InfiniteField(2024)
        f.reveal(5, -9)
        for (x in -20..20) for (y in -20..20) if (!f.isMine(x, y) && !f.isRevealed(x, y) && (x * 7 + y * 3) % 5 == 0) f.reveal(x, y)
        val (hx, hy) = firstHidden(f)
        f.toggleFlag(hx, hy)
        val g = roundTrip(f)
        assertEquals(f.seed, g.seed)
        assertEquals(f.status, g.status)
        assertEquals(f.revealedCount, g.revealedCount)
        assertEquals(f.flagCount, g.flagCount)
        assertEquals(f.completedSections, g.completedSections)
        assertEquals(f.safeX, g.safeX)
        assertEquals(f.safeY, g.safeY)
        for (x in -40..40) for (y in -40..40) {
            assertEquals(f.isRevealed(x, y), g.isRevealed(x, y))
            assertEquals(f.isFlagged(x, y), g.isFlagged(x, y))
            assertEquals(f.isMine(x, y), g.isMine(x, y))
        }
        // The loaded map keeps playing exactly like the original.
        val a = f.reveal(hx + 3, hy + 3)
        val b = g.reveal(hx + 3, hy + 3)
        assertEquals(a.revealed.size, b.revealed.size)
        assertEquals(a.exploded, b.exploded)
    }

    @Test
    fun corruptOrForeignDataIsRejected() {
        val junk = byteArrayOf(1, 2, 3, 4, 5, 6, 7, 8)
        try {
            InfiniteField.readFrom(DataInputStream(ByteArrayInputStream(junk)))
            org.junit.Assert.fail("expected IOException")
        } catch (e: IOException) {
        }
        val f = InfiniteField(1)
        f.reveal(0, 0)
        val bytes = ByteArrayOutputStream().also { DataOutputStream(it).use { o -> f.writeTo(o) } }.toByteArray()
        try {
            InfiniteField.readFrom(DataInputStream(ByteArrayInputStream(bytes.copyOf(bytes.size - 5))))
            org.junit.Assert.fail("expected IOException for truncated data")
        } catch (e: IOException) {
        }
    }

    @Test
    fun sectionKeyRoundTripsIncludingNegatives() {
        for (sx in listOf(0, 1, -1, 123456, -123456, 1 shl 27, -(1 shl 27))) for (sy in listOf(0, 7, -7, 99999, -99999)) {
            val k = InfiniteField.sectionKey(sx, sy)
            assertEquals(sx, InfiniteField.keyX(k))
            assertEquals(sy, InfiniteField.keyY(k))
        }
        assertNotEquals(InfiniteField.sectionKey(1, 2), InfiniteField.sectionKey(2, 1))
    }

    @Test
    fun farAwayCoordinatesWork() {
        val f = InfiniteField(77)
        val x = 100_000_000
        val y = -100_000_000
        assertFalse(f.reveal(x, y).exploded)
        assertTrue(f.isRevealed(x, y))
        assertNull(f.section(0, 0))
    }

    @Test
    fun longObjectMapGrowsAndClears() {
        val m = LongObjectMap<String>(4)
        for (i in -2000L..2000L) m.put(i * 7919L, "v$i")
        assertEquals(4001, m.size)
        for (i in -2000L..2000L) assertEquals("v$i", m[i * 7919L])
        assertNull(m[1L])
        m.put(7919L, "changed")
        assertEquals("changed", m[7919L])
        assertEquals(4001, m.size)
        var n = 0
        m.forEach { _, _ -> n++ }
        assertEquals(4001, n)
        m.clear()
        assertEquals(0, m.size)
        assertNull(m[7919L])
    }

    @Test
    fun randomPlayWithSaveReloadKeepsInvariants() {
        val rnd = java.util.Random(99)
        var f = InfiniteField(31337)
        val R = 400
        var reloads = 0
        for (step in 0 until 4000) {
            assertFalse("a careful player must never lose", f.isOver)
            val x = rnd.nextInt(121) - 60
            val y = rnd.nextInt(121) - 60
            when (rnd.nextInt(10)) {
                0, 1 -> if (!f.isRevealed(x, y)) f.toggleFlag(x, y)
                2 -> {
                    // chord only when it is correct: flags around are real mines and match the number
                    if (f.isRevealed(x, y) && f.adjacentMines(x, y) > 0) {
                        var flagged = 0
                        var allReal = true
                        for (dx in -1..1) for (dy in -1..1) {
                            if ((dx != 0 || dy != 0) && f.isFlagged(x + dx, y + dy)) {
                                flagged++
                                if (!f.isMine(x + dx, y + dy)) allReal = false
                            }
                        }
                        if (allReal && flagged == f.adjacentMines(x, y)) f.chord(x, y)
                    }
                }
                else -> if (f.status == InfiniteField.Status.READY || !f.isMine(x, y)) f.reveal(x, y)
            }
            if (step % 500 == 499) { f = roundTrip(f); reloads++ }
        }
        assertEquals(8, reloads)
        var revealed = 0L
        var flags = 0
        for (x in -R..R) for (y in -R..R) {
            if (f.isRevealed(x, y)) {
                revealed++
                assertFalse("a mine was revealed at ($x,$y)", f.isMine(x, y))
            }
            if (f.isFlagged(x, y)) flags++
        }
        assertEquals(f.revealedCount, revealed)
        assertEquals(f.flagCount, flags)
        // every section reported complete really has all its safe tiles open and its mines flagged
        var complete = 0
        for (sx in -R / 8..R / 8) for (sy in -R / 8..R / 8) {
            if (!f.isSectionComplete(sx, sy)) continue
            complete++
            for (ly in 0 until 8) for (lx in 0 until 8) {
                val x = sx * 8 + lx
                val y = sy * 8 + ly
                if (f.isMine(x, y)) assertTrue(f.isFlagged(x, y)) else assertTrue(f.isRevealed(x, y))
            }
        }
        assertEquals(f.completedSections, complete)
        assertTrue("run should have progressed", revealed > 300)
    }

    @Test
    fun fullScreenOverviewAndBigFloodStayFast() {
        val f = InfiniteField(2025)
        f.reveal(0, 0)
        val t0 = System.nanoTime()
        // what the overview draws at max zoom-out on a tall phone: ~160 x 260 tiles
        var sum = 0L
        for (sy in -17..17) for (sx in -10..10) {
            val adj = f.adjacency(sx, sy)
            for (b in adj) sum += b
        }
        val ms = (System.nanoTime() - t0) / 1_000_000
        assertTrue("overview data took ${ms}ms (sum=$sum)", ms < 400)
        val g = InfiniteField(5, 0.05f)
        val t1 = System.nanoTime()
        g.reveal(0, 0)
        val ms2 = (System.nanoTime() - t1) / 1_000_000
        assertTrue("capped flood took ${ms2}ms", ms2 < 400)
    }

    private fun firstHidden(f: InfiniteField): Pair<Int, Int> {
        for (r in 0..40) for (x in -r..r) for (y in -r..r) if (!f.isRevealed(x, y)) return x to y
        error("no hidden tile")
    }

    private fun hasHiddenNeighbour(f: InfiniteField, x: Int, y: Int): Boolean {
        for (dx in -1..1) for (dy in -1..1) if ((dx != 0 || dy != 0) && !f.isRevealed(x + dx, y + dy)) return true
        return false
    }
}
