package com.pulsesweeper.core

import kotlin.random.Random

/**
 * Pure-Kotlin Minesweeper rules with no Android dependencies (fully unit-testable).
 *
 * - First reveal is always safe and always opens a pocket (3x3 safe zone).
 * - Flood fill reports BFS distance per tile so the UI can animate a reveal wave.
 * - Chording reveals the neighbours of a satisfied number.
 */
class Minefield(
    val cols: Int,
    val rows: Int,
    mines: Int,
    private val random: Random = Random.Default,
) {
    enum class Status { READY, PLAYING, WON, LOST }

    data class Hit(val index: Int, val distance: Int)

    class ActionResult(
        val revealed: List<Hit> = emptyList(),
        /** Index of the detonated mine or -1. */
        val exploded: Int = -1,
        /** Hidden neighbours to pulse when a chord is not satisfied. */
        val hint: List<Int> = emptyList(),
    ) {
        companion object {
            val NONE = ActionResult()
        }
    }

    init {
        require(cols > 0 && rows > 0 && cols * rows >= 2) { "Board too small: ${cols}x$rows" }
    }

    val size: Int = cols * rows
    val mineCount: Int = mines.coerceIn(1, size - 1)
    val neighbors: Array<IntArray> = Array(size) { computeNeighbors(it) }

    private val mine = BooleanArray(size)
    private val adjacent = IntArray(size)
    private val revealedCells = BooleanArray(size)
    private val flaggedCells = BooleanArray(size)

    var status: Status = Status.READY
        private set
    var revealedCount: Int = 0
        private set
    var flagCount: Int = 0
        private set
    var explodedIndex: Int = -1
        private set

    val totalSafe: Int get() = size - mineCount
    val isOver: Boolean get() = status == Status.WON || status == Status.LOST
    val minesLeft: Int get() = mineCount - flagCount

    fun isMine(i: Int): Boolean = mine[i]
    fun isRevealed(i: Int): Boolean = revealedCells[i]
    fun isFlagged(i: Int): Boolean = flaggedCells[i]
    fun adjacentMines(i: Int): Int = adjacent[i]
    fun index(x: Int, y: Int): Int = y * cols + x

    private fun computeNeighbors(i: Int): IntArray {
        val x = i % cols
        val y = i / cols
        val out = ArrayList<Int>(8)
        for (dy in -1..1) {
            for (dx in -1..1) {
                if (dx == 0 && dy == 0) continue
                val nx = x + dx
                val ny = y + dy
                if (nx in 0 until cols && ny in 0 until rows) out.add(ny * cols + nx)
            }
        }
        return out.toIntArray()
    }

    private fun placeMines(safeIndex: Int) {
        val safe = HashSet<Int>()
        safe.add(safeIndex)
        for (n in neighbors[safeIndex]) safe.add(n)
        var candidates = (0 until size).filter { it !in safe }.toMutableList()
        if (candidates.size < mineCount) {
            candidates = (0 until size).filter { it != safeIndex }.toMutableList()
        }
        // Partial Fisher-Yates shuffle.
        for (k in 0 until mineCount) {
            val j = k + random.nextInt(candidates.size - k)
            val tmp = candidates[k]
            candidates[k] = candidates[j]
            candidates[j] = tmp
            mine[candidates[k]] = true
        }
        for (i in 0 until size) adjacent[i] = neighbors[i].count { mine[it] }
    }

    fun reveal(i: Int): ActionResult {
        if (isOver || revealedCells[i] || flaggedCells[i]) return ActionResult.NONE
        if (status == Status.READY) {
            placeMines(i)
            status = Status.PLAYING
        }
        if (mine[i]) {
            explode(i)
            return ActionResult(exploded = i)
        }
        val hits = ArrayList<Hit>()
        flood(listOf(i), hits)
        checkWin()
        return ActionResult(revealed = hits)
    }

    fun chord(i: Int): ActionResult {
        if (status != Status.PLAYING || !revealedCells[i] || adjacent[i] == 0) return ActionResult.NONE
        var flags = 0
        val hidden = ArrayList<Int>()
        for (n in neighbors[i]) {
            if (flaggedCells[n]) flags++ else if (!revealedCells[n]) hidden.add(n)
        }
        if (hidden.isEmpty()) return ActionResult.NONE
        if (flags != adjacent[i]) return ActionResult(hint = hidden)
        val hit = hidden.firstOrNull { mine[it] }
        if (hit != null) {
            explode(hit)
            return ActionResult(exploded = hit)
        }
        val hits = ArrayList<Hit>()
        flood(hidden, hits)
        checkWin()
        return ActionResult(revealed = hits)
    }

    /** @return 1 when flagged, -1 when unflagged, 0 when nothing changed. */
    fun toggleFlag(i: Int): Int {
        if (isOver || revealedCells[i]) return 0
        return if (flaggedCells[i]) {
            flaggedCells[i] = false
            flagCount--
            -1
        } else {
            flaggedCells[i] = true
            flagCount++
            1
        }
    }

    private fun flood(starts: List<Int>, out: MutableList<Hit>) {
        val queue = ArrayDeque<Hit>()
        for (s in starts) {
            if (revealedCells[s] || flaggedCells[s] || mine[s]) continue
            revealedCells[s] = true
            revealedCount++
            val h = Hit(s, 0)
            queue.addLast(h)
            out.add(h)
        }
        while (queue.isNotEmpty()) {
            val c = queue.removeFirst()
            if (adjacent[c.index] != 0) continue
            for (n in neighbors[c.index]) {
                if (revealedCells[n] || flaggedCells[n] || mine[n]) continue
                revealedCells[n] = true
                revealedCount++
                val h = Hit(n, c.distance + 1)
                queue.addLast(h)
                out.add(h)
            }
        }
    }

    private fun explode(i: Int) {
        status = Status.LOST
        explodedIndex = i
    }

    private fun checkWin() {
        if (revealedCount != totalSafe) return
        status = Status.WON
        for (i in 0 until size) {
            if (mine[i] && !flaggedCells[i]) {
                flaggedCells[i] = true
                flagCount++
            }
        }
    }
}
