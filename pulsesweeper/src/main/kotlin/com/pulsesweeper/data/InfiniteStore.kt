package com.pulsesweeper.data

import android.content.Context
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.FileOutputStream
import java.util.concurrent.Executors

/**
 * Persists the single in-progress infinite run as a compact binary file in the app's private
 * files dir (about 28 bytes per touched 64-tile section). Writes are atomic (temp file + rename).
 */
class InfiniteStore(context: Context) {

    private val file = File(context.applicationContext.filesDir, FILE_NAME)
    private val tmp = File(context.applicationContext.filesDir, "$FILE_NAME.tmp")
    private val lock = Any()
    private var generation = 0

    fun hasSave(): Boolean = file.isFile && file.length() > 0

    /** Menu-card info (score, sections) without parsing the whole map. */
    fun summary(): InfiniteSession.Summary? {
        if (!hasSave()) return null
        return try {
            DataInputStream(file.inputStream().buffered(64)).use { InfiniteSession.readSummary(it) }
        } catch (e: Exception) {
            null
        }
    }

    /** @return the saved run, or null when there is none or the file is unreadable. */
    fun load(): InfiniteSession? {
        if (!hasSave()) return null
        return try {
            DataInputStream(file.inputStream().buffered(1 shl 16)).use { InfiniteSession.readFrom(it) }
        } catch (e: Exception) {
            null
        }
    }

    /**
     * Saves [session]. The map is serialized right away on the calling thread; with [sync] = false
     * the disk write happens on a background thread, so periodic autosaves never hitch a frame.
     */
    fun save(session: InfiniteSession, sync: Boolean) {
        if (session.field.isOver) return
        val bytes = try {
            ByteArrayOutputStream(4096 + session.field.completedSections * 8).also {
                DataOutputStream(it).use { out -> session.writeTo(out) }
            }.toByteArray()
        } catch (e: Exception) {
            return
        }
        val gen = synchronized(lock) { generation }
        if (sync) write(bytes, gen) else IO.execute { write(bytes, gen) }
    }

    /** Deletes the saved run (called when the player loses or starts a new map). */
    fun clear() {
        synchronized(lock) {
            generation++
            tmp.delete()
            file.delete()
        }
    }

    private fun write(bytes: ByteArray, gen: Int) {
        try {
            FileOutputStream(tmp).use {
                it.write(bytes)
                it.fd.sync()
            }
            synchronized(lock) {
                if (gen != generation) {
                    tmp.delete()
                } else if (!tmp.renameTo(file)) {
                    file.delete()
                    tmp.renameTo(file)
                }
            }
        } catch (e: Exception) {
            tmp.delete()
        }
    }

    private companion object {
        const val FILE_NAME = "pulsesweeper_infinite.bin"
        val IO = Executors.newSingleThreadExecutor { r -> Thread(r, "pulsesweeper-save").apply { isDaemon = true } }
    }
}
