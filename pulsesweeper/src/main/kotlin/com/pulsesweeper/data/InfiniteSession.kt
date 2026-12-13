package com.pulsesweeper.data

import com.pulsesweeper.core.InfiniteField
import java.io.DataInput
import java.io.DataOutput
import java.io.IOException

/**
 * Everything needed to resume an infinite run: the map progress plus score and camera.
 * Pure java.io so the format is unit-testable without Android.
 */
class InfiniteSession(
    val field: InfiniteField,
    val score: Int,
    val tilePoints: Int,
    val sectionBonus: Int,
    val bestCombo: Float,
    val elapsedSec: Float,
    val camX: Double,
    val camY: Double,
    /** Tile size in dp, so the zoom level survives a density change. */
    val tileDp: Float,
) {
    /** Cheap header-only view used by the menu card. */
    class Summary(val score: Int, val sections: Int, val revealed: Long, val elapsedSec: Float)

    @Throws(IOException::class)
    fun writeTo(out: DataOutput) {
        out.writeInt(MAGIC)
        out.writeInt(VERSION)
        // Summary block first, so the menu can read it without parsing the whole map.
        out.writeInt(score)
        out.writeInt(field.completedSections)
        out.writeLong(field.revealedCount)
        out.writeFloat(elapsedSec)
        out.writeInt(tilePoints)
        out.writeInt(sectionBonus)
        out.writeFloat(bestCombo)
        out.writeDouble(camX)
        out.writeDouble(camY)
        out.writeFloat(tileDp)
        field.writeTo(out)
    }

    companion object {
        private const val MAGIC = 0x50535353 // "PSSS"
        private const val VERSION = 1

        @JvmStatic
        @Throws(IOException::class)
        fun readSummary(inp: DataInput): Summary {
            readHeader(inp)
            return Summary(inp.readInt(), inp.readInt(), inp.readLong(), inp.readFloat())
        }

        @JvmStatic
        @Throws(IOException::class)
        fun readFrom(inp: DataInput): InfiniteSession {
            readHeader(inp)
            val score = inp.readInt()
            inp.readInt() // sections (summary only; the field restores its own count)
            inp.readLong() // revealed (summary only)
            val elapsed = inp.readFloat()
            val tilePoints = inp.readInt()
            val sectionBonus = inp.readInt()
            val bestCombo = inp.readFloat()
            val camX = inp.readDouble()
            val camY = inp.readDouble()
            val tileDp = inp.readFloat()
            val field = InfiniteField.readFrom(inp)
            if (!camX.isFinite() || !camY.isFinite() || !tileDp.isFinite()) throw IOException("Bad camera")
            return InfiniteSession(field, score, tilePoints, sectionBonus, bestCombo, elapsed, camX, camY, tileDp)
        }

        private fun readHeader(inp: DataInput) {
            if (inp.readInt() != MAGIC) throw IOException("Not a Pulse Sweeper save")
            if (inp.readInt() != VERSION) throw IOException("Unsupported save version")
        }
    }
}
