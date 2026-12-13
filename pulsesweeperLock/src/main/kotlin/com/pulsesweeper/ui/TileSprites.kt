package com.pulsesweeper.ui

import android.graphics.Bitmap
import android.graphics.BlurMaskFilter
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.sin

/**
 * Pre-rendered tile bitmaps with glows baked in (software canvas supports blur + shadow layers),
 * so a frame is just a few hundred cheap drawBitmap calls.
 */
internal class TileSprites(val tile: Int) {
    val pad: Int = max(2, (tile * 0.32f).toInt())
    val full: Int = tile + pad * 2

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val rect = RectF()
    private val numberTypeface: Typeface = Typeface.create("sans-serif-black", Typeface.NORMAL)

    val hidden: Bitmap = make {
        drawRaised(it, Theme.TILE_TOP, Theme.TILE_BOTTOM, Theme.TILE_SIDE, 0xBFC4B5FD.toInt(), 0.16f, false, 0, 0)
    }
    val hover: Bitmap = make {
        drawRaised(
            it, Theme.TILE_HOVER_TOP, Theme.TILE_HOVER_BOTTOM, 0xFF22195E.toInt(), 0xF2A5F3FC.toInt(), 0.22f,
            false, 0x6622D3EE, 0xE667E8F9.toInt(),
        )
    }
    val pressed: Bitmap = make {
        drawRaised(it, 0xFF30247F.toInt(), 0xFF4433AD.toInt(), Theme.TILE_SIDE, 0x40C4B5FD, 0.04f, true, 0, 0)
    }
    val revealed: Bitmap = make { drawRevealed(it, false) }
    val boom: Bitmap = make { drawRevealed(it, true) }
    val numbers: Array<Bitmap?> = Array(9) { n -> if (n == 0) null else make { c -> drawNumber(c, n) } }
    val flag: Bitmap = make { drawFlag(it) }
    val mine: Bitmap = make { drawMine(it) }
    val cross: Bitmap = make { drawCross(it) }

    private fun make(draw: (Canvas) -> Unit): Bitmap {
        val bmp = Bitmap.createBitmap(full, full, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        c.translate(pad.toFloat(), pad.toFloat())
        draw(c)
        return bmp
    }

    private fun resetPaint() {
        paint.reset()
        paint.isAntiAlias = true
        paint.style = Paint.Style.FILL
    }

    private fun drawRaised(
        c: Canvas, top: Int, bottom: Int, side: Int, rim: Int, gloss: Float,
        pressed: Boolean, glow: Int, outline: Int,
    ) {
        val s = tile.toFloat()
        val g = max(1f, s * 0.055f)
        val r = s * 0.2f
        val depth = max(1.5f, s * 0.075f)
        val w = s - g * 2
        val bodyH = w - depth
        val lift = if (pressed) depth * 0.8f else 0f
        resetPaint()
        if (glow != 0) {
            paint.color = glow
            paint.maskFilter = BlurMaskFilter(s * 0.28f, BlurMaskFilter.Blur.NORMAL)
            rect.set(g, g, g + w, g + w)
            c.drawRoundRect(rect, r, r, paint)
            paint.maskFilter = null
        }
        paint.color = side
        rect.set(g, g + depth, g + w, g + w)
        c.drawRoundRect(rect, r, r, paint)

        val y = g + lift
        paint.shader = LinearGradient(0f, y, 0f, y + bodyH, top, bottom, Shader.TileMode.CLAMP)
        rect.set(g, y, g + w, y + bodyH)
        c.drawRoundRect(rect, r, r, paint)
        paint.shader = null

        val clip = Path().apply { addRoundRect(RectF(g, y, g + w, y + bodyH), r, r, Path.Direction.CW) }
        c.save()
        c.clipPath(clip)
        paint.shader = LinearGradient(
            0f, y, 0f, y + bodyH * 0.55f,
            Color.argb((gloss * 255).toInt(), 255, 255, 255), Color.TRANSPARENT, Shader.TileMode.CLAMP,
        )
        c.drawRect(g, y, g + w, y + bodyH * 0.55f, paint)
        paint.shader = null
        paint.color = rim
        c.drawRect(g, y, g + w, y + max(1f, s * 0.045f), paint)
        c.restore()

        if (outline != 0) {
            val lw = max(1f, s * 0.045f)
            paint.style = Paint.Style.STROKE
            paint.strokeWidth = lw
            paint.color = outline
            rect.set(g + lw / 2, y + lw / 2, g + w - lw / 2, y + bodyH - lw / 2)
            c.drawRoundRect(rect, r, r, paint)
            paint.style = Paint.Style.FILL
        }
    }

    private fun drawRevealed(c: Canvas, boom: Boolean) {
        val s = tile.toFloat()
        val g = max(1f, s * 0.055f)
        val r = s * 0.18f
        val w = s - g * 2
        resetPaint()
        rect.set(g, g, g + w, g + w)
        if (boom) {
            paint.maskFilter = BlurMaskFilter(s * 0.3f, BlurMaskFilter.Blur.NORMAL)
            paint.color = 0xAAFF3B5C.toInt()
            c.drawRoundRect(rect, r, r, paint)
            paint.maskFilter = null
            paint.shader = RadialGradient(
                s / 2, s / 2, s * 0.62f,
                intArrayOf(0xFFFFB86B.toInt(), 0xFFF43F5E.toInt(), 0xFF4C0519.toInt()),
                floatArrayOf(0f, 0.45f, 1f), Shader.TileMode.CLAMP,
            )
            c.drawRoundRect(rect, r, r, paint)
            paint.shader = null
            return
        }
        paint.shader = LinearGradient(0f, g, 0f, g + w, 0xFF0A0820.toInt(), 0xFF17133D.toInt(), Shader.TileMode.CLAMP)
        c.drawRoundRect(rect, r, r, paint)
        paint.shader = null
        c.save()
        c.clipPath(Path().apply { addRoundRect(RectF(rect), r, r, Path.Direction.CW) })
        paint.color = 0x66000000
        c.drawRect(g, g, g + w, g + max(1f, s * 0.07f), paint)
        c.restore()
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = max(1f, s * 0.03f)
        paint.color = 0x388B5CF6
        rect.inset(0.5f, 0.5f)
        c.drawRoundRect(rect, r, r, paint)
    }

    private fun drawNumber(c: Canvas, n: Int) {
        val s = tile.toFloat()
        val color = Theme.NUMBER_COLORS[n]
        resetPaint()
        paint.typeface = numberTypeface
        paint.textAlign = Paint.Align.CENTER
        paint.textSize = s * 0.62f
        paint.color = color
        val y = s / 2f - (paint.ascent() + paint.descent()) / 2f
        paint.setShadowLayer(s * 0.25f, 0f, 0f, color)
        c.drawText(n.toString(), s / 2f, y, paint)
        paint.clearShadowLayer()
        c.drawText(n.toString(), s / 2f, y, paint)
    }

    private fun drawFlag(c: Canvas) {
        val s = tile.toFloat()
        resetPaint()
        paint.color = 0xFFC4B5FD.toInt()
        rect.set(s * 0.29f, s * 0.72f, s * 0.65f, s * 0.81f)
        c.drawRoundRect(rect, s * 0.045f, s * 0.045f, paint)
        paint.style = Paint.Style.STROKE
        paint.strokeCap = Paint.Cap.ROUND
        paint.strokeWidth = max(1.5f, s * 0.075f)
        paint.color = 0xFFEDE9FE.toInt()
        c.drawLine(s * 0.43f, s * 0.22f, s * 0.43f, s * 0.74f, paint)
        paint.style = Paint.Style.FILL
        val pennant = Path().apply {
            moveTo(s * 0.46f, s * 0.17f)
            quadTo(s * 0.64f, s * 0.24f, s * 0.81f, s * 0.33f)
            quadTo(s * 0.64f, s * 0.41f, s * 0.46f, s * 0.5f)
            close()
        }
        paint.setShadowLayer(s * 0.25f, 0f, 0f, 0xFFFF3D8B.toInt())
        paint.shader = LinearGradient(
            s * 0.45f, s * 0.18f, s * 0.8f, s * 0.5f, 0xFFFF2F86.toInt(), 0xFFFFA3D1.toInt(), Shader.TileMode.CLAMP,
        )
        c.drawPath(pennant, paint)
        paint.shader = null
        paint.clearShadowLayer()
    }

    private fun drawMine(c: Canvas) {
        val s = tile.toFloat()
        val cx = s / 2f
        val cy = s / 2f
        val r = s * 0.2f
        resetPaint()
        paint.shader = RadialGradient(cx, cy, s * 0.55f, 0x8CFF3C64.toInt(), 0x00FF3C64, Shader.TileMode.CLAMP)
        c.drawCircle(cx, cy, s * 0.55f, paint)
        paint.shader = null
        paint.style = Paint.Style.STROKE
        paint.strokeCap = Paint.Cap.ROUND
        paint.strokeWidth = max(1.5f, s * 0.07f)
        paint.color = 0xFFFDA4AF.toInt()
        for (k in 0 until 8) {
            val a = k * PI / 4
            val ca = cos(a).toFloat()
            val sa = sin(a).toFloat()
            c.drawLine(cx + ca * r * 0.6f, cy + sa * r * 0.6f, cx + ca * s * 0.34f, cy + sa * s * 0.34f, paint)
        }
        paint.style = Paint.Style.FILL
        paint.shader = RadialGradient(
            cx - r * 0.4f, cy - r * 0.4f, r * 1.3f, 0xFF5B4B8F.toInt(), 0xFF0C0A1D.toInt(), Shader.TileMode.CLAMP,
        )
        c.drawCircle(cx, cy, r, paint)
        paint.shader = null
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = max(1f, s * 0.035f)
        paint.color = 0xFFFB7185.toInt()
        c.drawCircle(cx, cy, r, paint)
        paint.style = Paint.Style.FILL
        paint.color = 0xFFFF2D55.toInt()
        paint.setShadowLayer(s * 0.2f, 0f, 0f, 0xFFFF2D55.toInt())
        c.drawCircle(cx, cy, r * 0.38f, paint)
        paint.clearShadowLayer()
        paint.color = 0xE6FFFFFF.toInt()
        c.drawCircle(cx - r * 0.45f, cy - r * 0.45f, r * 0.18f, paint)
    }

    private fun drawCross(c: Canvas) {
        val s = tile.toFloat()
        resetPaint()
        paint.style = Paint.Style.STROKE
        paint.strokeCap = Paint.Cap.ROUND
        paint.strokeWidth = max(2f, s * 0.1f)
        paint.color = 0xFFFF4D6D.toInt()
        paint.setShadowLayer(s * 0.2f, 0f, 0f, 0xFFFF4D6D.toInt())
        c.drawLine(s * 0.22f, s * 0.22f, s * 0.78f, s * 0.78f, paint)
        c.drawLine(s * 0.78f, s * 0.22f, s * 0.22f, s * 0.78f, paint)
        paint.clearShadowLayer()
    }
}
