package com.pulsesweeper.ui

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.os.Build
import android.util.AttributeSet
import android.view.Choreographer
import android.view.InputDevice
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.View
import android.view.ViewConfiguration
import com.pulsesweeper.GameResult
import com.pulsesweeper.PulseSweeperConfig
import com.pulsesweeper.PulseSweeperListener
import com.pulsesweeper.core.Difficulty
import com.pulsesweeper.core.InfiniteField
import com.pulsesweeper.core.Minefield
import com.pulsesweeper.core.ScoreKeeper
import com.pulsesweeper.data.HighScore
import com.pulsesweeper.data.HighScoreStore
import com.pulsesweeper.data.InfiniteSession
import com.pulsesweeper.data.InfiniteStore
import com.pulsesweeper.data.SettingsStore
import com.pulsesweeper.fx.Haptics
import com.pulsesweeper.fx.ParticleSystem
import com.pulsesweeper.fx.ScreenShake
import com.pulsesweeper.fx.SoundFx
import com.pulsesweeper.i18n.Language
import com.pulsesweeper.i18n.Str
import com.pulsesweeper.i18n.Strings
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.random.Random

/**
 * Self-contained Pulse Sweeper game view. Start screen, HUD, board, pause, game over and the
 * high-score table are all drawn on one hardware-accelerated Canvas driven by [Choreographer].
 *
 * Controls: tap = reveal · long-press = flag (swap with the Dig/Flag toggle) · tap a number = chord ·
 * drag = pan · pinch / mouse wheel = zoom · right-click = flag · D-pad/arrows/WASD + Enter/Space + F ·
 * P/Esc pause · R restart · gamepad A / X / Start.
 *
 * Modes: classic boards (Easy / Medium / Hard) and **Infinite** - an endless map built from 8x8 sections
 * that you pan and zoom freely, auto-saved so a run can be continued until you hit a mine.
 * UI language: English or Persian (RTL), see [PulseSweeperConfig.language].
 */
class PulseSweeperView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0,
) : View(context, attrs, defStyleAttr), Choreographer.FrameCallback {

    enum class Screen { MENU, PLAYING, PAUSED, GAME_OVER, SCORES }

    private class FxEvent(
        val time: Float,
        val kind: Int,
        val index: Int,
        val step: Int,
        val count: Int,
        /** Tile (or section, for [EV_SECTION]) coordinates in Infinite mode. */
        val gx: Int = 0,
        val gy: Int = 0,
    )

    private class FloatText(
        val text: String,
        val x: Float,
        var y: Float,
        var vy: Float,
        var life: Float,
        val maxLife: Float,
        val color: Int,
        val scale: Float,
    )

    // ───────────────────────── dependencies ─────────────────────────
    private val density = resources.displayMetrics.density
    private val store = HighScoreStore(context)
    private val sfx = SoundFx(context)
    private val haptics = Haptics(this)
    private val particles = ParticleSystem(1000, density)
    private val shake = ScreenShake()
    private val settings = SettingsStore(context)
    private val infStore = InfiniteStore(context)
    private val infRenderer = InfiniteBoardRenderer(density)
    private val infFrame = InfiniteFrame()

    var listener: PulseSweeperListener? = null
    var onExitRequested: (() -> Unit)? = null

    var screen: Screen = Screen.MENU
        private set

    var config: PulseSweeperConfig = PulseSweeperConfig()
        set(value) {
            field = value
            sfx.enabled = settings.sound ?: value.soundEnabled
            haptics.enabled = value.hapticsEnabled
            keepScreenOn = value.keepScreenOn
            applyLanguage(value)
            if (screen == Screen.MENU) difficulty = value.startDifficulty
        }

    // ───────────────────────── game state ─────────────────────────
    private var difficulty = Difficulty.EASY
    private var board = Minefield(9, 9, 10)
    private var scoreKeeper = ScoreKeeper(1)
    private var cols = 9
    private var rows = 9

    private var showAt = FloatArray(0)
    private var flagAt = FloatArray(0)
    private var unflagAt = FloatArray(0)
    private var hintAt = FloatArray(0)
    private var denyAt = FloatArray(0)
    private var introAt = FloatArray(0)

    private val events = ArrayList<FxEvent>()
    private var eventsDirty = false
    private val texts = ArrayList<FloatText>()

    private var now = 0f
    private var uiTime = 0f
    private var elapsed = 0f
    private var hitStop = 0f
    private var flash = 0f
    private var flashColor = Color.WHITE
    private var lossMarkAt = Float.MAX_VALUE
    private var endAt = Float.MAX_VALUE
    private var pendingResult: GameResult? = null
    private var pendingBonus = 0
    private var lastResult: GameResult? = null
    private var overShownAt = 0f
    private var displayScore = 0f
    private var scoreBumpAt = -10f
    private var modeAnim = 0f
    private var scoresTab = 0
    private var confirmClear = false
    private val bestCache = arrayOfNulls<HighScore>(Difficulty.values().size + 1)
    private var scoresCache: List<HighScore> = emptyList()

    // ───────────────────────── infinite mode state ─────────────────────────
    private var infiniteMode = false
    private var infiniteSelected = false
    private var inf = InfiniteField(0L)
    private var infSectionBonus = 0
    private var infSummary: InfiniteSession.Summary? = null
    private var infDirty = false
    private var infLastSaveAt = 0f
    private var infLossAt = Float.MAX_VALUE
    private var confirmNew = false
    private var camX = 0.5
    private var camY = 0.5
    private var camTargetX = 0.5
    private var camTargetY = 0.5
    private var camAnim = false
    private var panVX = 0f
    private var panVY = 0f
    private var lastMoveMs = 0L
    private var lastActX = 0
    private var lastActY = 0
    private var minZoom = 1f
    private var hitX = 0
    private var hitY = 0
    private var infDownHas = false
    private var infDownX = 0
    private var infDownY = 0
    private var infPressHas = false
    private var infPressX = 0
    private var infPressY = 0
    private var infHoverHas = false
    private var infHoverX = 0
    private var infHoverY = 0
    private val infRect = RectF()
    private val tileRange = IntArray(4)

    // ───────────────────────── layout / camera ─────────────────────────
    private val hudRect = RectF()
    private val boardRect = RectF()
    private val barRect = RectF()
    private var fitTile = 1f
    private var tile = 1f
    private var zoom = 1f
    private var maxZoom = 1f
    private var originX = 0f
    private var originY = 0f
    private var sprites: TileSprites? = null
    private var spritesDirty = true
    private var spriteSettleAt = 0f
    private var insetTop = 0f
    private var insetBottom = 0f
    private var gridPoints = FloatArray(0)

    // ───────────────────────── input ─────────────────────────
    private var flagMode = false
    private var cursorX = 0
    private var cursorY = 0
    private var cursorDX = 0f
    private var cursorDY = 0f
    private var showCursor = false
    private var hoverIndex = -1
    private var pressIndex = -1
    private var pressedButton = -1
    private var touchActive = false
    private var touchMoved = false
    private var multiTouch = false
    private var longFired = false
    private var scaling = false
    private var downX = 0f
    private var downY = 0f
    private var lastX = 0f
    private var lastY = 0f
    private var downTime = 0f
    private var downCell = -1
    private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop.toFloat()

    private val scaleDetector = ScaleGestureDetector(
        context,
        object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
            override fun onScaleBegin(detector: ScaleGestureDetector): Boolean {
                scaling = screen == Screen.PLAYING
                return scaling
            }

            override fun onScale(detector: ScaleGestureDetector): Boolean {
                zoomAt(zoom * detector.scaleFactor, detector.focusX, detector.focusY)
                return true
            }

            override fun onScaleEnd(detector: ScaleGestureDetector) {
                scaling = false
                spritesDirty = true
            }
        },
    )

    // ───────────────────────── immediate-mode buttons ─────────────────────────
    private val btnRects = Array(24) { RectF() }
    private val btnIds = IntArray(24)
    private var btnCount = 0

    // ───────────────────────── drawing ─────────────────────────
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val bitmapPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val titleTypeface: Typeface = Typeface.create("sans-serif-black", Typeface.NORMAL)
    private val boldTypeface: Typeface = Typeface.create("sans-serif", Typeface.BOLD)
    private val rect = RectF()
    private val rect2 = RectF()
    private val dst = RectF()
    private val btnRect = RectF()
    private val glowRect = RectF()
    private val iconRect = RectF()
    private val iconPath = Path()
    private val shaderMatrix = Matrix()
    private val primaryShader = LinearGradient(
        0f, 0f, 1f, 0f,
        intArrayOf(Theme.PINK, 0xFFC084FC.toInt(), Theme.CYAN), null, Shader.TileMode.CLAMP,
    )
    private var bgShader: Shader? = null

    // cached HUD strings (avoid per-frame allocations)
    private var cachedScore = -1
    private var scoreStr = "0"
    private var cachedSecond = -1
    private var timeStr = "0:00"
    private var cachedMines = Int.MIN_VALUE
    private var minesStr = "0"
    private var cachedCombo = -1f
    private var comboStr = "COMBO ×1"

    private var running = false
    private var lastFrameNanos = 0L

    init {
        isFocusable = true
        isFocusableInTouchMode = true
        isClickable = true
        keepScreenOn = true
        applyLanguage(config)
        newBoard(difficulty)
        refreshBests()
    }

    // ───────────────────────── public API ─────────────────────────

    fun startGame(d: Difficulty = difficulty) {
        saveInfinite(true)
        newBoard(d)
        screen = Screen.PLAYING
        sfx.play(SoundFx.START, volume = 0.7f)
        listener?.onGameStarted(d)
    }

    /**
     * Starts Infinite mode. With [resume] = true the saved map is continued (if there is one);
     * with false a brand-new map begins and the old save is discarded.
     */
    fun startInfinite(resume: Boolean = true) {
        val session = if (resume) infStore.load() else null
        if (!resume) infStore.clear()
        newInfinite(session)
        screen = Screen.PLAYING
        sfx.play(SoundFx.START, volume = 0.7f)
        listener?.onInfiniteStarted(session != null)
    }

    /** Restarts the current mode; in Infinite mode that means a fresh map. */
    fun restart() {
        if (infiniteMode) startInfinite(false) else startGame(difficulty)
    }

    fun pause() {
        if (screen == Screen.PLAYING) {
            screen = Screen.PAUSED
            touchActive = false
            confirmNew = false
            clearPress()
            saveInfinite(true)
        }
    }

    fun resume() {
        confirmNew = false
        if (screen == Screen.PAUSED) screen = Screen.PLAYING
    }

    fun showMenu() {
        saveInfinite(true)
        refreshBests()
        confirmClear = false
        confirmNew = false
        screen = Screen.MENU
    }

    /** Hardware/gesture back. @return false when the host should close the game. */
    fun handleBack(): Boolean = when (screen) {
        Screen.PLAYING -> { pause(); true }
        Screen.PAUSED -> { resume(); true }
        Screen.GAME_OVER, Screen.SCORES -> { showMenu(); true }
        Screen.MENU -> false
    }

    /** Notifies the listener and asks the host to close the game. */
    fun exit() {
        listener?.onExit()
        onExitRequested?.invoke()
    }

    /** Releases audio resources. Call from your Activity/Fragment onDestroy when embedding the view. */
    fun release() {
        saveInfinite(true)
        stopLoop()
        sfx.release()
    }

    // ───────────────────────── lifecycle / loop ─────────────────────────

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        startLoop()
        requestFocus()
    }

    override fun onDetachedFromWindow() {
        saveInfinite(true)
        stopLoop()
        super.onDetachedFromWindow()
    }

    override fun onWindowVisibilityChanged(visibility: Int) {
        super.onWindowVisibilityChanged(visibility)
        if (visibility == VISIBLE) {
            startLoop()
        } else {
            autoPause()
            stopLoop()
        }
    }

    override fun onWindowFocusChanged(hasWindowFocus: Boolean) {
        super.onWindowFocusChanged(hasWindowFocus)
        if (!hasWindowFocus) autoPause()
    }

    private fun autoPause() {
        if (screen == Screen.PLAYING && isPlaying()) pause()
    }

    private fun startLoop() {
        if (running || !isAttachedToWindow) return
        running = true
        lastFrameNanos = 0L
        Choreographer.getInstance().postFrameCallback(this)
    }

    private fun stopLoop() {
        running = false
        Choreographer.getInstance().removeFrameCallback(this)
    }

    override fun doFrame(frameTimeNanos: Long) {
        if (!running) return
        var dt = if (lastFrameNanos == 0L) 1f / 60f else (frameTimeNanos - lastFrameNanos) / 1_000_000_000f
        lastFrameNanos = frameTimeNanos
        dt = dt.coerceIn(0f, 0.05f)
        update(dt)
        invalidate()
        Choreographer.getInstance().postFrameCallback(this)
    }

    // ───────────────────────── layout ─────────────────────────

    private fun dp(v: Float) = v * density

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        bgShader = LinearGradient(0f, 0f, 0f, h.toFloat(), Theme.BG_TOP, Theme.BG_BOTTOM, Shader.TileMode.CLAMP)
        val step = dp(24f)
        val nx = (w / step).toInt() + 1
        val ny = (h / step).toInt() + 1
        gridPoints = FloatArray(nx * ny * 2)
        var k = 0
        for (yy in 0 until ny) for (xx in 0 until nx) {
            gridPoints[k++] = xx * step + step / 2f
            gridPoints[k++] = yy * step + step / 2f
        }
        layoutGame()
    }

    @Suppress("DEPRECATION")
    private fun readInsets() {
        if (Build.VERSION.SDK_INT >= 23) {
            val insets = rootWindowInsets
            insetTop = (insets?.systemWindowInsetTop ?: 0).toFloat()
            insetBottom = (insets?.systemWindowInsetBottom ?: 0).toFloat()
        }
    }

    private fun layoutGame() {
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return
        readInsets()
        val top = insetTop + dp(8f)
        hudRect.set(0f, top, w, top + dp(60f))
        barRect.set(0f, h - insetBottom - dp(72f), w, h - insetBottom)
        boardRect.set(dp(10f), hudRect.bottom + dp(10f), w - dp(10f), barRect.top - dp(6f))
        infRect.set(0f, hudRect.bottom, w, barRect.top)
        fit()
    }

    private fun fit() {
        if (infiniteMode) {
            fitInfinite()
            return
        }
        if (boardRect.width() <= 0f || boardRect.height() <= 0f) return
        val raw = min(boardRect.width() / cols, boardRect.height() / rows)
        fitTile = floor(raw).coerceIn(dp(12f), dp(64f))
        maxZoom = max(1f, dp(52f) / fitTile)
        zoom = zoom.coerceIn(1f, maxZoom)
        tile = fitTile * zoom
        clampCamera()
        spritesDirty = true
    }

    private fun clampCamera() {
        if (infiniteMode) {
            clampInfCamera()
            return
        }
        val bw = cols * tile
        val bh = rows * tile
        originX = if (bw <= boardRect.width()) boardRect.centerX() - bw / 2f
        else originX.coerceIn(boardRect.right - bw, boardRect.left)
        originY = if (bh <= boardRect.height()) boardRect.centerY() - bh / 2f
        else originY.coerceIn(boardRect.bottom - bh, boardRect.top)
        if (zoom == 1f) {
            originX = originX.roundToInt().toFloat()
            originY = originY.roundToInt().toFloat()
        }
    }

    private fun canPan() = infiniteMode || cols * tile > boardRect.width() + 0.5f || rows * tile > boardRect.height() + 0.5f

    private fun zoomAt(z: Float, fx: Float, fy: Float) {
        if (infiniteMode) {
            infZoomAt(z, fx, fy)
            return
        }
        val nz = z.coerceIn(1f, maxZoom)
        if (abs(nz - zoom) > 1e-4f) {
            val bx = (fx - originX) / tile
            val by = (fy - originY) / tile
            zoom = nz
            tile = fitTile * nz
            originX = fx - bx * tile
            originY = fy - by * tile
            spritesDirty = true
            spriteSettleAt = uiTime + 0.15f
        }
        clampCamera()
    }

    private fun ensureSprites(): TileSprites {
        val current = sprites
        if (current != null && (!spritesDirty || scaling || uiTime < spriteSettleAt)) return current
        // Zoomed far out the map is drawn as a pixel overview: keep the existing sprites, don't rebuild them.
        if (current != null && infiniteMode && tile < infRenderer.overviewBelowPx()) return current
        spritesDirty = false
        val want = max(8, tile.roundToInt())
        if (current != null && current.tile == want) return current
        return TileSprites(want).also { sprites = it }
    }

    private fun cellAt(x: Float, y: Float): Int {
        if (!boardRect.contains(x, y)) return -1
        val cx = floor((x - originX) / tile).toInt()
        val cy = floor((y - originY) / tile).toInt()
        if (cx < 0 || cy < 0 || cx >= cols || cy >= rows) return -1
        return cy * cols + cx
    }

    private fun centerX(i: Int) = originX + (i % cols + 0.5f) * tile
    private fun centerY(i: Int) = originY + (i / cols + 0.5f) * tile

    // ───────────────────────── board lifecycle ─────────────────────────

    private fun newBoard(d: Difficulty) {
        infiniteMode = false
        confirmNew = false
        difficulty = d
        var c = d.cols
        var r = d.rows
        val portrait = height > width * 1.08f
        if (width > 0 && ((portrait && c > r) || (!portrait && r > c))) {
            val t = c
            c = r
            r = t
        }
        cols = c
        rows = r
        board = Minefield(c, r, d.mines)
        scoreKeeper = ScoreKeeper(d.multiplier)
        val n = c * r
        showAt = FloatArray(n) { Float.MAX_VALUE }
        flagAt = FloatArray(n) { -100f }
        unflagAt = FloatArray(n) { -100f }
        hintAt = FloatArray(n) { -100f }
        denyAt = FloatArray(n) { -100f }
        val cx = (c - 1) / 2f
        val cy = (r - 1) / 2f
        val maxD = max(1f, hypot(cx, cy))
        introAt = FloatArray(n) { i ->
            now + hypot((i % c) - cx, (i / c) - cy) / maxD * 0.32f + Random.nextFloat() * 0.05f
        }
        events.clear()
        eventsDirty = false
        texts.clear()
        particles.clear()
        shake.reset()
        elapsed = 0f
        flash = 0f
        hitStop = 0f
        displayScore = 0f
        lossMarkAt = Float.MAX_VALUE
        endAt = Float.MAX_VALUE
        pendingResult = null
        pendingBonus = 0
        zoom = 1f
        cursorX = c / 2
        cursorY = r / 2
        cursorDX = cursorX.toFloat()
        cursorDY = cursorY.toFloat()
        clearPress()
        clearHover()
        layoutGame()
    }

    private fun refreshBests() {
        for (d in Difficulty.values()) bestCache[d.ordinal] = store.best(d)
        bestCache[INF_TAB] = store.bestInfinite()
        infSummary = infStore.summary()
    }

    private fun tabScores(tab: Int): List<HighScore> =
        if (tab == INF_TAB) store.topInfinite() else store.top(Difficulty.values()[tab])

    private fun openScores(tab: Int) {
        scoresTab = tab
        scoresCache = tabScores(tab)
        confirmClear = false
        screen = Screen.SCORES
    }

    // ───────────────────────── update ─────────────────────────

    private fun update(dt0: Float) {
        uiTime += dt0
        modeAnim += ((if (flagMode) 1f else 0f) - modeAnim) * min(1f, dt0 * 18f)
        if (screen != Screen.PLAYING && screen != Screen.GAME_OVER) return
        var dt = dt0
        if (hitStop > 0f) {
            hitStop -= dt
            dt *= 0.12f
        }
        now += dt
        if (screen == Screen.PLAYING && isPlaying()) elapsed += dt

        val hasDown = if (infiniteMode) infDownHas else downCell >= 0
        if (touchActive && !touchMoved && !multiTouch && !longFired && hasDown &&
            screen == Screen.PLAYING && now - downTime >= LONG_PRESS
        ) {
            longFired = true
            clearPress()
            if (infiniteMode) {
                if (inf.isRevealed(infDownX, infDownY) || flagMode) infPrimary(infDownX, infDownY) else infToggleFlag(infDownX, infDownY)
            } else {
                val i = downCell
                if (board.isRevealed(i) || flagMode) primary(i) else toggleFlag(i)
            }
        }

        if (infiniteMode) {
            if (screen == Screen.PLAYING) {
                updateCamera(dt0)
                if (infDirty && uiTime - infLastSaveAt > AUTOSAVE_SEC) saveInfinite(false)
            }
            infRenderer.maintain(now)
        }

        if (eventsDirty) {
            events.sortBy { it.time }
            eventsDirty = false
        }
        var k = 0
        while (k < events.size && events[k].time <= now) {
            fire(events[k])
            k++
        }
        if (k > 0) events.subList(0, k).clear()

        scoreKeeper.tick(now)
        displayScore += (scoreKeeper.score - displayScore) * min(1f, dt0 * 12f)
        if (abs(scoreKeeper.score - displayScore) < 0.5f) displayScore = scoreKeeper.score.toFloat()

        particles.update(dt)
        val iter = texts.iterator()
        while (iter.hasNext()) {
            val t = iter.next()
            t.life -= dt
            if (t.life <= 0f) {
                iter.remove()
            } else {
                t.y += t.vy * dt
                t.vy *= max(0f, 1f - 3.2f * dt)
            }
        }
        shake.update(dt, (tile * 0.7f).coerceIn(dp(8f), dp(18f)))
        flash = max(0f, flash - dt * 2.6f)
        val kc = min(1f, dt * 24f)
        cursorDX += (cursorX - cursorDX) * kc
        cursorDY += (cursorY - cursorDY) * kc

        val r = pendingResult
        if (r != null && now >= endAt) {
            pendingResult = null
            finishGame(r)
        }
    }

    private fun fire(ev: FxEvent) {
        val t = tile
        when (ev.kind) {
            EV_REVEAL -> {
                val cx = if (infiniteMode) infCenterX(ev.gx) else centerX(ev.index)
                val cy = if (infiniteMode) infCenterY(ev.gy) else centerY(ev.index)
                val per = if (ev.count > 160) 1 else if (ev.count > 60) 2 else 4
                repeat(per) {
                    particles.spawn(
                        ParticleSystem.SQUARE,
                        cx + rnd(-0.3f, 0.3f) * t, cy + rnd(-0.3f, 0.3f) * t,
                        rnd(-1f, 1f) * t * 3.2f, rnd(-4.5f, -1.2f) * t,
                        rnd(0.45f, 0.8f), rnd(0.12f, 0.22f) * t, pick(Theme.DEBRIS),
                        g = t * 24f, d = 1.2f, vr = rnd(-800f, 800f),
                    )
                }
                val adj = if (infiniteMode) inf.adjacentMines(ev.gx, ev.gy) else board.adjacentMines(ev.index)
                if (adj > 0 && ev.count < 200) {
                    particles.spawn(ParticleSystem.GLOW, cx, cy, 0f, 0f, 0.32f, t * 0.55f, Theme.NUMBER_COLORS[adj])
                }
                sfx.reveal(ev.step)
            }
            EV_MINE -> {
                if (infiniteMode) {
                    explosion(infCenterX(ev.gx), infCenterY(ev.gy), if (ev.count > 40) 0.25f else 0.45f)
                } else {
                    explosion(centerX(ev.index), centerY(ev.index), if (ev.count > 40) 0.25f else 0.45f)
                }
                shake.add(0.1f)
                sfx.pop()
            }
            EV_WIN -> celebrate()
            EV_SECTION -> infSectionFx(ev.gx, ev.gy, ev.step)
        }
    }

    // ───────────────────────── actions ─────────────────────────

    private fun primary(i: Int) {
        if (board.isOver || i < 0) return
        if (board.isRevealed(i)) {
            if (board.adjacentMines(i) > 0) applyResult(board.chord(i), i, true)
            return
        }
        if (board.isFlagged(i)) {
            denyAt[i] = now
            sfx.play(SoundFx.DENY, volume = 0.6f)
            haptics.tick()
            return
        }
        applyResult(board.reveal(i), i, false)
    }

    private fun toggleFlag(i: Int) {
        if (board.isOver || i < 0) return
        if (board.isRevealed(i)) {
            primary(i) // flag on a number = chord
            return
        }
        val r = board.toggleFlag(i)
        if (r == 0) return
        val cx = centerX(i)
        val cy = centerY(i)
        val t = tile
        if (r > 0) {
            flagAt[i] = now
            sfx.play(SoundFx.FLAG, volume = 0.7f)
            haptics.flag()
            repeat(10) {
                val a = rnd(0f, TAU)
                val sp = rnd(2f, 6f) * t
                particles.spawn(
                    ParticleSystem.SPARK, cx, cy, cos(a) * sp, sin(a) * sp, rnd(0.2f, 0.4f), t * 0.08f,
                    pick(FLAG_SPARKS), d = 4f,
                )
            }
            particles.spawn(ParticleSystem.RING, cx, cy, 0f, 0f, 0.35f, t * 0.2f, 0xFFFF7AB0.toInt(), sz2 = t * 1.1f)
        } else {
            unflagAt[i] = now
            sfx.play(SoundFx.UNFLAG, volume = 0.6f)
            haptics.tick()
            particles.spawn(ParticleSystem.GLOW, cx, cy, 0f, 0f, 0.25f, t * 0.4f, Theme.VIOLET)
        }
    }

    private fun applyResult(res: Minefield.ActionResult, origin: Int, chord: Boolean) {
        if (res.hint.isNotEmpty()) {
            for (h in res.hint) hintAt[h] = now
            sfx.play(SoundFx.DENY, volume = 0.6f)
            haptics.tick()
            return
        }
        if (res.exploded >= 0) {
            explode(res.exploded)
            return
        }
        val count = res.revealed.size
        if (count == 0) return
        var maxDist = 0
        for (h in res.revealed) if (h.distance > maxDist) maxDist = h.distance
        // Reveal wave: tiles pop ring by ring, capped so huge cascades stay snappy.
        val per = if (maxDist > 0) min(0.035f, 0.85f / maxDist) else 0f
        for (h in res.revealed) {
            val at = now + h.distance * per
            showAt[h.index] = at
            events.add(FxEvent(at, EV_REVEAL, h.index, h.distance + (if (chord) 2 else 0), count))
        }
        eventsDirty = true

        rewardFx(count, centerX(origin), centerY(origin), chord)
        if (board.status == Minefield.Status.WON) win(maxDist * per)
    }

    private fun explode(i: Int) {
        showAt[i] = now
        shake.set(1f)
        hitStop = 0.16f
        flash = 1f
        flashColor = 0xFFFF6E50.toInt()
        sfx.play(SoundFx.BOOM)
        haptics.heavy()
        val cx = centerX(i)
        val cy = centerY(i)
        explosion(cx, cy, 1.2f)
        addText(Strings.t(Str.BOOM), cx, cy - tile * 0.8f, Theme.ROSE, 2f, 1.2f)
        // Chain reaction: the remaining mines pop outward from the blast.
        val ex = i % cols
        val ey = i / cols
        val chain = ArrayList<Pair<Int, Float>>()
        var maxD = 0f
        for (m in 0 until board.size) {
            if (!board.isMine(m) || m == i || board.isFlagged(m)) continue
            val d = hypot((m % cols - ex).toFloat(), (m / cols - ey).toFloat())
            chain.add(m to d)
            if (d > maxD) maxD = d
        }
        val per = if (maxD > 0f) min(0.07f, 1.5f / maxD) else 0f
        for ((m, d) in chain) {
            val at = now + 0.5f + d * per
            showAt[m] = at
            events.add(FxEvent(at, EV_MINE, m, 0, chain.size))
        }
        eventsDirty = true
        lossMarkAt = now + 0.55f + maxD * per
        endAt = lossMarkAt + 0.8f
        pendingResult = buildResult(false, 0, 0)
        clearPress()
    }

    private fun win(delay: Float) {
        val t0 = now + delay + 0.12f
        for (m in 0 until board.size) {
            if (board.isMine(m) && (flagAt[m] < 0f || unflagAt[m] > flagAt[m])) {
                flagAt[m] = t0 + Random.nextFloat() * 0.45f
            }
        }
        val wb = scoreKeeper.winBonus()
        val tb = scoreKeeper.timeBonus(elapsed, difficulty.parTimeSec)
        pendingBonus = wb + tb
        events.add(FxEvent(t0 + 0.4f, EV_WIN, -1, 0, 0))
        eventsDirty = true
        endAt = t0 + 2.1f
        pendingResult = buildResult(true, wb, tb)
    }

    private fun buildResult(won: Boolean, winBonus: Int, timeBonus: Int) = GameResult(
        difficulty = difficulty,
        won = won,
        score = scoreKeeper.score + winBonus + timeBonus,
        timeSec = elapsed,
        tilePoints = scoreKeeper.tilePoints,
        winBonus = winBonus,
        timeBonus = timeBonus,
        bestCombo = scoreKeeper.bestCombo,
        revealed = board.revealedCount,
        totalSafe = board.totalSafe,
    )

    private fun finishGame(r: GameResult) {
        val name = config.playerName.ifBlank { "PLAYER" }.take(12)
        val entry = HighScore(name, r.score, r.timeSec.roundToInt(), r.won, System.currentTimeMillis(), r.sectionsCleared)
        val rank = if (r.infinite) store.submitInfinite(entry) else store.submit(difficulty, entry)
        val result = r.copy(highScoreRank = rank)
        lastResult = result
        refreshBests()
        screen = Screen.GAME_OVER
        overShownAt = uiTime
        listener?.onGameFinished(result)
    }

    // ───────────────────────── infinite mode ─────────────────────────

    private fun isPlaying() =
        if (infiniteMode) inf.status == InfiniteField.Status.PLAYING else board.status == Minefield.Status.PLAYING

    private fun isOver() = if (infiniteMode) inf.isOver else board.isOver

    private fun clearPress() {
        pressIndex = -1
        infPressHas = false
    }

    private fun clearHover() {
        hoverIndex = -1
        infHoverHas = false
    }

    private fun fitInfinite() {
        fitTile = dp(INF_BASE_TILE_DP)
        minZoom = dp(INF_MIN_TILE_DP) / fitTile
        maxZoom = dp(INF_MAX_TILE_DP) / fitTile
        zoom = zoom.coerceIn(minZoom, maxZoom)
        tile = fitTile * zoom
        spritesDirty = true
    }

    private fun clampInfCamera() {
        camX = camX.coerceIn(-INF_WORLD_LIMIT, INF_WORLD_LIMIT)
        camY = camY.coerceIn(-INF_WORLD_LIMIT, INF_WORLD_LIMIT)
    }

    private fun infScreenX(wx: Double): Float = infRect.centerX() + ((wx - camX) * tile).toFloat()
    private fun infScreenY(wy: Double): Float = infRect.centerY() + ((wy - camY) * tile).toFloat()
    private fun infCenterX(gx: Int): Float = infScreenX(gx + 0.5)
    private fun infCenterY(gy: Int): Float = infScreenY(gy + 0.5)

    /** Sets [hitX]/[hitY] to the tile under the finger. */
    private fun infCellAt(x: Float, y: Float): Boolean {
        if (!infRect.contains(x, y)) return false
        hitX = floor(camX + (x - infRect.centerX()) / tile).toInt()
        hitY = floor(camY + (y - infRect.centerY()) / tile).toInt()
        return true
    }

    private fun infOnScreen(gx: Int, gy: Int): Boolean {
        val cx = infCenterX(gx)
        val cy = infCenterY(gy)
        return cx > infRect.left - tile && cx < infRect.right + tile && cy > infRect.top - tile && cy < infRect.bottom + tile
    }

    /** gx0, gy0, gx1, gy1 of the tiles currently on screen. */
    private fun infTileRange(out: IntArray) {
        val t = tile.toDouble()
        out[0] = floor(camX + (infRect.left - infRect.centerX()) / t).toInt()
        out[1] = floor(camY + (infRect.top - infRect.centerY()) / t).toInt()
        out[2] = floor(camX + (infRect.right - infRect.centerX()) / t).toInt()
        out[3] = floor(camY + (infRect.bottom - infRect.centerY()) / t).toInt()
    }

    private fun infZoomAt(z: Float, fx: Float, fy: Float) {
        val nz = z.coerceIn(minZoom, maxZoom)
        if (abs(nz - zoom) < 1e-4f) return
        val wx = camX + (fx - infRect.centerX()) / tile
        val wy = camY + (fy - infRect.centerY()) / tile
        zoom = nz
        tile = fitTile * nz
        camX = wx - (fx - infRect.centerX()) / tile
        camY = wy - (fy - infRect.centerY()) / tile
        camAnim = false
        spritesDirty = true
        spriteSettleAt = uiTime + 0.15f
        clampInfCamera()
        infDirty = true
    }

    private fun panBy(dx: Float, dy: Float, timeMs: Long) {
        if (!infiniteMode) {
            originX += dx
            originY += dy
            clampCamera()
            return
        }
        camX -= (dx / tile).toDouble()
        camY -= (dy / tile).toDouble()
        val dt = (timeMs - lastMoveMs) / 1000f
        if (dt > 0.001f) {
            panVX = panVX * 0.5f + (dx / dt) * 0.5f
            panVY = panVY * 0.5f + (dy / dt) * 0.5f
        }
        lastMoveMs = timeMs
        clampInfCamera()
        infDirty = true
    }

    /** Fling inertia + the smooth "jump to last action" animation. */
    private fun updateCamera(dt: Float) {
        if (camAnim) {
            val k = min(1f, dt * 8f)
            camX += (camTargetX - camX) * k
            camY += (camTargetY - camY) * k
            if (abs(camTargetX - camX) < 0.02 && abs(camTargetY - camY) < 0.02) camAnim = false
            infDirty = true
        } else if (!touchActive) {
            if (abs(panVX) > dp(12f) || abs(panVY) > dp(12f)) {
                camX -= (panVX * dt / tile).toDouble()
                camY -= (panVY * dt / tile).toDouble()
                val d = exp(-4.5f * dt)
                panVX *= d
                panVY *= d
                infDirty = true
            } else {
                panVX = 0f
                panVY = 0f
            }
        }
        clampInfCamera()
    }

    private fun recenter() {
        camTargetX = lastActX + 0.5
        camTargetY = lastActY + 0.5
        camAnim = true
        panVX = 0f
        panVY = 0f
    }

    private fun snapCursorToCenter() {
        cursorX = floor(camX).toInt()
        cursorY = floor(camY).toInt()
        cursorDX = cursorX.toFloat()
        cursorDY = cursorY.toFloat()
    }

    private fun ensureInfCursorVisible() {
        val m = tile * 1.5f
        val cx = infCenterX(cursorX)
        val cy = infCenterY(cursorY)
        if (cx < infRect.left + m) camX -= ((infRect.left + m - cx) / tile).toDouble()
        if (cx > infRect.right - m) camX += ((cx - (infRect.right - m)) / tile).toDouble()
        if (cy < infRect.top + m) camY -= ((infRect.top + m - cy) / tile).toDouble()
        if (cy > infRect.bottom - m) camY += ((cy - (infRect.bottom - m)) / tile).toDouble()
        clampInfCamera()
    }

    private fun newInfinite(session: InfiniteSession?) {
        infiniteMode = true
        confirmNew = false
        inf = session?.field ?: InfiniteField(Random.nextLong(), InfiniteField.DEFAULT_DENSITY, config.lockSectionOnMine)
        scoreKeeper = ScoreKeeper(INF_MULTIPLIER)
        infSectionBonus = 0
        elapsed = 0f
        if (session != null) {
            scoreKeeper.restore(session.score, session.tilePoints, session.bestCombo)
            infSectionBonus = session.sectionBonus
            elapsed = session.elapsedSec
        }
        events.clear()
        eventsDirty = false
        texts.clear()
        particles.clear()
        shake.reset()
        infRenderer.reset()
        flash = 0f
        hitStop = 0f
        displayScore = scoreKeeper.score.toFloat()
        lossMarkAt = Float.MAX_VALUE
        infLossAt = Float.MAX_VALUE
        endAt = Float.MAX_VALUE
        pendingResult = null
        pendingBonus = 0
        zoom = 1f
        fitInfinite()
        if (session != null) {
            zoom = session.tileDp * density / fitTile
            fitInfinite()
        }
        camX = session?.camX ?: 0.5
        camY = session?.camY ?: 0.5
        clampInfCamera()
        camAnim = false
        panVX = 0f
        panVY = 0f
        lastActX = floor(camX).toInt()
        lastActY = floor(camY).toInt()
        snapCursorToCenter()
        showCursor = false
        clearPress()
        clearHover()
        infDownHas = false
        infDirty = false
        infLastSaveAt = uiTime
        infFrame.introAt = now
        infFrame.introX = camX
        infFrame.introY = camY
        spritesDirty = true
        layoutGame()
    }

    /** Persists the run (only while it is alive and has started). [sync] = false writes on a background thread. */
    private fun saveInfinite(sync: Boolean) {
        if (!infiniteMode || inf.status != InfiniteField.Status.PLAYING) return
        val session = InfiniteSession(
            inf, scoreKeeper.score, scoreKeeper.tilePoints, infSectionBonus, scoreKeeper.bestCombo,
            elapsed, camX, camY, tile / density,
        )
        infStore.save(session, sync)
        infDirty = false
        infLastSaveAt = uiTime
        infSummary = InfiniteSession.Summary(scoreKeeper.score, inf.completedSections, inf.revealedCount, elapsed)
    }

    private fun infPrimary(x: Int, y: Int) {
        if (inf.isOver) return
        if (inf.isRevealed(x, y)) {
            if (inf.adjacentMines(x, y) > 0) infApply(inf.chord(x, y), x, y, true)
            return
        }
        if (inf.isFlagged(x, y) || inf.isSectionLocked(x shr 3, y shr 3)) {
            infRenderer.markDeny(x, y, now)
            sfx.play(SoundFx.DENY, volume = 0.6f)
            haptics.tick()
            return
        }
        infApply(inf.reveal(x, y), x, y, false)
    }

    private fun infToggleFlag(x: Int, y: Int) {
        if (inf.isOver) return
        if (inf.isRevealed(x, y)) {
            infPrimary(x, y) // flag on a number = chord
            return
        }
        val r = inf.toggleFlag(x, y)
        if (r == 0) {
            // flags inside a completed section are locked
            infRenderer.markDeny(x, y, now)
            sfx.play(SoundFx.DENY, volume = 0.5f)
            haptics.tick()
            return
        }
        infDirty = true
        val cx = infCenterX(x)
        val cy = infCenterY(y)
        if (r > 0) infRenderer.markFlag(x, y, now) else infRenderer.markUnflag(x, y, now)
        flagFx(cx, cy, r > 0)
    }

    private fun flagFx(cx: Float, cy: Float, flagged: Boolean) {
        val t = tile
        if (flagged) {
            sfx.play(SoundFx.FLAG, volume = 0.7f)
            haptics.flag()
            repeat(10) {
                val a = rnd(0f, TAU)
                val sp = rnd(2f, 6f) * t
                particles.spawn(
                    ParticleSystem.SPARK, cx, cy, cos(a) * sp, sin(a) * sp, rnd(0.2f, 0.4f), t * 0.08f,
                    pick(FLAG_SPARKS), d = 4f,
                )
            }
            particles.spawn(ParticleSystem.RING, cx, cy, 0f, 0f, 0.35f, t * 0.2f, 0xFFFF7AB0.toInt(), sz2 = t * 1.1f)
        } else {
            sfx.play(SoundFx.UNFLAG, volume = 0.6f)
            haptics.tick()
            particles.spawn(ParticleSystem.GLOW, cx, cy, 0f, 0f, 0.25f, t * 0.4f, Theme.VIOLET)
        }
    }

    private fun infApply(res: InfiniteField.ActionResult, ox: Int, oy: Int, chord: Boolean) {
        if (res.hint.isNotEmpty()) {
            var k = 0
            while (k + 1 < res.hint.size) {
                infRenderer.markHint(res.hint[k], res.hint[k + 1], now)
                k += 2
            }
            sfx.play(SoundFx.DENY, volume = 0.6f)
            haptics.tick()
            return
        }
        val lockedNow = res.locked
        if (res.exploded && lockedNow != null) {
            infLockSection(lockedNow, res.explodedX, res.explodedY)
            return
        }
        if (res.exploded) {
            infExplode(res.explodedX, res.explodedY)
            return
        }
        val count = res.revealed.size
        if (count == 0) return
        infDirty = true
        lastActX = ox
        lastActY = oy
        var maxDist = 0
        for (h in res.revealed) if (h.distance > maxDist) maxDist = h.distance
        val per = if (maxDist > 0) min(0.035f, 0.85f / maxDist) else 0f
        // Per-tile animation only for tiles you can actually see, and only when zoomed in enough to read them.
        if (tile >= infRenderer.overviewBelowPx()) {
            for (h in res.revealed) {
                if (!infOnScreen(h.x, h.y)) continue
                val at = now + h.distance * per
                infRenderer.markShow(h.x, h.y, at)
                events.add(FxEvent(at, EV_REVEAL, -1, h.distance + (if (chord) 2 else 0), count, h.x, h.y))
            }
            eventsDirty = true
        }
        rewardFx(count, infCenterX(ox), infCenterY(oy), chord)

        // Completed sections: bonus is paid now, the celebration plays once the reveal wave has arrived.
        val waveEnd = now + maxDist * per + 0.1f
        var n = inf.completedSections - res.completed.size
        for (sc in res.completed) {
            n++
            val bonus = scoreKeeper.sectionBonus()
            scoreKeeper.addBonus(bonus)
            infSectionBonus += bonus
            scoreBumpAt = uiTime
            infRenderer.markComplete(sc.sx, sc.sy, waveEnd)
            events.add(FxEvent(waveEnd, EV_SECTION, -1, bonus, 0, sc.sx, sc.sy))
            eventsDirty = true
            listener?.onSectionCleared(n)
        }
        if (res.completed.isNotEmpty()) saveInfinite(false)
    }

    private fun infSectionFx(sx: Int, sy: Int, bonus: Int) {
        sfx.play(SoundFx.SECTION, volume = 0.85f)
        haptics.success()
        flash = max(flash, 0.26f)
        flashColor = Theme.TEAL
        shake.add(0.12f)
        val sec = tile * 8f
        val cx = infScreenX(sx * 8 + 4.0)
        val cy = infScreenY(sy * 8 + 4.0)
        if (cx < infRect.left - sec / 2f || cx > infRect.right + sec / 2f || cy < infRect.top - sec / 2f || cy > infRect.bottom + sec / 2f) return
        particles.spawn(ParticleSystem.RING, cx, cy, 0f, 0f, 0.8f, sec * 0.1f, Theme.TEAL, sz2 = sec * 0.75f)
        particles.spawn(ParticleSystem.RING, cx, cy, 0f, 0f, 1.1f, sec * 0.05f, Theme.CYAN, sz2 = sec * 1.05f)
        repeat(30) {
            val a = rnd(0f, TAU)
            val sp = rnd(0.35f, 1f) * sec * 1.5f
            particles.spawn(
                ParticleSystem.SPARK, cx, cy, cos(a) * sp, sin(a) * sp, rnd(0.4f, 0.9f), rnd(0.05f, 0.1f) * tile,
                pick(SECTION_SPARKS), d = 2.4f,
            )
        }
        repeat(18) {
            val a = rnd(-2.6f, -0.5f)
            val sp = rnd(250f, 650f) * density
            particles.spawn(
                ParticleSystem.CONFETTI, cx, cy, cos(a) * sp, sin(a) * sp, rnd(1.1f, 1.9f),
                rnd(6f, 10f) * density, pick(Theme.CONFETTI), g = 800f * density, d = 1.6f, vr = rnd(-700f, 700f),
            )
        }
        addText(Strings.t(Str.SECTION_CLEAR), cx, cy - tile * 0.5f, Theme.TEAL, 1.5f, 1.5f)
        addText("+" + Strings.local(bonus.toString()), cx, cy + tile * 0.6f, Theme.AMBER, 1.2f, 1.4f)
    }

    /** A mine was hit with [PulseSweeperConfig.lockSectionOnMine]: freeze that section, keep the run alive. */
    private fun infLockSection(sec: InfiniteField.SectionRef, x: Int, y: Int) {
        infDirty = true
        lastActX = x
        lastActY = y
        shake.add(0.7f)
        hitStop = 0.08f
        flash = max(flash, 0.55f)
        flashColor = 0xFFFF6E50.toInt()
        sfx.play(SoundFx.BOOM, volume = 0.7f)
        haptics.heavy()
        val cx = infCenterX(x)
        val cy = infCenterY(y)
        explosion(cx, cy, 0.9f)
        addText(Strings.t(Str.SECTION_LOCKED), cx, cy - tile * 0.8f, Theme.ROSE, 1.6f, 1.4f)
        infRenderer.markLocked(sec.sx, sec.sy, now)
        // its mines are flagged for you: drop the flags in one by one
        for (ly in 0 until InfiniteField.SECTION_SIZE) {
            for (lx in 0 until InfiniteField.SECTION_SIZE) {
                val gx = sec.sx * InfiniteField.SECTION_SIZE + lx
                val gy = sec.sy * InfiniteField.SECTION_SIZE + ly
                if (inf.isMine(gx, gy)) infRenderer.markFlag(gx, gy, now + 0.15f + Random.nextFloat() * 0.5f)
            }
        }
        listener?.onSectionLocked(inf.lockedSections)
        saveInfinite(false)
    }

    private fun infExplode(x: Int, y: Int) {
        infLossAt = now
        shake.set(1f)
        hitStop = 0.16f
        flash = 1f
        flashColor = 0xFFFF6E50.toInt()
        sfx.play(SoundFx.BOOM)
        haptics.heavy()
        val cx = infCenterX(x)
        val cy = infCenterY(y)
        explosion(cx, cy, 1.2f)
        addText(Strings.t(Str.BOOM), cx, cy - tile * 0.8f, Theme.ROSE, 2f, 1.2f)
        // Chain reaction through the mines you can see (the renderer reveals them by the same timing).
        if (tile >= infRenderer.overviewBelowPx()) {
            infTileRange(tileRange)
            var n = 0
            loop@ for (gy in tileRange[1]..tileRange[3]) {
                for (gx in tileRange[0]..tileRange[2]) {
                    if ((gx == x && gy == y) || !inf.isMine(gx, gy) || inf.isFlagged(gx, gy)) continue
                    val at = now + InfiniteBoardRenderer.lossDelay((gx - x).toFloat(), (gy - y).toFloat())
                    events.add(FxEvent(at, EV_MINE, -1, 0, 41, gx, gy))
                    if (++n >= 150) break@loop
                }
            }
            eventsDirty = true
        }
        endAt = now + 0.5f + 1.0f + 0.9f
        pendingResult = buildInfiniteResult()
        clearPress()
        // A lost run cannot be continued.
        infStore.clear()
        infSummary = null
        infDirty = false
    }

    private fun buildInfiniteResult(): GameResult {
        val revealed = inf.revealedCount.coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
        return GameResult(
            difficulty = Difficulty.HARD,
            won = false,
            score = scoreKeeper.score,
            timeSec = elapsed,
            tilePoints = scoreKeeper.tilePoints,
            winBonus = 0,
            timeBonus = 0,
            bestCombo = scoreKeeper.bestCombo,
            revealed = revealed,
            totalSafe = revealed,
            infinite = true,
            sectionsCleared = inf.completedSections,
            sectionBonus = infSectionBonus,
        )
    }

    /** Score popup, combo ring, shake and sounds shared by classic and infinite reveals. */
    private fun rewardFx(count: Int, cx: Float, cy: Float, chord: Boolean) {
        val gain = scoreKeeper.reveal(count, now)
        scoreBumpAt = uiTime
        val t = tile
        val big = count >= 10
        addText(
            "+" + Strings.local(gain.points.toString()), cx, cy - t * 0.3f, if (big) Theme.AMBER else 0xFFE0E7FF.toInt(),
            if (count >= 30) 1.6f else if (big) 1.25f else 0.95f,
        )
        if (gain.comboUp) {
            addText(Strings.fmt(Str.COMBO, Strings.combo(gain.combo)), cx, cy - t * 1.15f, 0xFFF9A8D4.toInt(), 1.2f, 1.1f)
            sfx.play(SoundFx.COMBO, rate = min(2f, 0.9f + gain.combo * 0.12f), volume = 0.7f)
            particles.spawn(ParticleSystem.RING, cx, cy, 0f, 0f, 0.5f, t * 0.4f, Theme.PINK, sz2 = t * 2.6f)
        }
        if (count >= 8) {
            shake.add(min(0.32f, 0.08f + count / 300f))
            particles.spawn(
                ParticleSystem.RING, cx, cy, 0f, 0f, 0.6f, t * 0.3f, Theme.CYAN, sz2 = t * min(9f, 2f + count / 8f),
            )
            if (count >= 25) haptics.tick()
        }
        if (chord) sfx.play(SoundFx.CHORD, volume = 0.6f)
    }

    // ───────────────────────── language ─────────────────────────

    private fun applyLanguage(cfg: PulseSweeperConfig) {
        Strings.language = Strings.resolve(cfg.language, settings.language, deviceLanguage())
        invalidateTextCaches()
    }

    @Suppress("DEPRECATION")
    private fun deviceLanguage(): String? {
        val c = resources.configuration
        return if (Build.VERSION.SDK_INT >= 24) {
            if (c.locales.isEmpty) null else c.locales[0].language
        } else {
            c.locale?.language
        }
    }

    private fun toggleLanguage() {
        val next = if (Strings.language == Language.FA) Language.EN else Language.FA
        Strings.language = next
        settings.language = next
        invalidateTextCaches()
    }

    private fun invalidateTextCaches() {
        cachedScore = -1
        cachedSecond = -1
        cachedMines = Int.MIN_VALUE
        cachedCombo = -1f
    }

    // ───────────────────────── fx helpers ─────────────────────────

    private fun rnd(a: Float, b: Float) = a + Random.nextFloat() * (b - a)
    private fun pick(arr: IntArray) = arr[Random.nextInt(arr.size)]

    private fun addText(text: String, x: Float, y: Float, color: Int, scale: Float = 1f, life: Float = 0.9f) {
        if (texts.size > 14) texts.removeAt(0)
        val mx = min(dp(90f), width / 2f)
        val lo = hudRect.bottom + dp(20f)
        texts.add(
            FloatText(
                text, x.coerceIn(mx, width - mx), y.coerceIn(lo, max(lo, height.toFloat())),
                -tile * 2.2f - dp(30f), life, life, color, scale,
            ),
        )
    }

    private fun explosion(x: Float, y: Float, power: Float) {
        val t = tile
        repeat((46 * power).roundToInt()) {
            val a = rnd(0f, TAU)
            val sp = rnd(0.25f, 1f) * t * 18f * (0.5f + power)
            particles.spawn(
                ParticleSystem.SPARK, x, y, cos(a) * sp, sin(a) * sp, rnd(0.25f, 0.7f), rnd(0.08f, 0.16f) * t,
                pick(Theme.FIRE), g = t * 6f, d = 2.6f,
            )
        }
        repeat((14 * power).roundToInt()) {
            val a = rnd(0f, TAU)
            val sp = rnd(0.1f, 1f) * t * 6f
            particles.spawn(
                ParticleSystem.GLOW, x, y, cos(a) * sp, sin(a) * sp, rnd(0.3f, 0.6f),
                rnd(0.4f, 0.9f) * t * (0.6f + power), pick(Theme.FIRE), d = 3f,
            )
        }
        repeat((18 * power).roundToInt()) {
            val a = rnd(0f, TAU)
            val sp = rnd(0.3f, 1f) * t * 10f
            particles.spawn(
                ParticleSystem.SQUARE, x, y, cos(a) * sp, sin(a) * sp - t * 3f, rnd(0.5f, 1f), rnd(0.12f, 0.26f) * t,
                pick(EXPLOSION_DEBRIS), g = t * 26f, d = 1f, vr = rnd(-1000f, 1000f),
            )
        }
        repeat((8 * power).roundToInt()) {
            particles.spawn(
                ParticleSystem.SMOKE, x + rnd(-0.4f, 0.4f) * t, y + rnd(-0.4f, 0.4f) * t,
                rnd(-1f, 1f) * t, -rnd(0.5f, 1.5f) * t, rnd(0.8f, 1.4f), t * 0.3f, 0xFF3B3363.toInt(),
                d = 1.5f, sz2 = t * rnd(1.2f, 2f),
            )
        }
        particles.spawn(ParticleSystem.RING, x, y, 0f, 0f, 0.55f, t * 0.3f, Theme.AMBER, sz2 = t * 4.5f * (0.4f + power))
        particles.spawn(ParticleSystem.RING, x, y, 0f, 0f, 0.8f, t * 0.2f, Theme.PINK, sz2 = t * 7f * (0.4f + power))
    }

    private fun celebrate() {
        val t = tile
        val bw = cols * t
        val bh = rows * t
        val small = if (width < dp(520f)) 0.7f else 1f
        fun burst(sx: Float, sy: Float, a0: Float, a1: Float, n: Int, radial: Boolean) {
            repeat(n) {
                val a = rnd(a0, a1)
                val sp = (if (radial) rnd(250f, 750f) else rnd(650f, 1300f)) * density * small
                particles.spawn(
                    ParticleSystem.CONFETTI, sx, sy, cos(a) * sp, sin(a) * sp, rnd(1.6f, 2.8f),
                    rnd(7f, 12f) * density, pick(Theme.CONFETTI), g = 900f * density, d = 1.6f, vr = rnd(-700f, 700f),
                )
            }
        }
        burst(originX, originY + bh, -1.45f, -0.6f, 70, false)
        burst(originX + bw, originY + bh, -2.55f, -1.7f, 70, false)
        burst(originX + bw / 2f, originY + bh / 2f, 0f, TAU, 60, true)
        val cx = originX + bw / 2f
        val cy = originY + bh / 2f
        particles.spawn(ParticleSystem.RING, cx, cy, 0f, 0f, 0.9f, t, Theme.TEAL, sz2 = max(bw, bh) * 0.9f)
        particles.spawn(ParticleSystem.RING, cx, cy, 0f, 0f, 1.2f, t * 0.5f, Theme.PINK, sz2 = max(bw, bh) * 1.2f)
        if (pendingBonus > 0) {
            scoreKeeper.addBonus(pendingBonus)
            scoreBumpAt = uiTime
            addText("+" + Strings.local(pendingBonus.toString()), cx, cy + t * 0.6f, Theme.AMBER, 1.5f, 1.6f)
            pendingBonus = 0
        }
        addText(Strings.t(Str.SECTOR_CLEAR), cx, cy - t * 0.4f, Theme.TEAL, 1.9f, 1.6f)
        sfx.play(SoundFx.WIN)
        haptics.success()
        flash = 0.7f
        flashColor = Theme.TEAL
        shake.add(0.35f)
    }

    // ───────────────────────── input ─────────────────────────

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (screen == Screen.PLAYING) scaleDetector.onTouchEvent(event)
        val x = event.x
        val y = event.y
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                if (!hasFocus()) requestFocus()
                showCursor = false
                downX = x
                downY = y
                lastX = x
                lastY = y
                downTime = now
                touchActive = true
                touchMoved = false
                multiTouch = false
                longFired = false
                pressedButton = buttonAt(x, y)
                downCell = if (!infiniteMode && screen == Screen.PLAYING && pressedButton < 0) cellAt(x, y) else -1
                infDownHas = false
                if (infiniteMode && screen == Screen.PLAYING && pressedButton < 0 && infCellAt(x, y)) {
                    infDownHas = true
                    infDownX = hitX
                    infDownY = hitY
                }
                panVX = 0f
                panVY = 0f
                camAnim = false
                lastMoveMs = event.eventTime
                if (event.isFromSource(InputDevice.SOURCE_MOUSE) && event.isButtonPressed(MotionEvent.BUTTON_SECONDARY)) {
                    if (infiniteMode) {
                        if (infDownHas) infToggleFlag(infDownX, infDownY)
                    } else if (downCell >= 0) {
                        toggleFlag(downCell)
                    }
                    touchActive = false
                    downCell = -1
                    infDownHas = false
                    pressedButton = -1
                    return true
                }
                pressIndex = downCell
                infPressHas = infDownHas
                infPressX = infDownX
                infPressY = infDownY
            }
            MotionEvent.ACTION_POINTER_DOWN -> {
                multiTouch = true
                clearPress()
                pressedButton = -1
                panVX = 0f
                panVY = 0f
            }
            MotionEvent.ACTION_MOVE -> {
                if (!touchMoved && hypot(x - downX, y - downY) > touchSlop) {
                    touchMoved = true
                    clearPress()
                }
                if (touchMoved && !multiTouch && !scaling && screen == Screen.PLAYING && canPan()) {
                    panBy(x - lastX, y - lastY, event.eventTime)
                }
                lastX = x
                lastY = y
            }
            MotionEvent.ACTION_UP -> {
                val tap = touchActive && !touchMoved && !multiTouch && !longFired
                touchActive = false
                clearPress()
                // Only fling when the finger was still moving as it lifted.
                if (event.eventTime - lastMoveMs > 80L || multiTouch || scaling) {
                    panVX = 0f
                    panVY = 0f
                }
                if (tap) {
                    performClick()
                    handleTap(x, y)
                }
                downCell = -1
                infDownHas = false
                pressedButton = -1
            }
            MotionEvent.ACTION_CANCEL -> {
                touchActive = false
                clearPress()
                panVX = 0f
                panVY = 0f
                downCell = -1
                infDownHas = false
                pressedButton = -1
            }
        }
        return true
    }

    override fun performClick(): Boolean {
        super.performClick()
        return true
    }

    override fun onGenericMotionEvent(event: MotionEvent): Boolean {
        if (screen == Screen.PLAYING && event.isFromSource(InputDevice.SOURCE_CLASS_POINTER)) {
            when (event.actionMasked) {
                MotionEvent.ACTION_HOVER_MOVE -> {
                    if (infiniteMode) {
                        infHoverHas = infCellAt(event.x, event.y)
                        if (infHoverHas) {
                            infHoverX = hitX
                            infHoverY = hitY
                            showCursor = false
                            cursorX = hitX
                            cursorY = hitY
                        }
                        return true
                    }
                    hoverIndex = cellAt(event.x, event.y)
                    if (hoverIndex >= 0) {
                        showCursor = false
                        cursorX = hoverIndex % cols
                        cursorY = hoverIndex / cols
                    }
                    return true
                }
                MotionEvent.ACTION_HOVER_EXIT -> {
                    clearHover()
                    return true
                }
                MotionEvent.ACTION_SCROLL -> {
                    val v = event.getAxisValue(MotionEvent.AXIS_VSCROLL)
                    zoomAt(zoom * (1f + v * 0.12f), event.x, event.y)
                    return true
                }
            }
        }
        return super.onGenericMotionEvent(event)
    }

    private fun handleTap(x: Float, y: Float) {
        val id = buttonAt(x, y)
        if (id >= 0) {
            onButton(id)
            return
        }
        if (screen != Screen.PLAYING) return
        if (infiniteMode) {
            if (!infCellAt(x, y)) return
            val gx = hitX
            val gy = hitY
            if (inf.isRevealed(gx, gy)) infPrimary(gx, gy) else if (flagMode) infToggleFlag(gx, gy) else infPrimary(gx, gy)
            return
        }
        val i = cellAt(x, y)
        if (i < 0) return
        if (board.isRevealed(i)) primary(i) else if (flagMode) toggleFlag(i) else primary(i)
    }

    private fun onButton(id: Int) {
        sfx.play(SoundFx.CLICK, volume = 0.6f)
        haptics.tick()
        when (id) {
            BTN_PLAY -> startSelected()
            BTN_SCORES -> openScores(if (infiniteSelected) INF_TAB else difficulty.ordinal)
            BTN_EXIT -> exit()
            BTN_SOUND -> toggleSound()
            BTN_PAUSE -> pause()
            BTN_RESUME -> resume()
            BTN_RESTART -> if (infiniteMode) {
                // Wiping a map is destructive: ask twice.
                if (confirmNew) {
                    confirmNew = false
                    startInfinite(false)
                } else {
                    confirmNew = true
                }
            } else {
                restart()
            }
            BTN_AGAIN -> restart()
            BTN_INF -> infiniteSelected = true
            BTN_INF_NEW -> if (confirmNew) {
                confirmNew = false
                startInfinite(false)
            } else {
                confirmNew = true
            }
            BTN_LANG -> toggleLanguage()
            BTN_ZOOM_IN -> zoomAt(zoom * 1.4f, infRect.centerX(), infRect.centerY())
            BTN_ZOOM_OUT -> zoomAt(zoom / 1.4f, infRect.centerX(), infRect.centerY())
            BTN_RECENTER -> recenter()
            BTN_MENU, BTN_BACK -> showMenu()
            BTN_FLAGMODE -> flagMode = !flagMode
            BTN_PLAY_TAB -> if (scoresTab == INF_TAB) startInfinite(true) else startGame(Difficulty.values()[scoresTab])
            BTN_CLEAR -> {
                if (confirmClear) {
                    store.clear()
                    scoresCache = emptyList()
                    refreshBests()
                    confirmClear = false
                } else {
                    confirmClear = true
                }
            }
            in BTN_DIFF0..BTN_DIFF0 + 2 -> {
                difficulty = Difficulty.values()[id - BTN_DIFF0]
                infiniteSelected = false
                confirmNew = false
            }
            in BTN_TAB0..BTN_TAB0 + INF_TAB -> {
                scoresTab = id - BTN_TAB0
                scoresCache = tabScores(scoresTab)
                confirmClear = false
            }
        }
    }

    private fun startSelected() {
        if (infiniteSelected) startInfinite(true) else startGame(difficulty)
    }

    /** Menu mode order: Easy -> Medium -> Hard -> Infinite -> Easy. */
    private fun cycleMode(dir: Int) {
        confirmNew = false
        if (infiniteSelected) {
            infiniteSelected = false
            difficulty = if (dir > 0) Difficulty.EASY else Difficulty.HARD
        } else if (dir > 0 && difficulty == Difficulty.HARD || dir < 0 && difficulty == Difficulty.EASY) {
            infiniteSelected = true
        } else {
            difficulty = if (dir > 0) difficulty.next() else difficulty.previous()
        }
        sfx.play(SoundFx.TICK)
    }

    private fun toggleSound() {
        sfx.enabled = !sfx.enabled
        settings.sound = sfx.enabled
        if (sfx.enabled) sfx.play(SoundFx.CLICK)
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean {
        val handled = when (screen) {
            Screen.MENU -> when (keyCode) {
                KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_A -> { cycleMode(-1); true }
                KeyEvent.KEYCODE_DPAD_RIGHT, KeyEvent.KEYCODE_D -> { cycleMode(1); true }
                KeyEvent.KEYCODE_1 -> { difficulty = Difficulty.EASY; infiniteSelected = false; true }
                KeyEvent.KEYCODE_2 -> { difficulty = Difficulty.MEDIUM; infiniteSelected = false; true }
                KeyEvent.KEYCODE_3 -> { difficulty = Difficulty.HARD; infiniteSelected = false; true }
                KeyEvent.KEYCODE_4, KeyEvent.KEYCODE_I -> { infiniteSelected = true; true }
                KeyEvent.KEYCODE_L -> { toggleLanguage(); true }
                KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER, KeyEvent.KEYCODE_DPAD_CENTER,
                KeyEvent.KEYCODE_SPACE, KeyEvent.KEYCODE_BUTTON_A, KeyEvent.KEYCODE_BUTTON_START -> { startSelected(); true }
                KeyEvent.KEYCODE_H -> { openScores(if (infiniteSelected) INF_TAB else difficulty.ordinal); true }
                KeyEvent.KEYCODE_M -> { toggleSound(); true }
                else -> false
            }
            Screen.PLAYING -> handleGameKey(keyCode, event)
            Screen.PAUSED -> when (keyCode) {
                KeyEvent.KEYCODE_P, KeyEvent.KEYCODE_ESCAPE, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_SPACE,
                KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_BUTTON_START, KeyEvent.KEYCODE_BUTTON_A -> { resume(); true }
                KeyEvent.KEYCODE_R -> { if (!infiniteMode) restart(); true }
                KeyEvent.KEYCODE_Q -> { showMenu(); true }
                KeyEvent.KEYCODE_M -> { toggleSound(); true }
                else -> false
            }
            Screen.GAME_OVER -> when (keyCode) {
                KeyEvent.KEYCODE_R, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_SPACE, KeyEvent.KEYCODE_DPAD_CENTER,
                KeyEvent.KEYCODE_BUTTON_A, KeyEvent.KEYCODE_BUTTON_START -> { restart(); true }
                KeyEvent.KEYCODE_ESCAPE, KeyEvent.KEYCODE_Q -> { showMenu(); true }
                else -> false
            }
            Screen.SCORES -> when (keyCode) {
                KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_A -> { onButton(BTN_TAB0 + (scoresTab + INF_TAB) % (INF_TAB + 1)); true }
                KeyEvent.KEYCODE_DPAD_RIGHT, KeyEvent.KEYCODE_D -> { onButton(BTN_TAB0 + (scoresTab + 1) % (INF_TAB + 1)); true }
                KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_BUTTON_A -> { onButton(BTN_PLAY_TAB); true }
                KeyEvent.KEYCODE_ESCAPE -> { showMenu(); true }
                else -> false
            }
        }
        return handled || super.onKeyDown(keyCode, event)
    }

    private fun handleGameKey(keyCode: Int, event: KeyEvent): Boolean {
        if (infiniteMode && !showCursor) snapCursorToCenter()
        var dx = 0
        var dy = 0
        when (keyCode) {
            KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_A -> dx = -1
            KeyEvent.KEYCODE_DPAD_RIGHT, KeyEvent.KEYCODE_D -> dx = 1
            KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_W -> dy = -1
            KeyEvent.KEYCODE_DPAD_DOWN, KeyEvent.KEYCODE_S -> dy = 1
            KeyEvent.KEYCODE_SPACE, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER, KeyEvent.KEYCODE_DPAD_CENTER,
            KeyEvent.KEYCODE_J, KeyEvent.KEYCODE_Z, KeyEvent.KEYCODE_BUTTON_A -> {
                if (event.repeatCount == 0) {
                    showCursor = true
                    if (infiniteMode) infPrimary(cursorX, cursorY) else primary(cursorY * cols + cursorX)
                }
                return true
            }
            KeyEvent.KEYCODE_F, KeyEvent.KEYCODE_X, KeyEvent.KEYCODE_K, KeyEvent.KEYCODE_BUTTON_X -> {
                if (event.repeatCount == 0) {
                    showCursor = true
                    if (infiniteMode) infToggleFlag(cursorX, cursorY) else toggleFlag(cursorY * cols + cursorX)
                }
                return true
            }
            KeyEvent.KEYCODE_E, KeyEvent.KEYCODE_BUTTON_Y -> {
                flagMode = !flagMode
                return true
            }
            KeyEvent.KEYCODE_P, KeyEvent.KEYCODE_ESCAPE, KeyEvent.KEYCODE_BUTTON_START -> {
                pause()
                return true
            }
            KeyEvent.KEYCODE_R -> {
                if (!infiniteMode) restart() // an infinite map is never wiped by one stray key
                return true
            }
            KeyEvent.KEYCODE_M -> {
                toggleSound()
                return true
            }
            KeyEvent.KEYCODE_PLUS, KeyEvent.KEYCODE_EQUALS, KeyEvent.KEYCODE_NUMPAD_ADD -> {
                zoomBy(1.25f)
                return true
            }
            KeyEvent.KEYCODE_MINUS, KeyEvent.KEYCODE_NUMPAD_SUBTRACT -> {
                zoomBy(0.8f)
                return true
            }
            KeyEvent.KEYCODE_C -> {
                if (infiniteMode) recenter()
                return infiniteMode
            }
            else -> return false
        }
        if (!showCursor) {
            showCursor = true
        } else {
            cursorX = if (infiniteMode) cursorX + dx else (cursorX + dx).coerceIn(0, cols - 1)
            cursorY = if (infiniteMode) cursorY + dy else (cursorY + dy).coerceIn(0, rows - 1)
            sfx.play(SoundFx.TICK, volume = 0.4f)
        }
        clearHover()
        ensureCursorVisible()
        return true
    }

    private fun zoomBy(f: Float) {
        val r = if (infiniteMode) infRect else boardRect
        zoomAt(zoom * f, r.centerX(), r.centerY())
    }

    private fun ensureCursorVisible() {
        if (infiniteMode) {
            ensureInfCursorVisible()
            return
        }
        if (!canPan()) return
        val t = tile
        val m = t * 0.5f
        val x = originX + cursorX * t
        val y = originY + cursorY * t
        if (x < boardRect.left + m) originX += boardRect.left + m - x
        else if (x + t > boardRect.right - m) originX -= x + t - (boardRect.right - m)
        if (y < boardRect.top + m) originY += boardRect.top + m - y
        else if (y + t > boardRect.bottom - m) originY -= y + t - (boardRect.bottom - m)
        clampCamera()
    }

    // ───────────────────────── rendering ─────────────────────────

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        btnCount = 0
        paint.style = Paint.Style.FILL
        paint.shader = bgShader
        canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), paint)
        paint.shader = null
        paint.color = 0x22A78BFA
        paint.strokeWidth = dp(1.6f)
        paint.strokeCap = Paint.Cap.ROUND
        canvas.drawPoints(gridPoints, paint)
        paint.strokeCap = Paint.Cap.BUTT
        when (screen) {
            Screen.MENU -> drawMenu(canvas)
            Screen.SCORES -> drawScores(canvas)
            else -> {
                drawGame(canvas)
                if (screen == Screen.PAUSED) drawPause(canvas)
                if (screen == Screen.GAME_OVER) drawGameOver(canvas)
            }
        }
    }

    private fun drawGame(canvas: Canvas) {
        val s = ensureSprites()
        canvas.save()
        if (shake.trauma > 0.001f) {
            canvas.translate(shake.offsetX, shake.offsetY)
            canvas.rotate(shake.rotation, width / 2f, height / 2f)
        }
        canvas.save()
        canvas.clipRect(0f, hudRect.bottom, width.toFloat(), barRect.top)
        if (infiniteMode) {
            drawInfinite(canvas, s)
        } else {
            drawBoardFrame(canvas)
            drawCells(canvas, s)
        }
        drawCursor(canvas)
        drawHold(canvas)
        canvas.restore()
        particles.draw(canvas)
        drawTexts(canvas)
        canvas.restore()
        drawHud(canvas)
        drawBar(canvas)
        if (flash > 0.01f) {
            paint.style = Paint.Style.FILL
            paint.color = flashColor
            paint.alpha = (flash * 110).toInt().coerceIn(0, 255)
            canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), paint)
        }
    }

    private fun drawInfinite(canvas: Canvas, s: TileSprites) {
        val f = infFrame
        f.field = inf
        f.sprites = s
        f.rect.set(infRect)
        f.camX = camX
        f.camY = camY
        f.tile = tile
        f.now = now
        f.ready = inf.status == InfiniteField.Status.READY
        f.over = inf.isOver
        f.hoverHas = infHoverHas
        f.hoverX = infHoverX
        f.hoverY = infHoverY
        f.cursorHas = showCursor
        f.cursorX = cursorX
        f.cursorY = cursorY
        f.pressHas = infPressHas
        f.pressX = infPressX
        f.pressY = infPressY
        f.pressNeighbors = infPressHas && !inf.isOver && inf.isRevealed(infPressX, infPressY) &&
            inf.adjacentMines(infPressX, infPressY) > 0
        f.lossAt = if (inf.isOver) infLossAt else Float.MAX_VALUE
        infRenderer.draw(canvas, f)
    }

    private fun drawBoardFrame(canvas: Canvas) {
        val t = tile
        val pad = max(dp(6f), t * 0.22f)
        rect.set(originX - pad, originY - pad, originX + cols * t + pad, originY + rows * t + pad)
        val r = max(dp(10f), t * 0.45f)
        val accent = when (board.status) {
            Minefield.Status.LOST -> Theme.ROSE
            Minefield.Status.WON -> Theme.TEAL
            else -> Theme.VIOLET
        }
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = dp(8f)
        paint.color = accent
        paint.alpha = 26
        canvas.drawRoundRect(rect, r, r, paint)
        paint.style = Paint.Style.FILL
        paint.color = Theme.BOARD
        canvas.drawRoundRect(rect, r, r, paint)
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = dp(1.5f)
        paint.color = accent
        paint.alpha = 128
        canvas.drawRoundRect(rect, r, r, paint)
        paint.style = Paint.Style.FILL
    }

    private fun sprite(canvas: Canvas, bmp: Bitmap, cx: Float, cy: Float, full: Float, scale: Float, alpha: Int = 255) {
        if (scale <= 0f || alpha <= 0) return
        val h = full * scale / 2f
        dst.set(cx - h, cy - h, cx + h, cy + h)
        bitmapPaint.alpha = alpha.coerceIn(0, 255)
        canvas.drawBitmap(bmp, null, dst, bitmapPaint)
    }

    private fun drawCells(canvas: Canvas, s: TileSprites) {
        val t = tile
        val full = s.full * (t / s.tile)
        val half = t / 2f
        val ready = board.status == Minefield.Status.READY
        val over = board.isOver
        val showMark = board.status == Minefield.Status.LOST && now >= lossMarkAt
        val cursorI = if (showCursor) cursorY * cols + cursorX else -1
        val pressNbrs: IntArray? =
            if (pressIndex >= 0 && !over && board.isRevealed(pressIndex) && board.adjacentMines(pressIndex) > 0) {
                board.neighbors[pressIndex]
            } else {
                null
            }
        val flagBase = (s.pad + s.tile * 0.78f) / s.full
        val x0 = max(0, floor((boardRect.left - originX) / t).toInt())
        val x1 = min(cols - 1, floor((boardRect.right - originX) / t).toInt())
        val y0 = max(0, floor((boardRect.top - originY) / t).toInt())
        val y1 = min(rows - 1, floor((boardRect.bottom - originY) / t).toInt())

        for (gy in y0..y1) {
            for (gx in x0..x1) {
                val i = gy * cols + gx
                val intro = (now - introAt[i]) / INTRO_ANIM
                if (intro <= 0f) continue
                val iscale = if (intro < 1f) easeOutBack(intro) else 1f
                val cx = originX + gx * t + half
                val cy = originY + gy * t + half

                if (now >= showAt[i]) {
                    val rt = (now - showAt[i]) / REVEAL_ANIM
                    val boom = i == board.explodedIndex
                    sprite(canvas, if (boom) s.boom else s.revealed, cx, cy, full, 1f)
                    if (board.isMine(i)) {
                        val ms = if (rt < 1f) easeOutBack(min(1f, rt * 1.2f))
                        else 1f + (if (boom) sin(now * 10f) * 0.05f else 0f)
                        sprite(canvas, s.mine, cx, cy, full, ms)
                    } else {
                        val adj = board.adjacentMines(i)
                        val num = s.numbers[adj]
                        if (adj > 0 && num != null) {
                            sprite(canvas, num, cx, cy, full, if (rt < 1f) max(0f, easeOutBack(rt)) else 1f)
                        }
                    }
                    if (rt < 1f) {
                        // The tile cap pops off: scales up, lifts and fades.
                        sprite(canvas, s.hidden, cx, cy - rt * t * 0.12f, full, 1f + rt * 0.4f, ((1f - rt) * 255).toInt())
                    }
                    continue
                }

                val flagged = board.isFlagged(i)
                var img = s.hidden
                if (!flagged && !over && (i == pressIndex || (pressNbrs != null && pressNbrs.contains(i)))) {
                    img = s.pressed
                } else if (!over && (i == hoverIndex || i == cursorI)) {
                    img = s.hover
                }
                sprite(canvas, img, cx, cy, full, iscale)

                if (ready && img === s.hidden) {
                    val wave = sin(now * 2.4f - (gx + gy) * 0.35f)
                    if (wave > 0.8f) sprite(canvas, s.hover, cx, cy, full, iscale, ((wave - 0.8f) * 2.5f * 255).toInt())
                }

                val ht = now - hintAt[i]
                if (ht < 0.45f) {
                    paint.style = Paint.Style.STROKE
                    paint.strokeWidth = max(dp(1.5f), t * 0.07f)
                    paint.color = Theme.ROSE
                    paint.alpha = ((1f - ht / 0.45f) * 230).toInt()
                    rect.set(cx - half + t * 0.1f, cy - half + t * 0.1f, cx + half - t * 0.1f, cy + half - t * 0.1f)
                    canvas.drawRoundRect(rect, t * 0.18f, t * 0.18f, paint)
                    paint.style = Paint.Style.FILL
                }

                if (flagged && now >= flagAt[i]) {
                    val ft = (now - flagAt[i]) / 0.42f
                    var fy = cy
                    var sx = 1f
                    var sy: Float
                    if (ft < 1f) {
                        fy = cy - (1f - easeOutBounce(ft)) * t * 0.75f
                        val sq = if (ft > 0.3f && ft < 0.55f) sin(((ft - 0.3f) / 0.25f) * PI.toFloat()) * 0.2f else 0f
                        sx = 1f + sq
                        sy = 1f - sq
                    } else {
                        sy = 1f + sin(now * 3f + i) * 0.025f
                    }
                    val dd = now - denyAt[i]
                    val fx = if (dd < 0.3f) cx + sin(dd * 70f) * t * 0.1f * (1f - dd / 0.3f) else cx
                    val base = full * iscale
                    val sw = base * sx
                    val sh = base * sy
                    val top = fy - base / 2f + flagBase * (base - sh)
                    dst.set(fx - sw / 2f, top, fx + sw / 2f, top + sh)
                    bitmapPaint.alpha = 255
                    canvas.drawBitmap(s.flag, null, dst, bitmapPaint)
                    if (showMark && !board.isMine(i)) {
                        sprite(canvas, s.cross, cx, cy, full, min(1f, (now - lossMarkAt) / 0.2f))
                    }
                } else if (!flagged) {
                    val ut = (now - unflagAt[i]) / 0.22f
                    if (ut >= 0f && ut < 1f) {
                        sprite(canvas, s.flag, cx, cy - ut * t * 0.35f, full, 1f - ut * 0.4f, ((1f - ut) * 255).toInt())
                    }
                }
            }
        }
    }

    private fun drawCursor(canvas: Canvas) {
        if (!showCursor || isOver()) return
        val t = tile
        val x = if (infiniteMode) infScreenX(cursorDX.toDouble()) else originX + cursorDX * t
        val y = if (infiniteMode) infScreenY(cursorDY.toDouble()) else originY + cursorDY * t
        val p = 0.5f + 0.5f * sin(now * 7f)
        val o = t * 0.04f + p * t * 0.05f
        rect.set(x - o, y - o, x + t + o, y + t + o)
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = max(dp(4f), t * 0.18f)
        paint.color = Theme.CYAN
        paint.alpha = 40
        canvas.drawRoundRect(rect, t * 0.28f, t * 0.28f, paint)
        paint.strokeWidth = max(dp(2f), t * 0.07f)
        paint.alpha = (180 + 75 * p).toInt()
        canvas.drawRoundRect(rect, t * 0.28f, t * 0.28f, paint)
        paint.style = Paint.Style.FILL
    }

    private fun drawHold(canvas: Canvas) {
        val hasDown = if (infiniteMode) infDownHas else downCell >= 0
        if (!touchActive || touchMoved || multiTouch || longFired || !hasDown || screen != Screen.PLAYING) return
        val revealed = if (infiniteMode) inf.isRevealed(infDownX, infDownY) else board.isRevealed(downCell)
        val zero = revealed && (if (infiniteMode) inf.adjacentMines(infDownX, infDownY) else board.adjacentMines(downCell)) == 0
        if (isOver() || zero) return
        val p = (now - downTime) / LONG_PRESS
        if (p < 0.2f) return
        val q = min(1f, (p - 0.2f) / 0.8f)
        val cx = if (infiniteMode) infCenterX(infDownX) else centerX(downCell)
        val cy = if (infiniteMode) infCenterY(infDownY) else centerY(downCell)
        val r = max(tile * 0.8f, dp(30f))
        rect.set(cx - r, cy - r, cx + r, cy + r)
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = max(dp(3f), tile * 0.12f)
        paint.strokeCap = Paint.Cap.ROUND
        paint.color = 0x24FFFFFF
        canvas.drawArc(rect, 0f, 360f, false, paint)
        paint.color = if (flagMode || revealed) Theme.CYAN else 0xFFFF5FA2.toInt()
        canvas.drawArc(rect, -90f, 360f * q, false, paint)
        paint.style = Paint.Style.FILL
        paint.strokeCap = Paint.Cap.BUTT
    }

    private fun drawTexts(canvas: Canvas) {
        if (texts.isEmpty()) return
        val base = (tile * 0.5f).coerceIn(dp(14f), dp(26f))
        textPaint.typeface = titleTypeface
        textPaint.textAlign = Paint.Align.CENTER
        textPaint.clearShadowLayer()
        textPaint.strokeJoin = Paint.Join.ROUND
        for (ft in texts) {
            val age = ft.maxLife - ft.life
            val a = min(1f, ft.life / 0.35f)
            val sc = if (age < 0.18f) easeOutBack(age / 0.18f) else 1f
            textPaint.textSize = max(1f, base * ft.scale * sc)
            val yy = ft.y - (textPaint.ascent() + textPaint.descent()) / 2f
            textPaint.style = Paint.Style.STROKE
            textPaint.strokeWidth = max(dp(3f), textPaint.textSize * 0.2f)
            textPaint.color = 0xFF0A081E.toInt()
            textPaint.alpha = (a * 230).toInt()
            canvas.drawText(ft.text, ft.x, yy, textPaint)
            textPaint.style = Paint.Style.FILL
            textPaint.color = ft.color
            textPaint.alpha = (a * 255).toInt()
            canvas.drawText(ft.text, ft.x, yy, textPaint)
        }
    }

    // ───────────────────────── HUD + bar ─────────────────────────

    private fun drawHud(canvas: Canvas) {
        val size = dp(42f)
        val cy = hudRect.centerY()
        val w = width.toFloat()
        iconButton(canvas, BTN_PAUSE, dp(12f), cy - size / 2f, size, ICON_PAUSE)

        // classic: mines left · infinite: sections completed
        val counter = if (infiniteMode) inf.completedSections else board.minesLeft
        if (counter != cachedMines) {
            cachedMines = counter
            minesStr = Strings.local(counter.toString())
        }
        chip(
            canvas, dp(12f) + size + dp(8f), cy - size / 2f, dp(66f), size, minesStr,
            if (infiniteMode) Theme.TEAL else Theme.ROSE, if (infiniteMode) ICON_GRID else ICON_MINE,
        )

        val sec = elapsed.toInt()
        if (sec != cachedSecond) {
            cachedSecond = sec
            timeStr = Strings.time(sec)
        }
        iconButton(canvas, BTN_SOUND, w - dp(12f) - size, cy - size / 2f, size, if (sfx.enabled) ICON_SOUND else ICON_MUTE)
        chip(canvas, w - dp(12f) - size - dp(8f) - dp(76f), cy - size / 2f, dp(76f), size, timeStr, Theme.CYAN, ICON_CLOCK)

        val shown = displayScore.roundToInt()
        if (shown != cachedScore) {
            cachedScore = shown
            scoreStr = Strings.num(shown)
        }
        val bt = (uiTime - scoreBumpAt) / 0.32f
        val bump = if (bt in 0f..1f) sin(bt * PI.toFloat()) * 0.18f else 0f
        val scoreColor = if (infiniteMode) {
            if (inf.isOver) 0xFFFECDD3.toInt() else Color.WHITE
        } else {
            when (board.status) {
                Minefield.Status.WON -> Theme.TEAL
                Minefield.Status.LOST -> 0xFFFECDD3.toInt()
                else -> Color.WHITE
            }
        }
        text(canvas, scoreStr, w / 2f, cy - dp(7f), 27f * (1f + bump), scoreColor, glow = Theme.VIOLET, typeface = titleTypeface)

        val combo = scoreKeeper.combo
        if (combo != cachedCombo) {
            cachedCombo = combo
            comboStr = Strings.fmt(Str.COMBO, Strings.combo(combo))
        }
        val hot = combo > 1f
        text(canvas, comboStr, w / 2f - dp(4f), cy + dp(17f), 10f, if (hot) Theme.PINK else 0x99A78BFA.toInt(), align = Paint.Align.RIGHT)
        val rem = if (isOver()) 0f else scoreKeeper.comboRemaining(now)
        rect.set(w / 2f + dp(4f), cy + dp(14.5f), w / 2f + dp(60f), cy + dp(19.5f))
        paint.style = Paint.Style.FILL
        paint.color = 0x1AFFFFFF
        canvas.drawRoundRect(rect, dp(3f), dp(3f), paint)
        if (rem > 0f) {
            rect.right = rect.left + rect.width() * rem
            paint.color = if (hot) Theme.PINK else Theme.CYAN
            canvas.drawRoundRect(rect, dp(3f), dp(3f), paint)
        }
    }

    private fun drawBar(canvas: Canvas) {
        val cy = barRect.centerY()
        val h = dp(46f)
        val w = width.toFloat()
        val pillW = dp(82f)
        val x = dp(12f)
        rect.set(x, cy - h / 2f, x + pillW * 2 + dp(8f), cy + h / 2f)
        panel(canvas, rect, dp(16f), 0xA60A0820.toInt(), Theme.PANEL_STROKE)
        registerButton(BTN_FLAGMODE, rect)
        val ax = x + dp(4f) + pillW * modeAnim
        rect2.set(ax, cy - h / 2f + dp(4f), ax + pillW, cy + h / 2f - dp(4f))
        val activeColor = if (flagMode) Theme.PINK else Theme.CYAN
        paint.style = Paint.Style.FILL
        paint.color = activeColor
        paint.alpha = 46
        canvas.drawRoundRect(rect2, dp(12f), dp(12f), paint)
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = dp(1f)
        paint.alpha = 140
        canvas.drawRoundRect(rect2, dp(12f), dp(12f), paint)
        paint.style = Paint.Style.FILL
        val digColor = if (flagMode) 0x80DDD6FE.toInt() else 0xFFA5F3FC.toInt()
        val flagColor = if (flagMode) 0xFFFBCFE8.toInt() else 0x80DDD6FE.toInt()
        drawIcon(canvas, ICON_SHOVEL, x + dp(4f) + dp(22f), cy, dp(17f), digColor)
        text(canvas, Strings.t(Str.DIG), x + dp(4f) + dp(36f), cy, 14f, digColor, align = Paint.Align.LEFT)
        drawIcon(canvas, ICON_FLAG, x + dp(4f) + pillW + dp(20f), cy, dp(17f), flagColor)
        text(canvas, Strings.t(Str.FLAG), x + dp(4f) + pillW + dp(34f), cy, 14f, flagColor, align = Paint.Align.LEFT)

        var rw = dp(112f)
        if (infiniteMode) {
            // zoom out · zoom in · jump back to where you last played
            val bs = dp(44f)
            val gapB = dp(6f)
            val room = w - dp(12f) - (x + pillW * 2 + dp(18f))
            val n = if (room >= bs * 3 + gapB * 2 + dp(10f)) 3 else 2
            rw = bs * n + gapB * (n - 1)
            var bx = w - dp(12f) - rw
            iconButton(canvas, BTN_ZOOM_OUT, bx, cy - bs / 2f, bs, ICON_ZOOM_OUT)
            bx += bs + gapB
            iconButton(canvas, BTN_ZOOM_IN, bx, cy - bs / 2f, bs, ICON_ZOOM_IN)
            if (n == 3) {
                bx += bs + gapB
                iconButton(canvas, BTN_RECENTER, bx, cy - bs / 2f, bs, ICON_TARGET)
            }
        } else {
            rect.set(w - dp(12f) - rw, cy - h / 2f, w - dp(12f), cy + h / 2f)
            button(canvas, BTN_RESTART, rect, Strings.t(Str.RESTART), icon = ICON_RESTART, textSizeDp = 14f)
        }

        val midL = x + pillW * 2 + dp(18f)
        val midR = w - dp(12f) - rw - dp(10f)
        if (midR - midL > dp(110f)) {
            val ready = if (infiniteMode) inf.status == InfiniteField.Status.READY else board.status == Minefield.Status.READY
            val hint = Strings.t(
                if (infiniteMode) (if (ready) Str.INF_HINT_FIRST else Str.INF_HINT)
                else (if (ready) Str.HINT_FIRST else Str.HINT_HOLD),
            )
            text(canvas, hint, (midL + midR) / 2f, cy, 11f, Theme.TEXT_DIM)
        }
    }

    // ───────────────────────── overlays ─────────────────────────

    private fun drawPause(canvas: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        paint.style = Paint.Style.FILL
        paint.color = 0xF207051A.toInt()
        canvas.drawRect(0f, 0f, w, h, paint)
        val pw = min(w - dp(32f), dp(360f))
        val ph = dp(340f)
        rect.set(w / 2f - pw / 2f, h / 2f - ph / 2f, w / 2f + pw / 2f, h / 2f + ph / 2f)
        panel(canvas, rect, dp(26f), Theme.PANEL, Theme.PANEL_STROKE)
        val top = rect.top
        text(canvas, Strings.t(Str.PAUSE_TOP), w / 2f, top + dp(34f), 11f, Theme.CYAN)
        text(canvas, Strings.t(Str.PAUSED), w / 2f, top + dp(74f), 42f, Color.WHITE, glow = Theme.VIOLET, typeface = titleTypeface)
        text(canvas, Strings.t(if (infiniteMode) Str.INF_PAUSE_SUB else Str.PAUSE_SUB), w / 2f, top + dp(108f), 13f, Theme.TEXT_DIM)
        val bw = pw - dp(48f)
        var y = top + dp(134f)
        rect2.set(w / 2f - bw / 2f, y, w / 2f + bw / 2f, y + dp(52f))
        button(canvas, BTN_RESUME, rect2, Strings.t(Str.RESUME), primary = true, icon = ICON_PLAY)
        y += dp(62f)
        rect2.set(w / 2f - bw / 2f, y, w / 2f + bw / 2f, y + dp(48f))
        val restartLabel = when {
            !infiniteMode -> Strings.t(Str.RESTART)
            confirmNew -> Strings.t(Str.TAP_CONFIRM)
            else -> Strings.t(Str.NEW_MAP)
        }
        button(
            canvas, BTN_RESTART, rect2, restartLabel, icon = ICON_RESTART,
            accent = if (confirmNew) Theme.ROSE else Theme.VIOLET,
        )
        y += dp(58f)
        val half = (bw - dp(10f)) / 2f
        rect2.set(w / 2f - bw / 2f, y, w / 2f - bw / 2f + half, y + dp(48f))
        button(canvas, BTN_MENU, rect2, Strings.t(Str.MENU), icon = ICON_HOME)
        rect2.set(w / 2f + bw / 2f - half, y, w / 2f + bw / 2f, y + dp(48f))
        button(canvas, BTN_SOUND, rect2, Strings.t(if (sfx.enabled) Str.SOUND else Str.MUTED), icon = if (sfx.enabled) ICON_SOUND else ICON_MUTE)
    }

    private fun drawGameOver(canvas: Canvas) {
        val r = lastResult ?: return
        val w = width.toFloat()
        val h = height.toFloat()
        val appear = min(1f, (uiTime - overShownAt) / 0.4f)
        paint.style = Paint.Style.FILL
        paint.color = Theme.SCRIM
        paint.alpha = (179 * appear).toInt()
        canvas.drawRect(0f, 0f, w, h, paint)

        val pw = min(w - dp(28f), dp(400f))
        val ph = min(h - dp(32f), dp(470f))
        val k = ph / dp(470f)
        rect.set(w / 2f - pw / 2f, h / 2f - ph / 2f, w / 2f + pw / 2f, h / 2f + ph / 2f)
        canvas.save()
        val pop = easeOutBack(appear)
        canvas.scale(0.86f + 0.14f * pop, 0.86f + 0.14f * pop, w / 2f, h / 2f)
        val accent = if (r.won) Theme.TEAL else Theme.ROSE
        paint.color = accent
        paint.alpha = 40
        rect2.set(rect)
        rect2.inset(-dp(6f), -dp(6f))
        canvas.drawRoundRect(rect2, dp(30f), dp(30f), paint)
        panel(canvas, rect, dp(26f), Theme.PANEL, accent)

        val top = rect.top
        val cx = w / 2f
        val d = r.difficulty
        val inf = r.infinite
        val head = if (inf) Strings.fmt(Str.INF_OVER_HEAD, r.sectionsCleared)
        else Strings.fmt(Str.OVER_HEAD, Strings.label(d).uppercase(), d.cols, d.rows, d.mines)
        text(canvas, head, cx, top + dp(30f) * k, 11f, if (inf) Theme.TEAL else Theme.DIFFICULTY_COLORS[d.ordinal])
        text(
            canvas, Strings.t(if (r.won) Str.SECTOR_CLEARED else Str.DETONATED), cx, top + dp(66f) * k,
            32f * min(1f, pw / dp(360f)), accent, glow = accent, typeface = titleTypeface,
        )
        val tally = ((uiTime - overShownAt - 0.25f) / 1f).coerceIn(0f, 1f)
        val ease = 1f - (1f - tally).pow(4)
        text(canvas, Strings.t(Str.SCORE), cx, top + dp(100f) * k, 11f, Theme.TEXT_DIM)
        text(
            canvas, Strings.num((r.score * ease).roundToInt()), cx, top + dp(136f) * k,
            44f, Color.WHITE, glow = Theme.VIOLET, typeface = titleTypeface,
        )
        if (r.highScoreRank > 0) {
            val pulse = 0.5f + 0.5f * sin(uiTime * 4.5f)
            rect2.set(cx - dp(120f), top + dp(166f) * k, cx + dp(120f), top + dp(166f) * k + dp(30f))
            paint.style = Paint.Style.FILL
            paint.color = Theme.AMBER
            paint.alpha = (30 + 40 * pulse).toInt()
            canvas.drawRoundRect(rect2, dp(15f), dp(15f), paint)
            paint.style = Paint.Style.STROKE
            paint.strokeWidth = dp(1f)
            paint.alpha = 160
            canvas.drawRoundRect(rect2, dp(15f), dp(15f), paint)
            paint.style = Paint.Style.FILL
            text(canvas, Strings.fmt(Str.NEW_HIGH, r.highScoreRank), cx, rect2.centerY(), 13f, Theme.AMBER)
        } else {
            val best = bestCache[if (inf) INF_TAB else d.ordinal]?.score ?: 0
            text(canvas, Strings.fmt(Str.BEST, best), cx, top + dp(181f) * k, 13f, Theme.TEXT_DIM)
        }

        val statsTop = top + dp(210f) * k
        val sw = (pw - dp(48f) - dp(16f)) / 3f
        val labels = arrayOf(Strings.t(Str.TIME), Strings.t(Str.BEST_COMBO), Strings.t(if (inf) Str.SECTIONS else Str.CLEARED))
        val values = arrayOf(
            Strings.time(r.timeSec.toInt()),
            "×" + Strings.combo(r.bestCombo),
            if (inf) Strings.num(r.sectionsCleared) else Strings.local("${(r.revealed * 100f / max(1, r.totalSafe)).roundToInt()}%"),
        )
        for (i in 0 until 3) {
            val lx = rect.left + dp(24f) + i * (sw + dp(8f))
            rect2.set(lx, statsTop, lx + sw, statsTop + dp(58f) * k)
            panel(canvas, rect2, dp(14f), 0x0DFFFFFF, 0x14FFFFFF)
            text(canvas, labels[i], rect2.centerX(), rect2.top + dp(17f) * k, 9f, Theme.TEXT_DIM)
            text(canvas, values[i], rect2.centerX(), rect2.top + dp(39f) * k, 17f, Color.WHITE)
        }

        val rowsTop = statsTop + dp(74f) * k
        val rowLabels = if (inf) arrayOf(Strings.t(Str.ROW_TILES), Strings.t(Str.ROW_SECTION_BONUS), Strings.t(Str.ROW_REVEALED))
        else arrayOf(Strings.t(Str.ROW_TILES), Strings.t(Str.ROW_CLEAR_BONUS), Strings.t(Str.ROW_SPEED_BONUS))
        val rowValues = if (inf) intArrayOf(r.tilePoints, r.sectionBonus, r.revealed) else intArrayOf(r.tilePoints, r.winBonus, r.timeBonus)
        for (i in 0 until 3) {
            val yy = rowsTop + i * dp(24f) * k
            val dim = !inf && i > 0 && !r.won
            val alpha = if (dim) 100 else 255
            val plus = if (inf && i == 2) "" else "+"
            val lx = mx(rect.left + dp(28f), rect.left, rect.right)
            val rx = mx(rect.right - dp(28f), rect.left, rect.right)
            text(canvas, rowLabels[i], lx, yy, 13f, Theme.TEXT_DIM, align = startAlign(), alpha = alpha)
            text(canvas, plus + Strings.num(rowValues[i]), rx, yy, 13f, Color.WHITE, align = endAlign(), alpha = alpha)
        }

        val by = rect.bottom - dp(24f) - dp(52f)
        val half = (pw - dp(48f) - dp(10f)) / 2f
        rect2.set(rect.left + dp(24f), by, rect.left + dp(24f) + half, by + dp(52f))
        button(canvas, BTN_MENU, rect2, Strings.t(Str.MENU), icon = ICON_HOME)
        rect2.set(rect.right - dp(24f) - half, by, rect.right - dp(24f), by + dp(52f))
        button(canvas, BTN_AGAIN, rect2, Strings.t(Str.PLAY_AGAIN), primary = true, icon = ICON_RESTART)
        canvas.restore()
    }

    // ───────────────────────── menu + scores ─────────────────────────

    private fun drawMenu(canvas: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat() - insetTop - insetBottom
        val landscape = w > h * 1.25f
        val k = if (landscape) min(1f, h / dp(430f)) else min(1f, min(h / dp(840f), w / dp(380f)))
        val heroX = if (landscape) w * 0.29f else w / 2f
        val menuX = if (landscape) w * 0.68f else w / 2f
        val heroH = dp(290f) * k
        val menuH = dp(118f + 10f + 64f + 18f + 62f + 14f + 50f) * k
        val heroTop: Float
        val menuTop: Float
        if (landscape) {
            heroTop = insetTop + (h - heroH) / 2f
            menuTop = insetTop + (h - menuH) / 2f
        } else {
            val total = heroH + dp(20f) * k + menuH
            heroTop = insetTop + (h - total) / 2f
            menuTop = heroTop + heroH + dp(20f) * k
        }

        // Sonar rings + logo
        val logoY = heroTop + dp(70f) * k
        for (ring in 0 until 3) {
            val p = ((uiTime / 2.4f) + ring / 3f) % 1f
            paint.style = Paint.Style.STROKE
            paint.strokeWidth = dp(2f)
            paint.color = if (ring == 1) Theme.CYAN else Theme.PINK
            paint.alpha = ((1f - p) * 190).toInt()
            canvas.drawCircle(heroX, logoY, dp(22f) * k + p * dp(120f) * k, paint)
        }
        paint.style = Paint.Style.FILL
        drawLogo(canvas, heroX, logoY, dp(34f) * k)

        val flicker = if ((uiTime % 6f) in 5.55f..5.62f) 150 else 255
        text(canvas, Strings.t(Str.TITLE_TOP), heroX, heroTop + dp(184f) * k, 62f * k, 0xFFFDF4FF.toInt(), glow = Theme.PINK, typeface = titleTypeface, alpha = flicker)
        text(canvas, Strings.t(Str.TITLE_SUB), heroX, heroTop + dp(230f) * k, 21f * k, 0xFFA5F3FC.toInt(), glow = 0xFF22D3EE.toInt())
        text(canvas, Strings.t(Str.TAGLINE), heroX, heroTop + dp(266f) * k, 13f * k, Theme.TEXT_DIM)

        // Difficulty cards
        val colW = if (landscape) min(w * 0.56f, dp(520f) * k) else min(w - dp(28f), dp(520f))
        val gap = dp(10f) * k
        val cw = (colW - gap * 2f) / 3f
        val ch = dp(118f) * k
        val left = menuX - colW / 2f
        for ((idx, d) in Difficulty.values().withIndex()) {
            rect.set(left + idx * (cw + gap), menuTop, left + idx * (cw + gap) + cw, menuTop + ch)
            drawDifficultyCard(canvas, rect, d, d == difficulty && !infiniteSelected, BTN_DIFF0 + idx, k)
        }

        // Infinite mode card
        val infTop = menuTop + ch + gap
        rect.set(left, infTop, left + colW, infTop + dp(64f) * k)
        drawInfiniteCard(canvas, rect, infiniteSelected, k)

        // Play
        val bw = min(colW, dp(380f) * max(k, 0.85f))
        val playTop = infTop + dp(64f) * k + dp(18f) * k
        rect.set(menuX - bw / 2f, playTop, menuX + bw / 2f, playTop + dp(62f) * k)
        val p = (uiTime / 1.8f) % 1f
        rect2.set(rect)
        rect2.inset(-dp(10f) * p, -dp(12f) * p)
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = dp(2f)
        paint.color = Theme.PINK
        paint.alpha = ((1f - p) * 170).toInt()
        canvas.drawRoundRect(rect2, rect2.height() / 2f, rect2.height() / 2f, paint)
        paint.style = Paint.Style.FILL
        val resumable = infiniteSelected && infSummary != null
        button(
            canvas, BTN_PLAY, rect, Strings.t(if (resumable) Str.CONTINUE else Str.PLAY),
            primary = true, icon = ICON_PLAY, textSizeDp = 22f * max(k, 0.8f),
        )

        // Secondary row
        val rowTop = playTop + dp(62f) * k + dp(14f) * k
        val n = if (config.showExitButton) 3 else 2
        val sbw = (bw - dp(10f) * (n - 1)) / n
        val rh = dp(50f) * k
        rect.set(menuX - bw / 2f, rowTop, menuX - bw / 2f + sbw, rowTop + rh)
        button(canvas, BTN_SCORES, rect, Strings.t(Str.SCORES), icon = ICON_TROPHY, textSizeDp = 14f)
        rect.offset(sbw + dp(10f), 0f)
        button(canvas, BTN_SOUND, rect, Strings.t(if (sfx.enabled) Str.SOUND else Str.MUTED), icon = if (sfx.enabled) ICON_SOUND else ICON_MUTE, textSizeDp = 14f)
        if (config.showExitButton) {
            rect.offset(sbw + dp(10f), 0f)
            button(canvas, BTN_EXIT, rect, Strings.t(Str.EXIT), icon = ICON_BACK, textSizeDp = 14f)
        }

        // Language switch (shows the language you would switch TO, in its own script)
        if (config.showLanguageButton) {
            val lw = dp(88f)
            val lh = dp(34f)
            rect.set(w - dp(12f) - lw, insetTop + dp(10f), w - dp(12f), insetTop + dp(10f) + lh)
            button(canvas, BTN_LANG, rect, if (Strings.language == Language.FA) "English" else "فارسی", textSizeDp = 13f)
        }
    }

    private fun drawInfiniteCard(canvas: Canvas, r: RectF, selected: Boolean, k: Float) {
        registerButton(BTN_INF, r)
        val accent = Theme.TEAL
        canvas.save()
        if (selected) {
            canvas.translate(0f, -dp(2f))
            canvas.scale(1.015f, 1.03f, r.centerX(), r.centerY())
            paint.style = Paint.Style.FILL
            paint.color = accent
            paint.alpha = 38
            rect2.set(r)
            rect2.inset(-dp(5f), -dp(5f))
            canvas.drawRoundRect(rect2, dp(22f) * k, dp(22f) * k, paint)
        }
        val fill = if (selected) blend(0xF20F0B2A.toInt(), accent, 0.12f) else 0xB80F0B2A.toInt()
        panel(canvas, r, dp(18f) * k, fill, if (selected) accent else 0x30A78BFA)

        val gx = mx(r.left + dp(34f) * k, r.left, r.right)
        text(canvas, "∞", gx, r.centerY() - dp(1f), 36f * k, accent, typeface = titleTypeface, glow = if (selected) accent else 0)
        val tx = mx(r.left + dp(66f) * k, r.left, r.right)
        text(canvas, Strings.t(Str.INF_TITLE), tx, r.top + dp(20f) * k, 14.5f * k, accent, align = startAlign(), typeface = titleTypeface)
        val sum = infSummary
        val sub = if (sum != null) Strings.fmt(Str.INF_CONTINUE, sum.score, sum.sections) else Strings.t(Str.INF_SUB)
        text(canvas, sub, tx, r.top + dp(40f) * k, 10.5f * k, 0xB8DDD6FE.toInt(), align = startAlign())
        val best = bestCache[INF_TAB]
        if (best != null) {
            text(canvas, "★ " + Strings.num(best.score), tx, r.top + dp(55f) * k, 10f * k, Theme.AMBER, align = startAlign())
        }
        canvas.restore()

        if (sum != null) {
            // start over - asks twice because it throws the saved map away
            val bw = dp(100f) * k
            val bh = dp(26f) * k
            val bx = if (Strings.isRtl) r.left + dp(10f) * k else r.right - dp(10f) * k - bw
            rect2.set(bx, r.top + dp(8f) * k, bx + bw, r.top + dp(8f) * k + bh)
            button(
                canvas, BTN_INF_NEW, rect2, Strings.t(if (confirmNew) Str.TAP_CONFIRM else Str.NEW_MAP),
                textSizeDp = 10.5f * k, accent = if (confirmNew) Theme.ROSE else Theme.VIOLET,
            )
        }
    }

    private fun drawDifficultyCard(canvas: Canvas, r: RectF, d: Difficulty, selected: Boolean, id: Int, k: Float) {
        registerButton(id, r)
        val accent = Theme.DIFFICULTY_COLORS[d.ordinal]
        canvas.save()
        if (selected) {
            canvas.translate(0f, -dp(3f))
            canvas.scale(1.03f, 1.03f, r.centerX(), r.centerY())
            paint.style = Paint.Style.FILL
            paint.color = accent
            paint.alpha = 40
            rect2.set(r)
            rect2.inset(-dp(5f), -dp(5f))
            canvas.drawRoundRect(rect2, dp(22f) * k, dp(22f) * k, paint)
        }
        val fill = if (selected) blend(0xF20F0B2A.toInt(), accent, 0.14f) else 0xB80F0B2A.toInt()
        panel(canvas, r, dp(18f) * k, fill, if (selected) accent else 0x30A78BFA)
        val cx = r.centerX()
        text(canvas, Strings.label(d), cx, r.top + dp(28f) * k, 17f * k, accent, typeface = titleTypeface)
        text(canvas, Strings.fmt(Str.CARD_SIZE, d.cols, d.rows, d.mines), cx, r.top + dp(52f) * k, 10.5f * k, 0xB8DDD6FE.toInt())
        text(canvas, Strings.fmt(Str.CARD_POINTS, d.multiplier), cx, r.top + dp(71f) * k, 10.5f * k, Theme.AMBER)
        val best = bestCache[d.ordinal]
        val line = if (best != null) "★ " + Strings.num(best.score) else Strings.tagline(d)
        text(canvas, line, cx, r.top + dp(95f) * k, 10f * k, 0x8CDDD6FE.toInt())
        canvas.restore()
    }

    private fun drawLogo(canvas: Canvas, cx: Float, cy: Float, cell: Float) {
        val gap = cell * 0.13f
        val total = cell * 3 + gap * 2
        canvas.save()
        canvas.rotate(-8f + sin(uiTime * 1.6f) * 2.5f, cx, cy)
        canvas.translate(0f, sin(uiTime * 1.6f) * cell * 0.12f)
        for (k in 0 until 9) {
            val x = cx - total / 2f + (k % 3) * (cell + gap)
            val y = cy - total / 2f + (k / 3) * (cell + gap)
            val appear = ((uiTime - abs(k - 4) * 0.07f - 0.1f) / 0.5f).coerceIn(0f, 1f)
            val sc = easeOutBack(appear)
            if (sc <= 0f) continue
            rect.set(x, y, x + cell, y + cell)
            canvas.save()
            canvas.scale(sc, sc, rect.centerX(), rect.centerY())
            if (k == 4) {
                paint.style = Paint.Style.FILL
                paint.color = Theme.PINK
                paint.alpha = 70
                rect2.set(rect)
                rect2.inset(-cell * 0.14f, -cell * 0.14f)
                canvas.drawRoundRect(rect2, cell * 0.32f, cell * 0.32f, paint)
                panel(canvas, rect, cell * 0.24f, Theme.TILE_HOVER_TOP, 0xBFA5F3FC.toInt())
                paint.style = Paint.Style.STROKE
                paint.strokeCap = Paint.Cap.ROUND
                paint.strokeWidth = cell * 0.08f
                paint.color = 0xFFEDE9FE.toInt()
                canvas.drawLine(x + cell * 0.38f, y + cell * 0.2f, x + cell * 0.38f, y + cell * 0.8f, paint)
                paint.style = Paint.Style.FILL
                iconPath.reset()
                iconPath.moveTo(x + cell * 0.42f, y + cell * 0.2f)
                iconPath.lineTo(x + cell * 0.8f, y + cell * 0.36f)
                iconPath.lineTo(x + cell * 0.42f, y + cell * 0.54f)
                iconPath.close()
                paint.color = 0xFFFF4F9A.toInt()
                canvas.drawPath(iconPath, paint)
                paint.strokeCap = Paint.Cap.BUTT
            } else {
                panel(canvas, rect, cell * 0.24f, 0xFF100D2C.toInt(), 0x478B5CF6)
                text(
                    canvas, "1", rect.centerX(), rect.centerY(), cell / density * 0.6f, 0xFF38BDF8.toInt(),
                    glow = 0xFF38BDF8.toInt(), typeface = titleTypeface,
                )
            }
            canvas.restore()
        }
        canvas.restore()
    }

    private fun tabLabel(i: Int) = if (i == INF_TAB) "∞" else Strings.label(Difficulty.values()[i])
    private fun tabAccent(i: Int) = if (i == INF_TAB) Theme.TEAL else Theme.DIFFICULTY_COLORS[i]

    private fun drawScores(canvas: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        val colW = min(w - dp(28f), dp(520f))
        val left = w / 2f - colW / 2f
        val right = left + colW
        val top = insetTop + dp(18f)
        iconButton(canvas, BTN_BACK, left, top, dp(42f), ICON_BACK)
        text(canvas, Strings.t(Str.HIGH_SCORES), left + dp(56f), top + dp(21f), 26f, Color.WHITE, align = Paint.Align.LEFT, glow = Theme.VIOLET, typeface = titleTypeface)

        val tabsTop = top + dp(58f)
        val tabs = INF_TAB + 1
        val tw = (colW - dp(8f) * (tabs - 1)) / tabs
        for (idx in 0 until tabs) {
            rect.set(left + idx * (tw + dp(8f)), tabsTop, left + idx * (tw + dp(8f)) + tw, tabsTop + dp(42f))
            registerButton(BTN_TAB0 + idx, rect)
            val active = idx == scoresTab
            val accent = tabAccent(idx)
            panel(canvas, rect, dp(14f), if (active) 0x1AFFFFFF else 0x33000000, if (active) accent else 0x1AFFFFFF)
            text(canvas, tabLabel(idx), rect.centerX(), rect.centerY(), if (idx == INF_TAB) 20f else 14f, if (active) accent else Theme.TEXT_DIM)
        }

        val listTop = tabsTop + dp(54f)
        val bottomBar = h - insetBottom - dp(70f)
        val rowH = min(dp(40f), (bottomBar - listTop - dp(16f)) / 10f)
        rect.set(left, listTop, right, listTop + rowH * 10 + dp(16f))
        panel(canvas, rect, dp(22f), Theme.PANEL, Theme.PANEL_STROKE)
        val inf = scoresTab == INF_TAB
        for (i in 0 until 10) {
            val e = scoresCache.getOrNull(i)
            val yy = listTop + dp(8f) + i * rowH + rowH / 2f
            val medal = when (i) {
                0 -> 0xFFFACC15.toInt()
                1 -> 0xFFE2E8F0.toInt()
                2 -> 0xFFFB923C.toInt()
                else -> Theme.TEXT_DIM
            }
            val rankX = mx(left + dp(24f), left, right)
            val nameX = mx(left + dp(48f), left, right)
            text(canvas, Strings.num(i + 1), rankX, yy, 13f, if (e != null) medal else 0x40DDD6FE, typeface = titleTypeface)
            if (e == null) {
                text(canvas, "— — —", nameX, yy, 13f, 0x40DDD6FE, align = startAlign())
                continue
            }
            text(canvas, e.name, nameX, yy, 14f, Color.WHITE, align = startAlign())
            val extra = if (inf) Strings.fmt(Str.ROW_SECTIONS, e.sections)
            else Strings.fmt(if (e.won) Str.ROW_CLEAR else Str.ROW_BOOM, Strings.time(e.timeSec))
            text(
                canvas, extra, mx(right - dp(112f), left, right), yy, 11f,
                if (inf || e.won) Theme.TEAL else Theme.ROSE, align = endAlign(),
            )
            text(
                canvas, Strings.num(e.score), mx(right - dp(18f), left, right), yy, 14f,
                Color.WHITE, align = endAlign(), typeface = titleTypeface,
            )
        }

        val by = h - insetBottom - dp(62f)
        rect.set(left, by, left + colW * 0.42f, by + dp(48f))
        button(canvas, BTN_CLEAR, rect, Strings.t(if (confirmClear) Str.TAP_CONFIRM else Str.CLEAR_SCORES), textSizeDp = 13f, accent = if (confirmClear) Theme.ROSE else Theme.VIOLET)
        rect.set(left + colW * 0.46f, by, left + colW, by + dp(48f))
        val playLabel = if (inf && infSummary != null) Strings.t(Str.CONTINUE)
        else Strings.fmt(Str.PLAY_X, if (inf) Strings.t(Str.INF_NAME) else Strings.label(Difficulty.values()[scoresTab]))
        button(canvas, BTN_PLAY_TAB, rect, playLabel, primary = true, icon = ICON_PLAY, textSizeDp = 15f)
    }

    // ───────────────────────── right-to-left helpers ─────────────────────────

    private fun startAlign() = if (Strings.isRtl) Paint.Align.RIGHT else Paint.Align.LEFT
    private fun endAlign() = if (Strings.isRtl) Paint.Align.LEFT else Paint.Align.RIGHT

    /** Mirrors an x position inside [l, r] when the UI is right-to-left. */
    private fun mx(x: Float, l: Float, r: Float) = if (Strings.isRtl) l + r - x else x

    // ───────────────────────── UI primitives ─────────────────────────

    private fun registerButton(id: Int, r: RectF) {
        if (btnCount >= btnRects.size) return
        btnRects[btnCount].set(r)
        btnIds[btnCount] = id
        btnCount++
    }

    private fun buttonAt(x: Float, y: Float): Int {
        for (k in btnCount - 1 downTo 0) if (btnRects[k].contains(x, y)) return btnIds[k]
        return -1
    }

    private fun blend(a: Int, b: Int, t: Float): Int {
        fun mix(x: Int, y: Int) = (x + (y - x) * t).roundToInt().coerceIn(0, 255)
        return Color.argb(
            mix(Color.alpha(a), Color.alpha(b)), mix(Color.red(a), Color.red(b)),
            mix(Color.green(a), Color.green(b)), mix(Color.blue(a), Color.blue(b)),
        )
    }

    private fun panel(canvas: Canvas, r: RectF, radius: Float, fill: Int, stroke: Int) {
        paint.style = Paint.Style.FILL
        paint.color = fill
        canvas.drawRoundRect(r, radius, radius, paint)
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = dp(1f)
        paint.color = stroke
        canvas.drawRoundRect(r, radius, radius, paint)
        paint.style = Paint.Style.FILL
    }

    private fun text(
        canvas: Canvas, s: String, x: Float, y: Float, sizeDp: Float, color: Int,
        align: Paint.Align = Paint.Align.CENTER, glow: Int = 0, typeface: Typeface = boldTypeface, alpha: Int = 255,
    ) {
        textPaint.typeface = typeface
        textPaint.textAlign = align
        textPaint.textSize = dp(sizeDp)
        textPaint.style = Paint.Style.FILL
        textPaint.color = color
        textPaint.alpha = Color.alpha(color) * alpha / 255
        if (glow != 0) textPaint.setShadowLayer(dp(10f), 0f, 0f, glow) else textPaint.clearShadowLayer()
        canvas.drawText(s, x, y - (textPaint.ascent() + textPaint.descent()) / 2f, textPaint)
        if (glow != 0) textPaint.clearShadowLayer()
    }

    private fun button(
        canvas: Canvas, id: Int, src: RectF, label: String, primary: Boolean = false, icon: Int = -1,
        accent: Int = Theme.VIOLET, textSizeDp: Float = 16f,
    ) {
        val r = btnRect
        r.set(src)
        registerButton(id, r)
        val pressed = touchActive && !touchMoved && pressedButton == id && r.contains(lastX, lastY)
        val radius = min(r.height() / 2f, dp(18f))
        canvas.save()
        if (pressed) canvas.scale(0.95f, 0.95f, r.centerX(), r.centerY())
        val fg: Int
        if (primary) {
            paint.style = Paint.Style.FILL
            paint.color = Theme.PINK
            paint.alpha = 55
            glowRect.set(r)
            glowRect.inset(-dp(4f), -dp(4f))
            canvas.drawRoundRect(glowRect, radius + dp(4f), radius + dp(4f), paint)
            shaderMatrix.setScale(r.width(), 1f)
            shaderMatrix.postTranslate(r.left, 0f)
            primaryShader.setLocalMatrix(shaderMatrix)
            paint.color = Color.WHITE
            paint.shader = primaryShader
            canvas.drawRoundRect(r, radius, radius, paint)
            paint.shader = null
            paint.color = 0x55FFFFFF
            canvas.drawRect(r.left + radius, r.top + dp(1f), r.right - radius, r.top + dp(2f), paint)
            fg = 0xFF1A0B2E.toInt()
        } else {
            panel(canvas, r, radius, blend(0x248B5CF6, accent, 0.05f), (accent and 0x00FFFFFF) or 0x66000000)
            fg = Theme.TEXT
        }
        textPaint.typeface = boldTypeface
        textPaint.textSize = dp(textSizeDp)
        val labelW = textPaint.measureText(label)
        val iconSize = dp(textSizeDp + 4f)
        val gapW = if (icon >= 0) dp(8f) else 0f
        val totalW = labelW + (if (icon >= 0) iconSize + gapW else 0f)
        var x = r.centerX() - totalW / 2f
        if (icon >= 0) {
            drawIcon(canvas, icon, x + iconSize / 2f, r.centerY(), iconSize, fg)
            x += iconSize + gapW
        }
        text(canvas, label, x, r.centerY(), textSizeDp, fg, align = Paint.Align.LEFT)
        canvas.restore()
    }

    private fun iconButton(canvas: Canvas, id: Int, x: Float, y: Float, size: Float, icon: Int) {
        btnRect.set(x, y, x + size, y + size)
        registerButton(id, btnRect)
        val pressed = touchActive && !touchMoved && pressedButton == id
        canvas.save()
        if (pressed) canvas.scale(0.9f, 0.9f, btnRect.centerX(), btnRect.centerY())
        panel(canvas, btnRect, dp(14f), 0x1F8B5CF6, 0x40A78BFA)
        drawIcon(canvas, icon, btnRect.centerX(), btnRect.centerY(), size * 0.5f, 0xFFDDD6FE.toInt())
        canvas.restore()
    }

    private fun chip(canvas: Canvas, x: Float, y: Float, w: Float, h: Float, label: String, iconColor: Int, icon: Int) {
        rect.set(x, y, x + w, y + h)
        panel(canvas, rect, dp(14f), 0x9E0A0820.toInt(), 0x33A78BFA)
        drawIcon(canvas, icon, x + dp(18f), y + h / 2f, dp(16f), iconColor)
        text(canvas, label, x + dp(32f), y + h / 2f, 15f, Color.WHITE, align = Paint.Align.LEFT)
    }

    /** Minimal vector icon set on a 24-unit grid. */
    private fun drawIcon(canvas: Canvas, icon: Int, cx: Float, cy: Float, size: Float, color: Int) {
        val s = size / 24f
        fun px(v: Float) = cx + (v - 12f) * s
        fun py(v: Float) = cy + (v - 12f) * s
        paint.shader = null
        paint.color = color
        paint.strokeWidth = 2.2f * s
        paint.strokeCap = Paint.Cap.ROUND
        paint.strokeJoin = Paint.Join.ROUND
        iconPath.reset()
        when (icon) {
            ICON_PAUSE -> {
                paint.style = Paint.Style.FILL
                iconRect.set(px(6f), py(5f), px(10f), py(19f))
                canvas.drawRoundRect(iconRect, s * 1.2f, s * 1.2f, paint)
                iconRect.set(px(14f), py(5f), px(18f), py(19f))
                canvas.drawRoundRect(iconRect, s * 1.2f, s * 1.2f, paint)
            }
            ICON_PLAY -> {
                paint.style = Paint.Style.FILL
                iconPath.moveTo(px(7f), py(4.5f))
                iconPath.lineTo(px(7f), py(19.5f))
                iconPath.lineTo(px(19f), py(12f))
                iconPath.close()
                canvas.drawPath(iconPath, paint)
            }
            ICON_RESTART -> {
                paint.style = Paint.Style.STROKE
                iconRect.set(px(3f), py(3f), px(21f), py(21f))
                canvas.drawArc(iconRect, 215f, 300f, false, paint)
                iconPath.moveTo(px(3f), py(3.5f))
                iconPath.lineTo(px(3.5f), py(9f))
                iconPath.lineTo(px(9f), py(8.5f))
                canvas.drawPath(iconPath, paint)
            }
            ICON_FLAG -> {
                paint.style = Paint.Style.STROKE
                canvas.drawLine(px(5f), py(21f), px(5f), py(4f), paint)
                paint.style = Paint.Style.FILL
                iconPath.moveTo(px(5f), py(4f))
                iconPath.lineTo(px(17f), py(4f))
                iconPath.lineTo(px(14.5f), py(8f))
                iconPath.lineTo(px(17f), py(12f))
                iconPath.lineTo(px(5f), py(12f))
                iconPath.close()
                canvas.drawPath(iconPath, paint)
            }
            ICON_SHOVEL -> {
                paint.style = Paint.Style.STROKE
                canvas.drawLine(px(17.5f), py(3.5f), px(20.5f), py(6.5f), paint)
                canvas.drawLine(px(19f), py(5f), px(11f), py(13f), paint)
                paint.style = Paint.Style.FILL
                iconPath.moveTo(px(8f), py(10.5f))
                iconPath.lineTo(px(13.5f), py(16f))
                iconPath.lineTo(px(10f), py(19.5f))
                iconPath.lineTo(px(4.5f), py(14f))
                iconPath.close()
                canvas.drawPath(iconPath, paint)
            }
            ICON_MINE -> {
                paint.style = Paint.Style.FILL
                canvas.drawCircle(px(12f), py(12f), 5f * s, paint)
                paint.style = Paint.Style.STROKE
                for (a in 0 until 8) {
                    val ang = a * PI.toFloat() / 4f
                    canvas.drawLine(
                        px(12f + cos(ang) * 6.5f), py(12f + sin(ang) * 6.5f),
                        px(12f + cos(ang) * 9.5f), py(12f + sin(ang) * 9.5f), paint,
                    )
                }
            }
            ICON_CLOCK -> {
                paint.style = Paint.Style.STROKE
                canvas.drawCircle(px(12f), py(12f), 9f * s, paint)
                iconPath.moveTo(px(12f), py(7f))
                iconPath.lineTo(px(12f), py(12f))
                iconPath.lineTo(px(15f), py(14f))
                canvas.drawPath(iconPath, paint)
            }
            ICON_SOUND, ICON_MUTE -> {
                paint.style = Paint.Style.FILL
                iconPath.moveTo(px(4f), py(9f))
                iconPath.lineTo(px(8f), py(9f))
                iconPath.lineTo(px(13f), py(5f))
                iconPath.lineTo(px(13f), py(19f))
                iconPath.lineTo(px(8f), py(15f))
                iconPath.lineTo(px(4f), py(15f))
                iconPath.close()
                canvas.drawPath(iconPath, paint)
                paint.style = Paint.Style.STROKE
                if (icon == ICON_SOUND) {
                    iconRect.set(px(10.5f), py(8.5f), px(17.5f), py(15.5f))
                    canvas.drawArc(iconRect, -50f, 100f, false, paint)
                    iconRect.set(px(9f), py(5f), px(22f), py(19f))
                    canvas.drawArc(iconRect, -50f, 100f, false, paint)
                } else {
                    canvas.drawLine(px(16.5f), py(9.5f), px(21.5f), py(14.5f), paint)
                    canvas.drawLine(px(21.5f), py(9.5f), px(16.5f), py(14.5f), paint)
                }
            }
            ICON_TROPHY -> {
                paint.style = Paint.Style.STROKE
                iconPath.moveTo(px(7f), py(4f))
                iconPath.lineTo(px(17f), py(4f))
                iconPath.lineTo(px(17f), py(9f))
                iconPath.quadTo(px(17f), py(14f), px(12f), py(14f))
                iconPath.quadTo(px(7f), py(14f), px(7f), py(9f))
                iconPath.close()
                canvas.drawPath(iconPath, paint)
                canvas.drawLine(px(12f), py(14f), px(12f), py(19f), paint)
                canvas.drawLine(px(8f), py(20f), px(16f), py(20f), paint)
                canvas.drawLine(px(7f), py(6f), px(4f), py(6f), paint)
                canvas.drawLine(px(17f), py(6f), px(20f), py(6f), paint)
            }
            ICON_GRID -> {
                paint.style = Paint.Style.STROKE
                paint.strokeWidth = 2f * s
                for (gy in 0..1) {
                    for (gx in 0..1) {
                        val l = 4f + gx * 9f
                        val t = 4f + gy * 9f
                        iconRect.set(px(l), py(t), px(l + 7f), py(t + 7f))
                        canvas.drawRoundRect(iconRect, s * 1.6f, s * 1.6f, paint)
                    }
                }
            }
            ICON_ZOOM_IN, ICON_ZOOM_OUT -> {
                paint.style = Paint.Style.STROKE
                canvas.drawCircle(px(10.5f), py(10.5f), 6.5f * s, paint)
                canvas.drawLine(px(15.5f), py(15.5f), px(20.5f), py(20.5f), paint)
                canvas.drawLine(px(7.5f), py(10.5f), px(13.5f), py(10.5f), paint)
                if (icon == ICON_ZOOM_IN) canvas.drawLine(px(10.5f), py(7.5f), px(10.5f), py(13.5f), paint)
            }
            ICON_TARGET -> {
                paint.style = Paint.Style.STROKE
                canvas.drawCircle(px(12f), py(12f), 6f * s, paint)
                canvas.drawLine(px(12f), py(2.5f), px(12f), py(6f), paint)
                canvas.drawLine(px(12f), py(18f), px(12f), py(21.5f), paint)
                canvas.drawLine(px(2.5f), py(12f), px(6f), py(12f), paint)
                canvas.drawLine(px(18f), py(12f), px(21.5f), py(12f), paint)
                paint.style = Paint.Style.FILL
                canvas.drawCircle(px(12f), py(12f), 2f * s, paint)
            }
            ICON_HOME -> {
                paint.style = Paint.Style.STROKE
                iconPath.moveTo(px(3f), py(11f))
                iconPath.lineTo(px(12f), py(4f))
                iconPath.lineTo(px(21f), py(11f))
                iconPath.moveTo(px(5.5f), py(9.5f))
                iconPath.lineTo(px(5.5f), py(20f))
                iconPath.lineTo(px(18.5f), py(20f))
                iconPath.lineTo(px(18.5f), py(9.5f))
                canvas.drawPath(iconPath, paint)
            }
            ICON_BACK -> {
                paint.style = Paint.Style.STROKE
                iconPath.moveTo(px(15f), py(18f))
                iconPath.lineTo(px(9f), py(12f))
                iconPath.lineTo(px(15f), py(6f))
                canvas.drawPath(iconPath, paint)
            }
        }
        paint.style = Paint.Style.FILL
        paint.strokeCap = Paint.Cap.BUTT
        paint.strokeJoin = Paint.Join.MITER
    }

    companion object {
        private const val LONG_PRESS = 0.3f
        private const val REVEAL_ANIM = 0.26f
        private const val INTRO_ANIM = 0.38f
        private const val TAU = 6.2831855f

        private const val EV_REVEAL = 0
        private const val EV_MINE = 1
        private const val EV_WIN = 2
        private const val EV_SECTION = 3

        private const val BTN_PLAY = 1
        private const val BTN_SCORES = 2
        private const val BTN_EXIT = 3
        private const val BTN_SOUND = 4
        private const val BTN_PAUSE = 5
        private const val BTN_RESUME = 6
        private const val BTN_RESTART = 7
        private const val BTN_AGAIN = 8
        private const val BTN_MENU = 9
        private const val BTN_BACK = 10
        private const val BTN_FLAGMODE = 11
        private const val BTN_CLEAR = 12
        private const val BTN_PLAY_TAB = 13
        private const val BTN_INF = 14
        private const val BTN_INF_NEW = 15
        private const val BTN_LANG = 16
        private const val BTN_ZOOM_IN = 17
        private const val BTN_ZOOM_OUT = 18
        private const val BTN_RECENTER = 19
        private const val BTN_DIFF0 = 20
        private const val BTN_TAB0 = 30

        private const val ICON_PAUSE = 0
        private const val ICON_PLAY = 1
        private const val ICON_RESTART = 2
        private const val ICON_FLAG = 3
        private const val ICON_SHOVEL = 4
        private const val ICON_MINE = 5
        private const val ICON_CLOCK = 6
        private const val ICON_SOUND = 7
        private const val ICON_MUTE = 8
        private const val ICON_TROPHY = 9
        private const val ICON_HOME = 10
        private const val ICON_BACK = 11
        private const val ICON_GRID = 12
        private const val ICON_ZOOM_IN = 13
        private const val ICON_ZOOM_OUT = 14
        private const val ICON_TARGET = 15

        /** Index of the Infinite tab in the scores screen / best-score cache (after the three difficulties). */
        private const val INF_TAB = 3

        private const val INF_MULTIPLIER = 2
        private const val INF_BASE_TILE_DP = 34f
        private const val INF_MIN_TILE_DP = 2.5f
        private const val INF_MAX_TILE_DP = 52f
        private const val INF_WORLD_LIMIT = 100_000_000.0
        private const val AUTOSAVE_SEC = 6f

        private val FLAG_SPARKS = intArrayOf(0xFFFF3D8B.toInt(), 0xFFFF9CCF.toInt(), 0xFFFDE68A.toInt())
        private val SECTION_SPARKS = intArrayOf(0xFF5EEAD4.toInt(), 0xFF67E8F9.toInt(), 0xFFFDE68A.toInt(), 0xFFF9A8D4.toInt())
        private val EXPLOSION_DEBRIS = intArrayOf(0xFF1E1B3A.toInt(), 0xFF3B2A9E.toInt(), 0xFF2A1F6E.toInt(), 0xFFFB7185.toInt())
    }
}
