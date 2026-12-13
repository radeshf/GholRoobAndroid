package com.pulsesweeper.data

import android.content.Context
import com.pulsesweeper.core.Difficulty
import org.json.JSONArray
import org.json.JSONObject

data class HighScore(
    val name: String,
    val score: Int,
    val timeSec: Int,
    val won: Boolean,
    val timestamp: Long,
    /** Sections cleared (infinite mode only, 0 elsewhere). */
    val sections: Int = 0,
)

/**
 * Offline top-10 table per difficulty plus one for infinite mode,
 * persisted as JSON in SharedPreferences.
 */
class HighScoreStore(context: Context) {

    private val prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun top(difficulty: Difficulty): List<HighScore> = read(key(difficulty))

    fun best(difficulty: Difficulty): HighScore? = top(difficulty).firstOrNull()

    fun qualifies(difficulty: Difficulty, score: Int): Boolean {
        if (score <= 0) return false
        val list = top(difficulty)
        return list.size < MAX_ENTRIES || score > list.last().score
    }

    /** @return 1-based rank, or -1 when the score did not make the table. */
    fun submit(difficulty: Difficulty, entry: HighScore): Int = submitTo(key(difficulty), entry)

    /** Infinite mode keeps its own table. */
    fun topInfinite(): List<HighScore> = read(INFINITE_KEY)

    fun bestInfinite(): HighScore? = topInfinite().firstOrNull()

    /** @return 1-based rank in the infinite table, or -1 when the score did not make it. */
    fun submitInfinite(entry: HighScore): Int = submitTo(INFINITE_KEY, entry)

    fun clear() {
        val editor = prefs.edit()
        for (d in Difficulty.values()) editor.remove(key(d))
        editor.remove(INFINITE_KEY)
        editor.apply()
    }

    private fun read(key: String): List<HighScore> {
        val raw = prefs.getString(key, null) ?: return emptyList()
        return try {
            val arr = JSONArray(raw)
            (0 until arr.length()).map { i ->
                val o = arr.getJSONObject(i)
                HighScore(
                    name = o.optString("name", "PLAYER"),
                    score = o.optInt("score"),
                    timeSec = o.optInt("time"),
                    won = o.optBoolean("won"),
                    timestamp = o.optLong("ts"),
                    sections = o.optInt("sec"),
                )
            }
        } catch (e: Exception) {
            emptyList()
        }
    }

    private fun submitTo(key: String, entry: HighScore): Int {
        if (entry.score <= 0) return -1
        val list = read(key).toMutableList()
        list.add(entry)
        list.sortWith(compareByDescending<HighScore> { it.score }.thenBy { it.timeSec })
        val trimmed = list.take(MAX_ENTRIES)
        val rank = trimmed.indexOfFirst { it === entry }
        if (rank < 0) return -1
        save(key, trimmed)
        return rank + 1
    }

    private fun save(key: String, list: List<HighScore>) {
        val arr = JSONArray()
        for (h in list) {
            arr.put(
                JSONObject()
                    .put("name", h.name)
                    .put("score", h.score)
                    .put("time", h.timeSec)
                    .put("won", h.won)
                    .put("ts", h.timestamp)
                    .put("sec", h.sections),
            )
        }
        prefs.edit().putString(key, arr.toString()).apply()
    }

    private fun key(d: Difficulty) = "scores_" + d.name.lowercase()

    companion object {
        private const val PREFS = "pulsesweeper_scores"
        private const val INFINITE_KEY = "scores_infinite"
        const val MAX_ENTRIES = 10
    }
}
