package com.pulsesweeper.core

import java.io.DataInput
import java.io.DataOutput
import java.io.IOException
import kotlin.math.abs

/**
 * Pure-Kotlin endless Minesweeper map (no Android dependencies, fully unit-testable).
 *
 * - The world is an unbounded grid of **sections**: each section is [SECTION_SIZE] x [SECTION_SIZE]
 *   = 64 tiles, laid edge to edge. Tile (x, y) lives in section (x shr 3, y shr 3), so negative
 *   coordinates work and the map grows in every direction.
 * - Mines are never stored. Whether a tile is a mine is a pure function of (seed, x, y), so the
 *   map is infinite yet costs nothing until it is looked at. Only the player's progress (which tiles
 *   are revealed / flagged) is kept, as two 64-bit masks per touched section.
 * - The first reveal is always safe and opens a pocket (3x3 safe zone), exactly like the classic board.
 * - A section is **complete** when every safe tile in it is revealed. Its mines are then flagged for
 *   the player and locked, and the section is reported once in [ActionResult.completed].
 * - There is no win state. By default the run ends when a mine is hit; with [lockOnMine] a mine instead
 *   locks just its own section (flags its mines, freezes it) and the run goes on.
 */
class InfiniteField @JvmOverloads constructor(
    val seed: Long,
    density: Float = DEFAULT_DENSITY,
    /** true: hitting a mine locks only that section. false: hitting a mine ends the run. */
    val lockOnMine: Boolean = false,
) {
    enum class Status { READY, PLAYING, LOST }

    data class Hit(val x: Int, val y: Int, val distance: Int)

    data class SectionRef(val sx: Int, val sy: Int)

    /** What a section looks like from the outside; used to draw the neighbourhood overview. */
    enum class SectionStatus { UNTOUCHED, IN_PROGRESS, COMPLETE, LOCKED }

    /** Player progress inside one section. Bit (ly * 8 + lx) is tile (lx, ly) of the section. */
    class Section internal constructor() {
        var revealed: Long = 0L
            internal set
        var flagged: Long = 0L
            internal set
        var complete: Boolean = false
            internal set
        var locked: Boolean = false
            internal set
    }

    /** Derived (never persisted) data of a section: its mine mask and neighbour counts. */
    internal class Chunk(val mines: Long) {
        var adj: ByteArray? = null
    }

    class ActionResult(
        val revealed: List<Hit> = emptyList(),
        val exploded: Boolean = false,
        val explodedX: Int = 0,
        val explodedY: Int = 0,
        /** Hidden neighbours as x0, y0, x1, y1, ... to pulse when a chord is not satisfied. */
        val hint: IntArray = NO_INTS,
        /** Sections that became complete because of this action. */
        val completed: List<SectionRef> = emptyList(),
        /** True when the flood fill stopped at [FLOOD_CAP]; tap again to keep opening. */
        val truncated: Boolean = false,
        /** Set (together with [exploded]) when [lockOnMine] is on: the section that was just locked. */
        val locked: SectionRef? = null,
    ) {
        companion object {
            val NONE = ActionResult()
        }
    }

    val density: Float = density.coerceIn(MIN_DENSITY, MAX_DENSITY)
    private val threshold: Long = (this.density.toDouble() * (1L shl 53)).toLong()

    private val sections = LongObjectMap<Section>()
    private val chunks = LongObjectMap<Chunk>(256)

    var status: Status = Status.READY
        private set
    var revealedCount: Long = 0L
        private set
    var flagCount: Int = 0
        private set
    var completedSections: Int = 0
        private set
    var lockedSections: Int = 0
        private set
    var hasSafeStart: Boolean = false
        private set
    var safeX: Int = 0
        private set
    var safeY: Int = 0
        private set
    var hasExploded: Boolean = false
        private set
    var explodedX: Int = 0
        private set
    var explodedY: Int = 0
        private set

    val isOver: Boolean get() = status == Status.LOST

    private var touched = LongArray(32)
    private var touchedCount = 0

    // ───────────────────────── mine generation ─────────────────────────

    private fun hash(x: Int, y: Int): Long {
        var z = seed + x.toLong() * -7046029254386353131L + y.toLong() * -4658895280553007687L
        z = (z xor (z ushr 30)) * -4658895280553007687L
        z = (z xor (z ushr 27)) * -7723592293110705685L
        return z xor (z ushr 31)
    }

    private fun inSafeZone(x: Int, y: Int): Boolean =
        hasSafeStart && abs(x - safeX) <= 1 && abs(y - safeY) <= 1

    private fun isMineRaw(x: Int, y: Int): Boolean =
        !inSafeZone(x, y) && (hash(x, y) ushr 11) < threshold

    private fun buildMask(sx: Int, sy: Int): Long {
        var m = 0L
        val bx = sx shl 3
        val by = sy shl 3
        for (ly in 0 until SECTION_SIZE) {
            for (lx in 0 until SECTION_SIZE) {
                if (isMineRaw(bx + lx, by + ly)) m = m or (1L shl ((ly shl 3) or lx))
            }
        }
        return m
    }

    internal fun chunk(sx: Int, sy: Int): Chunk {
        val k = sectionKey(sx, sy)
        val hit = chunks[k]
        if (hit != null) return hit
        if (chunks.size >= CHUNK_CACHE_MAX) chunks.clear()
        val c = Chunk(buildMask(sx, sy))
        chunks.put(k, c)
        return c
    }

    internal fun adjacency(sx: Int, sy: Int): ByteArray {
        val c = chunk(sx, sy)
        val cached = c.adj
        if (cached != null) return cached
        val m = LongArray(9)
        for (dy in -1..1) for (dx in -1..1) m[(dy + 1) * 3 + dx + 1] = chunk(sx + dx, sy + dy).mines
        val out = ByteArray(SECTION_TILES)
        for (ly in 0 until SECTION_SIZE) {
            for (lx in 0 until SECTION_SIZE) {
                var n = 0
                for (dy in -1..1) {
                    for (dx in -1..1) {
                        if (dx == 0 && dy == 0) continue
                        val nx = lx + dx
                        val ny = ly + dy
                        val cx = if (nx < 0) 0 else if (nx > 7) 2 else 1
                        val cy = if (ny < 0) 0 else if (ny > 7) 2 else 1
                        n += ((m[cy * 3 + cx] ushr (((ny and 7) shl 3) or (nx and 7))) and 1L).toInt()
                    }
                }
                out[(ly shl 3) or lx] = n.toByte()
            }
        }
        c.adj = out
        return out
    }

    // ───────────────────────── queries ─────────────────────────

    internal fun section(sx: Int, sy: Int): Section? = sections[sectionKey(sx, sy)]

    private fun sectionOrCreate(sx: Int, sy: Int): Section {
        val k = sectionKey(sx, sy)
        var s = sections[k]
        if (s == null) {
            s = Section()
            sections.put(k, s)
        }
        return s
    }

    fun isMine(x: Int, y: Int): Boolean =
        ((chunk(x shr 3, y shr 3).mines ushr (((y and 7) shl 3) or (x and 7))) and 1L) != 0L

    fun adjacentMines(x: Int, y: Int): Int =
        adjacency(x shr 3, y shr 3)[((y and 7) shl 3) or (x and 7)].toInt()

    fun isRevealed(x: Int, y: Int): Boolean {
        val s = sections[sectionKey(x shr 3, y shr 3)] ?: return false
        return ((s.revealed ushr (((y and 7) shl 3) or (x and 7))) and 1L) != 0L
    }

    fun isFlagged(x: Int, y: Int): Boolean {
        val s = sections[sectionKey(x shr 3, y shr 3)] ?: return false
        return ((s.flagged ushr (((y and 7) shl 3) or (x and 7))) and 1L) != 0L
    }

    fun isSectionComplete(sx: Int, sy: Int): Boolean = section(sx, sy)?.complete == true

    fun isSectionLocked(sx: Int, sy: Int): Boolean = section(sx, sy)?.locked == true

    private fun isTileLocked(x: Int, y: Int): Boolean = isSectionLocked(x shr 3, y shr 3)

    fun sectionStatus(sx: Int, sy: Int): SectionStatus {
        val s = section(sx, sy) ?: return SectionStatus.UNTOUCHED
        return when {
            s.locked -> SectionStatus.LOCKED
            s.complete -> SectionStatus.COMPLETE
            s.revealed != 0L || s.flagged != 0L -> SectionStatus.IN_PROGRESS
            else -> SectionStatus.UNTOUCHED
        }
    }

    // ───────────────────────── actions ─────────────────────────

    fun reveal(x: Int, y: Int): ActionResult {
        if (isOver || isRevealed(x, y) || isFlagged(x, y) || isTileLocked(x, y)) return ActionResult.NONE
        if (status == Status.READY) startAt(x, y)
        if (isMine(x, y)) {
            if (lockOnMine) return lockSection(x, y)
            explode(x, y)
            return ActionResult(exploded = true, explodedX = x, explodedY = y)
        }
        touchedCount = 0
        val hits = ArrayList<Hit>()
        val truncated = flood(intArrayOf(x, y), hits)
        return ActionResult(revealed = hits, completed = finishAction(), truncated = truncated)
    }

    fun chord(x: Int, y: Int): ActionResult {
        if (status != Status.PLAYING || !isRevealed(x, y) || isTileLocked(x, y)) return ActionResult.NONE
        val adj = adjacentMines(x, y)
        if (adj == 0) return ActionResult.NONE
        var flags = 0
        val hidden = IntArray(16)
        var n = 0
        for (dy in -1..1) {
            for (dx in -1..1) {
                if (dx == 0 && dy == 0) continue
                val nx = x + dx
                val ny = y + dy
                if (isFlagged(nx, ny)) {
                    flags++
                } else if (!isRevealed(nx, ny) && !isTileLocked(nx, ny)) {
                    hidden[n++] = nx
                    hidden[n++] = ny
                }
            }
        }
        if (n == 0) return ActionResult.NONE
        val list = hidden.copyOf(n)
        if (flags != adj) return ActionResult(hint = list)
        var i = 0
        while (i < n) {
            if (isMine(list[i], list[i + 1])) {
                if (lockOnMine) return lockSection(list[i], list[i + 1])
                explode(list[i], list[i + 1])
                return ActionResult(exploded = true, explodedX = list[i], explodedY = list[i + 1])
            }
            i += 2
        }
        touchedCount = 0
        val hits = ArrayList<Hit>()
        val truncated = flood(list, hits)
        return ActionResult(revealed = hits, completed = finishAction(), truncated = truncated)
    }

    /** @return 1 when flagged, -1 when unflagged, 0 when nothing changed (revealed, locked or lost). */
    fun toggleFlag(x: Int, y: Int): Int {
        if (isOver || isRevealed(x, y)) return 0
        val sx = x shr 3
        val sy = y shr 3
        if (isSectionComplete(sx, sy) || isSectionLocked(sx, sy)) return 0
        val s = sectionOrCreate(sx, sy)
        val bit = 1L shl (((y and 7) shl 3) or (x and 7))
        return if ((s.flagged and bit) != 0L) {
            s.flagged = s.flagged and bit.inv()
            flagCount--
            -1
        } else {
            s.flagged = s.flagged or bit
            flagCount++
            1
        }
    }

    private fun startAt(x: Int, y: Int) {
        hasSafeStart = true
        safeX = x
        safeY = y
        chunks.clear() // masks generated before the safe zone existed are stale
        status = Status.PLAYING
    }

    private fun explode(x: Int, y: Int) {
        status = Status.LOST
        hasExploded = true
        explodedX = x
        explodedY = y
    }

    private fun canOpen(x: Int, y: Int): Boolean =
        !isRevealed(x, y) && !isFlagged(x, y) && !isMine(x, y) && !isTileLocked(x, y)

    /** Freezes the section of the mine at ([x], [y]): its mines get flagged and nothing in it can change any more. */
    private fun lockSection(x: Int, y: Int): ActionResult {
        val sx = x shr 3
        val sy = y shr 3
        val s = sectionOrCreate(sx, sy)
        val mines = chunk(sx, sy).mines
        s.locked = true
        lockedSections++
        flagCount += java.lang.Long.bitCount(mines and s.flagged.inv())
        s.flagged = s.flagged or mines
        return ActionResult(exploded = true, explodedX = x, explodedY = y, locked = SectionRef(sx, sy))
    }

    private fun markRevealed(x: Int, y: Int) {
        val sx = x shr 3
        val sy = y shr 3
        val s = sectionOrCreate(sx, sy)
        s.revealed = s.revealed or (1L shl (((y and 7) shl 3) or (x and 7)))
        revealedCount++
        noteTouched(sectionKey(sx, sy))
    }

    private fun noteTouched(key: Long) {
        if (touchedCount > 0 && touched[touchedCount - 1] == key) return
        for (i in 0 until touchedCount) if (touched[i] == key) return
        if (touchedCount == touched.size) touched = touched.copyOf(touched.size * 2)
        touched[touchedCount++] = key
    }

    /** Breadth-first flood fill with per-tile distance. @return true when [FLOOD_CAP] stopped it. */
    private fun flood(starts: IntArray, out: MutableList<Hit>): Boolean {
        val queue = java.util.ArrayDeque<Hit>()
        var i = 0
        while (i < starts.size) {
            val x = starts[i]
            val y = starts[i + 1]
            i += 2
            if (!canOpen(x, y)) continue
            markRevealed(x, y)
            val h = Hit(x, y, 0)
            queue.addLast(h)
            out.add(h)
        }
        while (queue.isNotEmpty()) {
            val c = queue.removeFirst()
            if (adjacentMines(c.x, c.y) != 0) continue
            for (dy in -1..1) {
                for (dx in -1..1) {
                    if (dx == 0 && dy == 0) continue
                    val nx = c.x + dx
                    val ny = c.y + dy
                    if (!canOpen(nx, ny)) continue
                    if (out.size >= FLOOD_CAP) return true
                    markRevealed(nx, ny)
                    val h = Hit(nx, ny, c.distance + 1)
                    queue.addLast(h)
                    out.add(h)
                }
            }
        }
        return false
    }

    private fun finishAction(): List<SectionRef> {
        var out: ArrayList<SectionRef>? = null
        for (i in 0 until touchedCount) {
            val key = touched[i]
            val s = sections[key] ?: continue
            if (s.complete || s.locked) continue
            val sx = keyX(key)
            val sy = keyY(key)
            val mines = chunk(sx, sy).mines
            if ((s.revealed or mines) != -1L) continue
            s.complete = true
            completedSections++
            flagCount += java.lang.Long.bitCount(mines and s.flagged.inv())
            s.flagged = s.flagged or mines
            if (out == null) out = ArrayList()
            out.add(SectionRef(sx, sy))
        }
        touchedCount = 0
        return out ?: emptyList()
    }

    // ───────────────────────── persistence ─────────────────────────

    @Throws(IOException::class)
    fun writeTo(out: DataOutput) {
        out.writeInt(MAGIC)
        out.writeInt(VERSION)
        out.writeLong(seed)
        out.writeFloat(density)
        out.writeBoolean(lockOnMine)
        out.writeByte(status.ordinal)
        out.writeBoolean(hasSafeStart)
        out.writeInt(safeX)
        out.writeInt(safeY)
        out.writeLong(revealedCount)
        out.writeInt(flagCount)
        out.writeInt(completedSections)
        out.writeInt(lockedSections)
        out.writeBoolean(hasExploded)
        out.writeInt(explodedX)
        out.writeInt(explodedY)
        var n = 0
        sections.forEach { _, s -> if (s.revealed != 0L || s.flagged != 0L) n++ }
        out.writeInt(n)
        sections.forEach { key, s ->
            if (s.revealed != 0L || s.flagged != 0L) {
                out.writeLong(key)
                out.writeLong(s.revealed)
                out.writeLong(s.flagged)
                out.writeByte((if (s.complete) 1 else 0) or (if (s.locked) 2 else 0))
            }
        }
    }

    companion object {
        const val SECTION_SIZE = 8
        const val SECTION_TILES = SECTION_SIZE * SECTION_SIZE
        const val DEFAULT_DENSITY = 0.17f
        const val MIN_DENSITY = 0.05f
        const val MAX_DENSITY = 0.40f

        /** Upper bound of tiles opened by one action, so a lucky cascade can never freeze the UI. */
        const val FLOOD_CAP = 6000

        private const val CHUNK_CACHE_MAX = 8192
        private const val MAGIC = 0x50534946 // "PSIF"
        private const val VERSION = 2 // 1 = original format (still readable)
        private const val MAX_SECTIONS = 20_000_000
        private val NO_INTS = IntArray(0)

        @JvmStatic
        fun sectionKey(sx: Int, sy: Int): Long = (sx.toLong() shl 32) or (sy.toLong() and 0xFFFFFFFFL)

        @JvmStatic
        fun keyX(key: Long): Int = (key shr 32).toInt()

        @JvmStatic
        fun keyY(key: Long): Int = key.toInt()

        @Throws(IOException::class)
        fun readFrom(inp: DataInput): InfiniteField {
            if (inp.readInt() != MAGIC) throw IOException("Not an infinite map")
            val version = inp.readInt()
            if (version != 1 && version != VERSION) throw IOException("Unsupported infinite map version")
            val seed = inp.readLong()
            val density = inp.readFloat()
            val lockOnMine = if (version >= 2) inp.readBoolean() else false
            val f = InfiniteField(seed, density, lockOnMine)
            val st = inp.readUnsignedByte()
            if (st >= Status.values().size) throw IOException("Bad status")
            f.status = Status.values()[st]
            f.hasSafeStart = inp.readBoolean()
            f.safeX = inp.readInt()
            f.safeY = inp.readInt()
            f.revealedCount = inp.readLong()
            f.flagCount = inp.readInt()
            f.completedSections = inp.readInt()
            if (version >= 2) f.lockedSections = inp.readInt()
            f.hasExploded = inp.readBoolean()
            f.explodedX = inp.readInt()
            f.explodedY = inp.readInt()
            val n = inp.readInt()
            if (n < 0 || n > MAX_SECTIONS) throw IOException("Bad section count")
            for (i in 0 until n) {
                val key = inp.readLong()
                val s = Section()
                s.revealed = inp.readLong()
                s.flagged = inp.readLong()
                if (version >= 2) {
                    val bits = inp.readUnsignedByte()
                    s.complete = (bits and 1) != 0
                    s.locked = (bits and 2) != 0
                } else {
                    s.complete = inp.readBoolean()
                }
                f.sections.put(key, s)
            }
            return f
        }
    }
}
