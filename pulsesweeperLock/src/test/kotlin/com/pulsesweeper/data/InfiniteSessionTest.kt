package com.pulsesweeper.data

import com.pulsesweeper.core.InfiniteField
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.IOException

class InfiniteSessionTest {

    private fun bytes(s: InfiniteSession) =
        ByteArrayOutputStream().also { DataOutputStream(it).use { o -> s.writeTo(o) } }.toByteArray()

    @Test
    fun sessionRoundTripAndSummary() {
        val f = InfiniteField(555)
        f.reveal(3, 4)
        val s = InfiniteSession(f, 1234, 1000, 234, 3.5f, 91.5f, -12.25, 40.75, 36f)
        val b = bytes(s)
        val back = InfiniteSession.readFrom(DataInputStream(ByteArrayInputStream(b)))
        assertEquals(1234, back.score)
        assertEquals(1000, back.tilePoints)
        assertEquals(234, back.sectionBonus)
        assertEquals(3.5f, back.bestCombo, 0f)
        assertEquals(91.5f, back.elapsedSec, 0f)
        assertEquals(-12.25, back.camX, 0.0)
        assertEquals(40.75, back.camY, 0.0)
        assertEquals(36f, back.tileDp, 0f)
        assertEquals(f.revealedCount, back.field.revealedCount)
        assertTrue(back.field.isRevealed(3, 4))

        val sum = InfiniteSession.readSummary(DataInputStream(ByteArrayInputStream(b)))
        assertEquals(1234, sum.score)
        assertEquals(f.completedSections, sum.sections)
        assertEquals(f.revealedCount, sum.revealed)
    }

    @Test
    fun garbageIsRejected() {
        try {
            InfiniteSession.readFrom(DataInputStream(ByteArrayInputStream(ByteArray(64) { it.toByte() })))
            org.junit.Assert.fail("expected IOException")
        } catch (e: IOException) {
        }
    }
}
