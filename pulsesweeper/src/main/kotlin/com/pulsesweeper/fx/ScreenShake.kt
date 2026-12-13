package com.pulsesweeper.fx

import kotlin.math.sin

/**
 * Trauma-based screen shake: shake = trauma², trauma decays linearly.
 * Layered sines give smooth pseudo-noise without allocations.
 */
class ScreenShake {
    var trauma = 0f
        private set
    var offsetX = 0f
        private set
    var offsetY = 0f
        private set
    /** Degrees. */
    var rotation = 0f
        private set

    private var time = 0f

    fun add(amount: Float) {
        trauma = (trauma + amount).coerceIn(0f, 1f)
    }

    fun set(amount: Float) {
        trauma = amount.coerceIn(0f, 1f)
    }

    fun update(dt: Float, maxOffsetPx: Float) {
        time += dt
        trauma = (trauma - dt * 1.5f).coerceAtLeast(0f)
        val s = trauma * trauma
        val t = time * 38f
        offsetX = maxOffsetPx * s * (sin(t * 1.13f) * 0.6f + sin(t * 2.71f + 1.7f) * 0.4f)
        offsetY = maxOffsetPx * s * (sin(t * 1.37f + 4.1f) * 0.6f + sin(t * 3.11f + 0.3f) * 0.4f)
        rotation = 1.7f * s * sin(t * 0.93f + 2.2f)
    }

    fun reset() {
        trauma = 0f
        offsetX = 0f
        offsetY = 0f
        rotation = 0f
    }
}
