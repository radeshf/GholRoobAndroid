package com.pulsesweeper.ui

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Rect
import android.graphics.RectF
import com.pulsesweeper.core.InfiniteField
import com.pulsesweeper.core.LongObjectMap
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/** Everything the renderer needs for one frame. Owned and refilled by the view (no per-frame allocation). */
internal class InfiniteFrame {
    lateinit var field: InfiniteField
    var sprites: TileSprites? = null

    /** On-screen area the world is drawn into. */
    val rect = RectF()

    /** World position (in tiles) shown at the centre of [rect]. */
    var camX = 0.0
    var camY = 0.0
    var tile = 1f
    var now = 0f
    var ready = false
    var over = false

    var hoverHas = false
    var hoverX = 0
    var hoverY = 0
    var cursorHas = false
    var cursorX = 0
    var cursorY = 0
    var pressHas = false
    var pressX = 0
    var pressY = 0
    var pressNeighbors = false

    /** Time the mine was hit (Float.MAX_VALUE while alive); drives the chain-reaction reveal. */
    var lossAt = Float.MAX_VALUE
    var introAt = -100f
    var introX = 0.0
    var introY = 0.0
}

/** Short-lived animation state of one section, so animations need no per-tile storage. */
internal class SectionFx {
    val showAt = FloatArray(64) { OLD }
    val flagAt = FloatArray(64) { OLD }
    val unflagAt = FloatArray(64) { OLD }
    val hintAt = FloatArray(64) { OLD }
    val denyAt = FloatArray(64) { OLD }
    var doneAt = OLD
    var lockedAt = OLD

    companion object {
        const val OLD = -100f
    }
}

/**
 * Draws the endless map. Two level-of-detail paths:
 *  - close up: the same glossy sprites as the classic board, only for tiles on screen;
 *  - zoomed far out: one pixel per tile into a small bitmap that is scaled up, so even a screen
 *    holding tens of thousands of tiles costs one draw call.
 * On top of both, a section grid and a glowing frame + check badge for every completed section.
 */
internal class InfiniteBoardRenderer(private val density: Float) {

    private val fx = LongObjectMap<SectionFx>(64)
    private var busyUntil = 0f

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val bitmapPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val nearestPaint = Paint()
    private val rect = RectF()
    private val dst = RectF()
    private val src = Rect()
    private val path = Path()
    private var lines = FloatArray(256)

    private var ovBitmap: Bitmap? = null
    private var ovPixels = IntArray(0)

    // visible window, filled by computeVisible()
    private var gx0 = 0
    private var gy0 = 0
    private var gx1 = 0
    private var gy1 = 0
    private var sx0 = 0
    private var sy0 = 0
    private var sx1 = 0
    private var sy1 = 0

    fun overviewBelowPx(): Float = OVERVIEW_TILE_DP * density

    // ───────────────────────── animation state ─────────────────────────

    fun reset() {
        fx.clear()
        busyUntil = 0f
    }

    /** Drops finished animation state so memory stays flat during very long runs. */
    fun maintain(now: Float) {
        if (fx.size > 0 && now > busyUntil) fx.clear()
    }

    private fun fxFor(sx: Int, sy: Int, until: Float): SectionFx {
        val k = InfiniteField.sectionKey(sx, sy)
        var s = fx[k]
        if (s == null) {
            s = SectionFx()
            fx.put(k, s)
        }
        if (until > busyUntil) busyUntil = until
        return s
    }

    private fun idx(x: Int, y: Int) = ((y and 7) shl 3) or (x and 7)

    fun markShow(x: Int, y: Int, at: Float) {
        fxFor(x shr 3, y shr 3, at + 1f).showAt[idx(x, y)] = at
    }

    fun markFlag(x: Int, y: Int, at: Float) {
        fxFor(x shr 3, y shr 3, at + 1f).flagAt[idx(x, y)] = at
    }

    fun markUnflag(x: Int, y: Int, at: Float) {
        fxFor(x shr 3, y shr 3, at + 1f).unflagAt[idx(x, y)] = at
    }

    fun markHint(x: Int, y: Int, at: Float) {
        fxFor(x shr 3, y shr 3, at + 1f).hintAt[idx(x, y)] = at
    }

    fun markDeny(x: Int, y: Int, at: Float) {
        fxFor(x shr 3, y shr 3, at + 1f).denyAt[idx(x, y)] = at
    }

    fun markLocked(sx: Int, sy: Int, at: Float) {
        fxFor(sx, sy, at + LOCK_ANIM + 1f).lockedAt = at
    }

    fun markComplete(sx: Int, sy: Int, at: Float) {
        fxFor(sx, sy, at + COMPLETE_ANIM + 1f).doneAt = at
    }

    // ───────────────────────── drawing ─────────────────────────

    fun draw(canvas: Canvas, f: InfiniteFrame) {
        computeVisible(f)
        if (f.tile < overviewBelowPx() || f.sprites == null) drawOverview(canvas, f) else drawTiles(canvas, f)
        drawSections(canvas, f)
    }

    private fun sx(f: InfiniteFrame, wx: Double): Float = f.rect.centerX() + ((wx - f.camX) * f.tile).toFloat()

    private fun sy(f: InfiniteFrame, wy: Double): Float = f.rect.centerY() + ((wy - f.camY) * f.tile).toFloat()

    private fun computeVisible(f: InfiniteFrame) {
        val t = f.tile.toDouble()
        val r = f.rect
        gx0 = floor(f.camX + (r.left - r.centerX()) / t).toInt()
        gx1 = floor(f.camX + (r.right - r.centerX()) / t).toInt()
        gy0 = floor(f.camY + (r.top - r.centerY()) / t).toInt()
        gy1 = floor(f.camY + (r.bottom - r.centerY()) / t).toInt()
        sx0 = gx0 shr 3
        sx1 = gx1 shr 3
        sy0 = gy0 shr 3
        sy1 = gy1 shr 3
    }

    private fun mineDelay(f: InfiniteFrame, gx: Int, gy: Int): Float =
        lossDelay((gx - f.field.explodedX).toFloat(), (gy - f.field.explodedY).toFloat())

    private fun sprite(canvas: Canvas, bmp: Bitmap, cx: Float, cy: Float, full: Float, scale: Float, alpha: Int = 255) {
        if (scale <= 0f || alpha <= 0) return
        val h = full * scale / 2f
        dst.set(cx - h, cy - h, cx + h, cy + h)
        bitmapPaint.alpha = alpha.coerceIn(0, 255)
        canvas.drawBitmap(bmp, null, dst, bitmapPaint)
    }

    // ───────────────────────── close-up tiles ─────────────────────────

    private fun drawTiles(canvas: Canvas, f: InfiniteFrame) {
        val s = f.sprites ?: return
        val field = f.field
        val t = f.tile
        val full = s.full * (t / s.tile)
        val half = t / 2f
        val now = f.now
        val lost = field.status == InfiniteField.Status.LOST
        val introActive = now - f.introAt < INTRO_TOTAL
        val x0 = sx(f, gx0.toDouble())
        val y0 = sy(f, gy0.toDouble())

        for (sy in sy0..sy1) {
            for (sx in sx0..sx1) {
                val st = field.section(sx, sy)
                val rv = st?.revealed ?: 0L
                val fl = st?.flagged ?: 0L
                val mines = field.chunk(sx, sy).mines
                val adj = if (rv != 0L) field.adjacency(sx, sy) else null
                val fxs = fx[InfiniteField.sectionKey(sx, sy)]
                val lyA = max(0, gy0 - sy * 8)
                val lyB = min(7, gy1 - sy * 8)
                val lxA = max(0, gx0 - sx * 8)
                val lxB = min(7, gx1 - sx * 8)
                for (ly in lyA..lyB) {
                    val gy = sy * 8 + ly
                    val cy = y0 + (gy - gy0) * t + half
                    for (lx in lxA..lxB) {
                        val gx = sx * 8 + lx
                        val cx = x0 + (gx - gx0) * t + half
                        val i = (ly shl 3) or lx
                        val bit = 1L shl i

                        var iscale = 1f
                        if (introActive) {
                            val d = hypot((gx - f.introX).toFloat(), (gy - f.introY).toFloat())
                            val intro = (now - f.introAt - d * 0.012f) / INTRO_ANIM
                            if (intro <= 0f) continue
                            iscale = if (intro < 1f) easeOutBack(intro) else 1f
                        }

                        val isMine = (mines and bit) != 0L
                        val isFlag = (fl and bit) != 0L
                        val boom = field.hasExploded && gx == field.explodedX && gy == field.explodedY
                        var revealedAt = SectionFx.OLD
                        var drawRevealed = false
                        if (boom) {
                            drawRevealed = true
                            revealedAt = f.lossAt
                        } else if ((rv and bit) != 0L) {
                            val sa = fxs?.showAt?.get(i) ?: SectionFx.OLD
                            if (now >= sa) {
                                drawRevealed = true
                                revealedAt = sa
                            }
                        } else if (lost && isMine && !isFlag) {
                            val at = f.lossAt + mineDelay(f, gx, gy)
                            if (now >= at) {
                                drawRevealed = true
                                revealedAt = at
                            }
                        }

                        if (drawRevealed) {
                            val rt = (now - revealedAt) / REVEAL_ANIM
                            sprite(canvas, if (boom) s.boom else s.revealed, cx, cy, full, 1f)
                            if (isMine) {
                                val ms = if (rt < 1f) easeOutBack(min(1f, rt * 1.2f))
                                else 1f + (if (boom) sin(now * 10f) * 0.05f else 0f)
                                sprite(canvas, s.mine, cx, cy, full, ms)
                            } else {
                                val a = adj?.get(i)?.toInt() ?: 0
                                val num = s.numbers[a]
                                if (a > 0 && num != null) {
                                    sprite(canvas, num, cx, cy, full, if (rt < 1f) max(0f, easeOutBack(rt)) else 1f)
                                }
                            }
                            if (rt < 1f) {
                                sprite(canvas, s.hidden, cx, cy - rt * t * 0.12f, full, 1f + rt * 0.4f, ((1f - rt) * 255).toInt())
                            }
                            continue
                        }

                        var img = s.hidden
                        val pressed = !isFlag && !f.over && f.pressHas &&
                            ((gx == f.pressX && gy == f.pressY) ||
                                (f.pressNeighbors && abs(gx - f.pressX) <= 1 && abs(gy - f.pressY) <= 1))
                        if (pressed) {
                            img = s.pressed
                        } else if (!f.over && ((f.hoverHas && gx == f.hoverX && gy == f.hoverY) ||
                                (f.cursorHas && gx == f.cursorX && gy == f.cursorY))
                        ) {
                            img = s.hover
                        }
                        sprite(canvas, img, cx, cy, full, iscale)

                        if (f.ready && img === s.hidden) {
                            val wave = sin(now * 2.4f - (gx + gy) * 0.35f)
                            if (wave > 0.8f) sprite(canvas, s.hover, cx, cy, full, iscale, ((wave - 0.8f) * 2.5f * 255).toInt())
                        }

                        if (fxs != null) {
                            val ht = now - fxs.hintAt[i]
                            if (ht < 0.45f) {
                                paint.style = Paint.Style.STROKE
                                paint.strokeWidth = max(density * 1.5f, t * 0.07f)
                                paint.color = Theme.ROSE
                                paint.alpha = ((1f - ht / 0.45f) * 230).toInt()
                                rect.set(cx - half + t * 0.1f, cy - half + t * 0.1f, cx + half - t * 0.1f, cy + half - t * 0.1f)
                                canvas.drawRoundRect(rect, t * 0.18f, t * 0.18f, paint)
                                paint.style = Paint.Style.FILL
                            }
                        }

                        val flagAt = fxs?.flagAt?.get(i) ?: SectionFx.OLD
                        if (isFlag && now >= flagAt) {
                            val ft = (now - flagAt) / 0.42f
                            var fy = cy
                            var swx = 1f
                            val swy: Float
                            if (ft < 1f) {
                                fy = cy - (1f - easeOutBounce(ft)) * t * 0.75f
                                val sq = if (ft > 0.3f && ft < 0.55f) sin(((ft - 0.3f) / 0.25f) * Math.PI.toFloat()) * 0.2f else 0f
                                swx = 1f + sq
                                swy = 1f - sq
                            } else {
                                swy = 1f + sin(now * 3f + i + sx * 5) * 0.025f
                            }
                            val dd = now - (fxs?.denyAt?.get(i) ?: SectionFx.OLD)
                            val flagX = if (dd < 0.3f) cx + sin(dd * 70f) * t * 0.1f * (1f - dd / 0.3f) else cx
                            val base = full * iscale
                            val w = base * swx
                            val h = base * swy
                            val top = fy - base / 2f + ((s.pad + s.tile * 0.78f) / s.full) * (base - h)
                            dst.set(flagX - w / 2f, top, flagX + w / 2f, top + h)
                            bitmapPaint.alpha = 255
                            canvas.drawBitmap(s.flag, null, dst, bitmapPaint)
                            if (lost && !isMine && now >= f.lossAt + CROSS_DELAY) {
                                sprite(canvas, s.cross, cx, cy, full, min(1f, (now - f.lossAt - CROSS_DELAY) / 0.2f))
                            }
                        } else if (!isFlag && fxs != null) {
                            val ut = (now - fxs.unflagAt[i]) / 0.22f
                            if (ut >= 0f && ut < 1f) {
                                sprite(canvas, s.flag, cx, cy - ut * t * 0.35f, full, 1f - ut * 0.4f, ((1f - ut) * 255).toInt())
                            }
                        }
                    }
                }
            }
        }
    }

    // ───────────────────────── zoomed-out overview ─────────────────────────

    private fun drawOverview(canvas: Canvas, f: InfiniteFrame) {
        val field = f.field
        val w = gx1 - gx0 + 1
        val h = gy1 - gy0 + 1
        if (w <= 0 || h <= 0 || w.toLong() * h > MAX_OVERVIEW_PIXELS) return
        if (ovPixels.size < w * h) ovPixels = IntArray(w * h)
        var bmp = ovBitmap
        if (bmp == null || bmp.width < w || bmp.height < h) {
            bmp?.recycle()
            bmp = Bitmap.createBitmap(w + 32, h + 32, Bitmap.Config.ARGB_8888)
            ovBitmap = bmp
        }
        val px = ovPixels
        val now = f.now
        val lost = field.status == InfiniteField.Status.LOST

        for (sy in sy0..sy1) {
            for (sx in sx0..sx1) {
                val st = field.section(sx, sy)
                val rv = st?.revealed ?: 0L
                val fl = st?.flagged ?: 0L
                val done = st?.complete == true
                val locked = st?.locked == true
                val mines = field.chunk(sx, sy).mines
                val adj = if (rv != 0L) field.adjacency(sx, sy) else null
                val lyA = max(0, gy0 - sy * 8)
                val lyB = min(7, gy1 - sy * 8)
                val lxA = max(0, gx0 - sx * 8)
                val lxB = min(7, gx1 - sx * 8)
                for (ly in lyA..lyB) {
                    val gy = sy * 8 + ly
                    val row = (gy - gy0) * w
                    for (lx in lxA..lxB) {
                        val gx = sx * 8 + lx
                        val i = (ly shl 3) or lx
                        val bit = 1L shl i
                        var c: Int
                        if (field.hasExploded && gx == field.explodedX && gy == field.explodedY) {
                            c = OV_BOOM
                        } else if ((rv and bit) != 0L) {
                            val a = adj?.get(i)?.toInt() ?: 0
                            c = if (a == 0) OV_REVEALED else OV_NUMBERS[a]
                            if (done) c = mix(c, Theme.TEAL, 80)
                        } else if ((fl and bit) != 0L) {
                            c = OV_FLAG
                            if (lost && (mines and bit) == 0L && now >= f.lossAt + CROSS_DELAY) c = OV_BOOM
                        } else if (lost && (mines and bit) != 0L && now >= f.lossAt + mineDelay(f, gx, gy)) {
                            c = OV_MINE
                        } else {
                            c = if (((gx + gy) and 1) == 0) OV_HIDDEN_A else OV_HIDDEN_B
                        }
                        if (locked && c != OV_FLAG) c = mix(c, Theme.ROSE, 90)
                        px[row + gx - gx0] = c
                    }
                }
            }
        }
        bmp.setPixels(px, 0, w, 0, 0, w, h)
        src.set(0, 0, w, h)
        dst.set(sx(f, gx0.toDouble()), sy(f, gy0.toDouble()), sx(f, (gx1 + 1).toDouble()), sy(f, (gy1 + 1).toDouble()))
        canvas.drawBitmap(bmp, src, dst, nearestPaint)
    }

    // ───────────────────────── sections: grid + completed highlight ─────────────────────────

    private fun drawSections(canvas: Canvas, f: InfiniteFrame) {
        val t = f.tile
        val sec = t * 8f
        val r = f.rect
        val overview = t < overviewBelowPx()

        if (sec >= density * 12f) {
            val nv = sx1 - sx0 + 2
            val nh = sy1 - sy0 + 2
            val need = (nv + nh) * 4
            if (lines.size < need) lines = FloatArray(need + 64)
            var n = 0
            for (k in 0 until nv) {
                val x = sx(f, ((sx0 + k) * 8).toDouble())
                lines[n++] = x; lines[n++] = r.top; lines[n++] = x; lines[n++] = r.bottom
            }
            for (k in 0 until nh) {
                val y = sy(f, ((sy0 + k) * 8).toDouble())
                lines[n++] = r.left; lines[n++] = y; lines[n++] = r.right; lines[n++] = y
            }
            // Section borders: a soft wide glow under a bright crisp line, so the 8x8 blocks read at any zoom.
            val lw = max(1.5f, density * (if (overview) 1.4f else 2.2f))
            paint.style = Paint.Style.STROKE
            paint.color = SECTION_LINE
            paint.strokeWidth = lw * 3.2f
            paint.alpha = if (overview) 45 else 55
            canvas.drawLines(lines, 0, n, paint)
            paint.strokeWidth = lw
            paint.alpha = if (overview) 200 else 230
            canvas.drawLines(lines, 0, n, paint)
            paint.style = Paint.Style.FILL
        }

        for (sy in sy0..sy1) {
            for (sx in sx0..sx1) {
                val st = f.field.section(sx, sy) ?: continue
                if (st.locked) drawLocked(canvas, f, sx, sy, overview) else if (st.complete) drawComplete(canvas, f, sx, sy, overview)
            }
        }
    }

    private fun drawComplete(canvas: Canvas, f: InfiniteFrame, sx: Int, sy: Int, overview: Boolean) {
        val t = f.tile
        val sec = t * 8f
        val left = sx(f, (sx * 8).toDouble())
        val top = sy(f, (sy * 8).toDouble())
        val now = f.now
        val doneAt = fx[InfiniteField.sectionKey(sx, sy)]?.doneAt ?: SectionFx.OLD
        val age = now - doneAt
        if (age < 0f) return // the reveal wave has not reached this section yet
        val radius = min(sec * 0.05f, density * 10f)
        val bw = (t * 0.1f).coerceIn(density * 1.5f, density * 4f)

        rect.set(left, top, left + sec, top + sec)
        if (!overview) {
            paint.style = Paint.Style.FILL
            paint.color = Theme.TEAL
            paint.alpha = 26
            canvas.drawRoundRect(rect, radius, radius, paint)
        }
        // glow + crisp frame
        rect.inset(bw / 2f, bw / 2f)
        paint.style = Paint.Style.STROKE
        paint.color = Theme.TEAL
        paint.strokeWidth = bw * 3.2f
        paint.alpha = if (age in 0f..COMPLETE_ANIM) 90 else 46
        canvas.drawRoundRect(rect, radius, radius, paint)
        paint.strokeWidth = bw
        paint.alpha = 235
        canvas.drawRoundRect(rect, radius, radius, paint)

        // "just completed" celebration: bright flash + two expanding rings
        if (age in 0f..COMPLETE_ANIM) {
            val p = age / COMPLETE_ANIM
            val q = 1f - p
            paint.style = Paint.Style.FILL
            paint.color = Color.WHITE
            paint.alpha = (q * q * 110).toInt()
            rect.set(left, top, left + sec, top + sec)
            canvas.drawRoundRect(rect, radius, radius, paint)
            paint.style = Paint.Style.STROKE
            for (ring in 0 until 2) {
                val rp = ((p - ring * 0.18f) / (1f - ring * 0.18f)).coerceIn(0f, 1f)
                if (rp <= 0f || rp >= 1f) continue
                val grow = rp * sec * (0.32f + ring * 0.2f)
                rect.set(left - grow, top - grow, left + sec + grow, top + sec + grow)
                paint.color = if (ring == 0) Theme.TEAL else Theme.CYAN
                paint.strokeWidth = max(density * 1.5f, (1f - rp) * density * 5f)
                paint.alpha = ((1f - rp) * 220).toInt()
                canvas.drawRoundRect(rect, radius + grow, radius + grow, paint)
            }
            paint.style = Paint.Style.FILL
        }

        // check badge: big and centred when zoomed out, small on the corner when close
        if (overview) {
            if (sec >= density * 22f) {
                val size = min(sec * 0.6f, density * 46f)
                drawCheck(canvas, left + sec / 2f, top + sec / 2f, size, 150, false)
            }
        } else {
            val br = (t * 0.42f).coerceIn(density * 9f, density * 14f)
            val pop = if (age in 0f..0.4f) easeOutBack(age / 0.4f) else 1f
            drawCheck(canvas, left + sec - br * 0.35f, top + br * 0.35f, br * 2f * pop, 255, true)
        }
    }

    // ───────────────────────── locked sections ─────────────────────────

    /**
     * A locked section gets: a dim + rose tint (it is frozen), a rose SQUARE frame, a short flash when it
     * locks, and a 3x3 neighbourhood map in its centre: the middle cell is the lock, the eight around it
     * show the status of the surrounding sections (see [statusColor]).
     */
    private fun drawLocked(canvas: Canvas, f: InfiniteFrame, sx: Int, sy: Int, overview: Boolean) {
        val t = f.tile
        val sec = t * 8f
        val left = sx(f, (sx * 8).toDouble())
        val top = sy(f, (sy * 8).toDouble())
        val age = f.now - (fx[InfiniteField.sectionKey(sx, sy)]?.lockedAt ?: SectionFx.OLD)
        val radius = min(sec * 0.05f, density * 10f)
        val bw = (t * 0.1f).coerceIn(density * 1.5f, density * 4f)

        rect.set(left, top, left + sec, top + sec)
        if (!overview) {
            paint.style = Paint.Style.FILL
            paint.color = 0xFF14040C.toInt()
            paint.alpha = 120
            canvas.drawRoundRect(rect, radius, radius, paint)
            paint.color = Theme.ROSE
            paint.alpha = 30
            canvas.drawRoundRect(rect, radius, radius, paint)
        }
        // the square frame (glow + crisp line)
        rect.inset(bw / 2f, bw / 2f)
        paint.style = Paint.Style.STROKE
        paint.color = Theme.ROSE
        paint.strokeWidth = bw * 3.2f
        paint.alpha = 50
        canvas.drawRoundRect(rect, radius, radius, paint)
        paint.strokeWidth = bw
        paint.alpha = 240
        canvas.drawRoundRect(rect, radius, radius, paint)

        // "just locked" flash + one expanding square
        if (age in 0f..LOCK_ANIM) {
            val p = age / LOCK_ANIM
            val q = 1f - p
            paint.style = Paint.Style.FILL
            paint.color = Theme.ROSE
            paint.alpha = (q * q * 130).toInt()
            rect.set(left, top, left + sec, top + sec)
            canvas.drawRoundRect(rect, radius, radius, paint)
            val grow = p * sec * 0.25f
            rect.set(left - grow, top - grow, left + sec + grow, top + sec + grow)
            paint.style = Paint.Style.STROKE
            paint.strokeWidth = max(density * 1.5f, q * density * 5f)
            paint.alpha = (q * 220).toInt()
            canvas.drawRoundRect(rect, radius + grow, radius + grow, paint)
            paint.style = Paint.Style.FILL
        }
        drawNeighbourhood(canvas, f, sx, sy, left + sec / 2f, top + sec / 2f, sec)
    }

    /** Colour of a section's status square: teal = complete, rose = locked, amber = being played, violet = untouched. */
    private fun statusColor(s: InfiniteField.SectionStatus): Int = when (s) {
        InfiniteField.SectionStatus.COMPLETE -> Theme.TEAL
        InfiniteField.SectionStatus.LOCKED -> Theme.ROSE
        InfiniteField.SectionStatus.IN_PROGRESS -> Theme.AMBER
        InfiniteField.SectionStatus.UNTOUCHED -> 0x55A78BFA
    }

    private fun drawNeighbourhood(canvas: Canvas, f: InfiniteFrame, sx: Int, sy: Int, cx: Float, cy: Float, sec: Float) {
        if (sec < density * 36f) {
            // too small for a map: only the lock
            drawLock(canvas, cx, cy, min(sec * 0.55f, density * 26f))
            return
        }
        val cell = min(sec / 6f, density * 18f)
        val gap = cell * 0.18f
        val total = cell * 3f + gap * 2f
        val ox = cx - total / 2f
        val oy = cy - total / 2f
        val pad = gap * 2f
        rect.set(ox - pad, oy - pad, ox + total + pad, oy + total + pad)
        paint.style = Paint.Style.FILL
        paint.color = 0xFF07051A.toInt()
        paint.alpha = 215
        canvas.drawRoundRect(rect, cell * 0.35f, cell * 0.35f, paint)
        for (dy in -1..1) {
            for (dx in -1..1) {
                val x0 = ox + (dx + 1) * (cell + gap)
                val y0 = oy + (dy + 1) * (cell + gap)
                rect.set(x0, y0, x0 + cell, y0 + cell)
                paint.style = Paint.Style.FILL
                if (dx == 0 && dy == 0) {
                    paint.color = Theme.ROSE
                    paint.alpha = 60
                    canvas.drawRoundRect(rect, cell * 0.2f, cell * 0.2f, paint)
                    drawLock(canvas, rect.centerX(), rect.centerY(), cell * 0.95f)
                } else {
                    paint.color = statusColor(f.field.sectionStatus(sx + dx, sy + dy))
                    paint.alpha = 235
                    canvas.drawRoundRect(rect, cell * 0.2f, cell * 0.2f, paint)
                }
            }
        }
    }

    private fun drawLock(canvas: Canvas, cx: Float, cy: Float, size: Float) {
        val r = size / 2f
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = max(1.5f, r * 0.22f)
        paint.strokeCap = Paint.Cap.ROUND
        paint.color = 0xFFFFE4E6.toInt()
        paint.alpha = 255
        dst.set(cx - r * 0.38f, cy - r * 0.78f, cx + r * 0.38f, cy + r * 0.1f)
        canvas.drawArc(dst, 180f, 180f, false, paint)
        canvas.drawLine(cx - r * 0.38f, cy - r * 0.34f, cx - r * 0.38f, cy + r * 0.02f, paint)
        canvas.drawLine(cx + r * 0.38f, cy - r * 0.34f, cx + r * 0.38f, cy + r * 0.02f, paint)
        paint.style = Paint.Style.FILL
        dst.set(cx - r * 0.62f, cy - r * 0.05f, cx + r * 0.62f, cy + r * 0.72f)
        canvas.drawRoundRect(dst, r * 0.16f, r * 0.16f, paint)
        paint.color = 0xFF14040C.toInt()
        canvas.drawCircle(cx, cy + r * 0.3f, r * 0.11f, paint)
        paint.strokeCap = Paint.Cap.BUTT
    }

    private fun drawCheck(canvas: Canvas, cx: Float, cy: Float, size: Float, alpha: Int, badge: Boolean) {
        if (size <= 0f) return
        val r = size / 2f
        paint.style = Paint.Style.FILL
        if (badge) {
            paint.color = Theme.TEAL
            paint.alpha = alpha
            canvas.drawCircle(cx, cy, r, paint)
            paint.style = Paint.Style.STROKE
            paint.strokeWidth = max(1f, r * 0.12f)
            paint.color = 0xFF07051A.toInt()
            paint.alpha = 90
            canvas.drawCircle(cx, cy, r, paint)
        }
        path.reset()
        path.moveTo(cx - r * 0.42f, cy + r * 0.02f)
        path.lineTo(cx - r * 0.1f, cy + r * 0.34f)
        path.lineTo(cx + r * 0.46f, cy - r * 0.3f)
        paint.style = Paint.Style.STROKE
        paint.strokeCap = Paint.Cap.ROUND
        paint.strokeJoin = Paint.Join.ROUND
        paint.strokeWidth = max(1.5f, r * (if (badge) 0.26f else 0.22f))
        paint.color = if (badge) 0xFF07051A.toInt() else Theme.TEAL
        paint.alpha = if (badge) 255 else alpha
        canvas.drawPath(path, paint)
        paint.style = Paint.Style.FILL
        paint.strokeCap = Paint.Cap.BUTT
        paint.strokeJoin = Paint.Join.MITER
    }

    companion object {
        /** Below this tile size (dp) the map is drawn as a one-pixel-per-tile overview. */
        const val OVERVIEW_TILE_DP = 13f
        const val COMPLETE_ANIM = 1.5f
        const val LOCK_ANIM = 1.2f

        /** Colour of the 8x8 section borders. */
        private const val SECTION_LINE = 0xFFC4B5FD.toInt()
        private const val REVEAL_ANIM = 0.26f
        private const val INTRO_ANIM = 0.38f
        private const val INTRO_TOTAL = 1.8f
        private const val CROSS_DELAY = 1.7f

        /** Seconds after the blast at which a mine [dx], [dy] tiles away pops (chain reaction). */
        fun lossDelay(dx: Float, dy: Float): Float = 0.5f + min(1.0f, hypot(dx, dy) * 0.04f)
        private const val MAX_OVERVIEW_PIXELS = 400_000L

        private const val OV_REVEALED = 0xFF0C0A24.toInt()
        private const val OV_FLAG = 0xFFFF4F9A.toInt()
        private const val OV_MINE = 0xFFFB7185.toInt()
        private const val OV_BOOM = 0xFFFF3B3B.toInt()
        private const val OV_HIDDEN_A = 0xFF4E3EC9.toInt()
        private const val OV_HIDDEN_B = 0xFF4636BC.toInt()
        private val OV_NUMBERS = IntArray(9) { n ->
            if (n == 0) OV_REVEALED else mix(Theme.NUMBER_COLORS[n], OV_REVEALED, 40)
        }

        /** Mixes [b] into [a] by [k]/256. */
        private fun mix(a: Int, b: Int, k: Int): Int {
            val ik = 256 - k
            val r = (Color.red(a) * ik + Color.red(b) * k) shr 8
            val g = (Color.green(a) * ik + Color.green(b) * k) shr 8
            val bl = (Color.blue(a) * ik + Color.blue(b) * k) shr 8
            return Color.argb(255, r, g, bl)
        }
    }
}
