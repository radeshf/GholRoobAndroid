package com.pulsesweeper.fx

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.random.Random

/**
 * Allocation-free particle pool (struct-of-arrays). Live particles occupy [0, alive) and dead
 * ones are swap-removed, so update/draw never allocate — no GC hitches at 60fps.
 */
class ParticleSystem(private val capacity: Int = 900, private val density: Float = 1f) {

    companion object {
        const val SQUARE = 0
        const val SPARK = 1
        const val GLOW = 2
        const val RING = 3
        const val CONFETTI = 4
        const val SMOKE = 5
    }

    private val type = IntArray(capacity)
    private val x = FloatArray(capacity)
    private val y = FloatArray(capacity)
    private val vx = FloatArray(capacity)
    private val vy = FloatArray(capacity)
    private val life = FloatArray(capacity)
    private val maxLife = FloatArray(capacity)
    private val size = FloatArray(capacity)
    private val size2 = FloatArray(capacity)
    private val color = IntArray(capacity)
    private val rot = FloatArray(capacity)
    private val spin = FloatArray(capacity)
    private val gravity = FloatArray(capacity)
    private val drag = FloatArray(capacity)

    var alive = 0
        private set

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { strokeCap = Paint.Cap.ROUND }

    /** Spin is in degrees/second; positions/velocities are in px and px/s. */
    fun spawn(
        kind: Int, px: Float, py: Float, pvx: Float, pvy: Float, lifeSec: Float, sz: Float, c: Int,
        g: Float = 0f, d: Float = 0f, vr: Float = 0f, sz2: Float = 0f,
    ) {
        if (alive >= capacity) return
        val i = alive++
        type[i] = kind
        x[i] = px
        y[i] = py
        vx[i] = pvx
        vy[i] = pvy
        life[i] = lifeSec
        maxLife[i] = lifeSec
        size[i] = sz
        size2[i] = sz2
        color[i] = c
        rot[i] = Random.nextFloat() * 360f
        spin[i] = vr
        gravity[i] = g
        drag[i] = d
    }

    fun update(dt: Float) {
        var i = alive - 1
        while (i >= 0) {
            life[i] -= dt
            if (life[i] <= 0f) {
                removeAt(i)
            } else {
                if (drag[i] > 0f) {
                    val k = (1f - drag[i] * dt).coerceAtLeast(0f)
                    vx[i] *= k
                    vy[i] *= k
                }
                vy[i] += gravity[i] * dt
                x[i] += vx[i] * dt
                y[i] += vy[i] * dt
                rot[i] += spin[i] * dt
            }
            i--
        }
    }

    private fun removeAt(i: Int) {
        val last = --alive
        if (i == last) return
        type[i] = type[last]; x[i] = x[last]; y[i] = y[last]; vx[i] = vx[last]; vy[i] = vy[last]
        life[i] = life[last]; maxLife[i] = maxLife[last]; size[i] = size[last]; size2[i] = size2[last]
        color[i] = color[last]; rot[i] = rot[last]; spin[i] = spin[last]
        gravity[i] = gravity[last]; drag[i] = drag[last]
    }

    fun clear() {
        alive = 0
    }

    fun draw(canvas: Canvas) {
        for (i in 0 until alive) {
            val a = (life[i] / maxLife[i]).coerceIn(0f, 1f)
            val base = Color.alpha(color[i]) / 255f
            paint.color = color[i]
            when (type[i]) {
                SQUARE -> {
                    paint.style = Paint.Style.FILL
                    paint.alpha = (255 * base * min(1f, a * 1.8f)).toInt()
                    val h = size[i] * (0.35f + 0.65f * a) * 0.5f
                    canvas.save()
                    canvas.rotate(rot[i], x[i], y[i])
                    canvas.drawRect(x[i] - h, y[i] - h, x[i] + h, y[i] + h, paint)
                    canvas.restore()
                }
                CONFETTI -> {
                    paint.style = Paint.Style.FILL
                    paint.alpha = (255 * base * min(1f, a * 3f)).toInt()
                    val hw = size[i] * 0.5f
                    val flip = abs(cos(Math.toRadians(rot[i] * 1.7).toFloat()))
                    val hh = size[i] * 0.3f * flip + 0.6f
                    canvas.save()
                    canvas.rotate(rot[i], x[i], y[i])
                    canvas.drawRect(x[i] - hw, y[i] - hh, x[i] + hw, y[i] + hh, paint)
                    canvas.restore()
                }
                SMOKE -> {
                    paint.style = Paint.Style.FILL
                    paint.alpha = (255 * base * a * 0.32f).toInt()
                    canvas.drawCircle(x[i], y[i], size[i] + (size2[i] - size[i]) * (1f - a), paint)
                }
                SPARK -> {
                    paint.style = Paint.Style.STROKE
                    paint.strokeWidth = max(0.6f * density, size[i] * a)
                    paint.alpha = (255 * base * a).toInt()
                    canvas.drawLine(x[i], y[i], x[i] - vx[i] * 0.04f, y[i] - vy[i] * 0.04f, paint)
                }
                GLOW -> {
                    paint.style = Paint.Style.FILL
                    paint.alpha = (255 * base * a * 0.5f).toInt()
                    canvas.drawCircle(x[i], y[i], size[i] * (0.45f + 0.55f * a), paint)
                }
                RING -> {
                    val k = 1f - a
                    val e = 1f - (1f - k) * (1f - k) * (1f - k)
                    paint.style = Paint.Style.STROKE
                    paint.strokeWidth = max(0.6f * density, 3f * density * a)
                    paint.alpha = (255 * base * a).toInt()
                    canvas.drawCircle(x[i], y[i], size[i] + (size2[i] - size[i]) * e, paint)
                }
            }
        }
    }
}
