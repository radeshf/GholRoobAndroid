package com.pulsesweeper.fx

import android.content.Context
import android.media.AudioAttributes
import android.media.SoundPool
import android.os.SystemClock
import java.io.File
import java.io.FileOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.pow
import kotlin.math.sin
import kotlin.random.Random

/**
 * Procedurally synthesised sound effects. Short WAVs are generated once into the cache dir and
 * played through a low-latency [SoundPool], so the library ships with zero audio assets.
 * Pitch variation (pentatonic cascades) uses SoundPool's playback rate.
 */
class SoundFx(context: Context) {

    companion object {
        const val BLIP = 0
        const val FLAG = 1
        const val UNFLAG = 2
        const val DENY = 3
        const val CHORD = 4
        const val COMBO = 5
        const val BOOM = 6
        const val POP = 7
        const val WIN = 8
        const val START = 9
        const val CLICK = 10
        const val TICK = 11
        const val SECTION = 12
        private const val COUNT = 13
        private const val RATE = 22050
        private val PENTA = intArrayOf(0, 2, 4, 7, 9)
    }

    var enabled = true

    private val pool: SoundPool = SoundPool.Builder()
        .setMaxStreams(8)
        .setAudioAttributes(
            AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_GAME)
                .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                .build(),
        )
        .build()

    private val ids = IntArray(COUNT)
    private var lastRevealMs = 0L
    private var lastPopMs = 0L
    private var released = false

    init {
        val dir = File(context.cacheDir, "pulsesweeper_sfx_v1")
        dir.mkdirs()
        for (id in 0 until COUNT) {
            try {
                val file = File(dir, "sfx_$id.wav")
                if (!file.exists() || file.length() < 64) writeWav(file, synth(id))
                ids[id] = pool.load(file.absolutePath, 1)
            } catch (e: Exception) {
                ids[id] = 0
            }
        }
    }

    fun play(id: Int, rate: Float = 1f, volume: Float = 1f) {
        if (!enabled || released) return
        val sound = ids.getOrElse(id) { 0 }
        if (sound == 0) return
        pool.play(sound, volume, volume, 1, 0, rate.coerceIn(0.5f, 2f))
    }

    /** Rate-limited pentatonic blip: a 300-tile cascade becomes a rising arpeggio. */
    fun reveal(step: Int) {
        val now = SystemClock.uptimeMillis()
        if (now - lastRevealMs < 38) return
        lastRevealMs = now
        val k = step.coerceIn(0, 10)
        val semitones = -12 + (k / 5) * 12 + PENTA[k % 5]
        play(BLIP, 2f.pow(semitones / 12f), 0.55f)
    }

    fun pop() {
        val now = SystemClock.uptimeMillis()
        if (now - lastPopMs < 50) return
        lastPopMs = now
        play(POP, 0.85f + Random.nextFloat() * 0.3f, 0.6f)
    }

    fun release() {
        if (released) return
        released = true
        pool.release()
    }

    // ───────────────────────── synthesis ─────────────────────────

    private class Osc {
        private var phase = 0.0
        fun next(freq: Double): Double {
            phase += freq / RATE
            return phase - floor(phase)
        }
    }

    private fun sine(p: Double) = sin(2 * PI * p)
    private fun tri(p: Double) = 1.0 - 4.0 * abs(p - 0.5)
    private fun square(p: Double) = if (p < 0.5) 1.0 else -1.0
    private fun saw(p: Double) = 2.0 * p - 1.0
    private fun env(t: Double, attack: Double, tau: Double): Double =
        if (t < 0) 0.0 else (if (t < attack) t / attack else 1.0) * exp(-t / tau)
    private fun sweep(f0: Double, f1: Double, t: Double, dur: Double) = f0 * (f1 / f0).pow((t / dur).coerceIn(0.0, 1.0))
    private fun penta(step: Int, base: Double = 330.0) = base * 2.0.pow(((step / 5) * 12 + PENTA[step % 5]) / 12.0)

    private inline fun render(seconds: Double, gen: (Double) -> Double): ShortArray {
        val n = (seconds * RATE).toInt()
        val out = ShortArray(n)
        for (i in 0 until n) {
            val t = i.toDouble() / RATE
            val fade = if (i > n - 128) (n - i) / 128.0 else 1.0
            out[i] = (gen(t).coerceIn(-1.0, 1.0) * fade * 32000.0).toInt().toShort()
        }
        return out
    }

    private fun synth(id: Int): ShortArray {
        val a = Osc()
        val b = Osc()
        val rnd = Random(id * 31 + 7)
        return when (id) {
            BLIP -> render(0.18) { t ->
                tri(a.next(660.0)) * env(t, 0.003, 0.05) * 0.6 + sine(b.next(1320.0)) * env(t, 0.002, 0.025) * 0.18
            }
            FLAG -> render(0.22) { t ->
                square(a.next(sweep(740.0, 1180.0, t, 0.06))) * env(t, 0.002, 0.03) * 0.22 +
                    sine(b.next(1480.0)) * env(t - 0.035, 0.002, 0.05) * 0.32
            }
            UNFLAG -> render(0.14) { t -> square(a.next(sweep(820.0, 360.0, t, 0.1))) * env(t, 0.002, 0.04) * 0.2 }
            DENY -> render(0.18) { t -> saw(a.next(sweep(150.0, 95.0, t, 0.13))) * env(t, 0.003, 0.06) * 0.35 }
            CHORD -> render(0.2) { t ->
                tri(a.next(523.0)) * env(t, 0.003, 0.04) * 0.4 + tri(b.next(784.0)) * env(t - 0.03, 0.003, 0.05) * 0.35
            }
            COMBO -> render(0.32) { t ->
                square(a.next(988.0)) * env(t, 0.002, 0.04) * 0.18 +
                    tri(b.next(1480.0)) * env(t - 0.06, 0.003, 0.07) * 0.45 +
                    (rnd.nextDouble() * 2 - 1) * env(t - 0.04, 0.002, 0.03) * 0.06
            }
            BOOM -> {
                var lp1 = 0.0
                var lp2 = 0.0
                render(1.1) { t ->
                    val cut = sweep(5000.0, 90.0, t, 1.1)
                    val k = 1 - exp(-2 * PI * cut / RATE)
                    lp1 += k * ((rnd.nextDouble() * 2 - 1) - lp1)
                    lp2 += k * (lp1 - lp2)
                    lp2 * 1.8 * exp(-t * 3.2) + sine(a.next(sweep(150.0, 36.0, t, 0.6))) * env(t, 0.002, 0.18) * 0.85
                }
            }
            POP -> {
                var lp = 0.0
                render(0.32) { t ->
                    val k = 1 - exp(-2 * PI * sweep(3000.0, 160.0, t, 0.3) / RATE)
                    lp += k * ((rnd.nextDouble() * 2 - 1) - lp)
                    lp * 1.4 * exp(-t * 9) + sine(a.next(sweep(220.0, 55.0, t, 0.18))) * env(t, 0.002, 0.06) * 0.6
                }
            }
            WIN -> {
                val steps = intArrayOf(0, 2, 4, 5, 7, 9, 10)
                val oscs = Array(steps.size) { Osc() }
                render(1.4) { t ->
                    var sum = 0.0
                    for (j in steps.indices) {
                        val start = j * 0.075
                        if (t >= start) sum += tri(oscs[j].next(penta(steps[j] + 3))) * env(t - start, 0.004, 0.12) * 0.2
                    }
                    sum + sine(a.next(penta(13))) * env(t - 0.55, 0.01, 0.3) * 0.15
                }
            }
            SECTION -> {
                val steps = intArrayOf(0, 2, 4, 7, 9)
                val oscs = Array(steps.size) { Osc() }
                render(0.75) { t ->
                    var sum = 0.0
                    for (j in steps.indices) {
                        val start = j * 0.055
                        if (t >= start) sum += tri(oscs[j].next(penta(steps[j] + 5))) * env(t - start, 0.003, 0.1) * 0.26
                    }
                    sum + sine(b.next(penta(14))) * env(t - 0.25, 0.01, 0.22) * 0.2
                }
            }
            START -> render(0.36) { t ->
                tri(a.next(sweep(330.0, 660.0, t, 0.2))) * env(t, 0.004, 0.08) * 0.4 +
                    sine(b.next(sweep(660.0, 1320.0, t - 0.09, 0.2))) * env(t - 0.09, 0.004, 0.08) * 0.25
            }
            CLICK -> render(0.06) { t -> tri(a.next(980.0)) * env(t, 0.002, 0.012) * 0.4 }
            else -> render(0.035) { t -> square(a.next(1400.0)) * env(t, 0.001, 0.006) * 0.15 }
        }
    }

    private fun writeWav(file: File, samples: ShortArray) {
        val dataSize = samples.size * 2
        val buf = ByteBuffer.allocate(44 + dataSize).order(ByteOrder.LITTLE_ENDIAN)
        buf.put("RIFF".toByteArray(Charsets.US_ASCII))
        buf.putInt(36 + dataSize)
        buf.put("WAVE".toByteArray(Charsets.US_ASCII))
        buf.put("fmt ".toByteArray(Charsets.US_ASCII))
        buf.putInt(16)
        buf.putShort(1.toShort()) // PCM
        buf.putShort(1.toShort()) // mono
        buf.putInt(RATE)
        buf.putInt(RATE * 2)
        buf.putShort(2.toShort())
        buf.putShort(16.toShort())
        buf.put("data".toByteArray(Charsets.US_ASCII))
        buf.putInt(dataSize)
        for (s in samples) buf.putShort(s)
        FileOutputStream(file).use { it.write(buf.array()) }
    }
}
