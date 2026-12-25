package au.retrocove.frontend

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.text.TextPaint
import android.text.TextUtils
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.animation.DecelerateInterpolator
import android.widget.LinearLayout
import android.widget.TextView
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.roundToInt

/**
 * The Home view of the Systems page, laid out like a console home screen. Recently played games run along
 * the top under the selected game's art: the selected game is a wide card with its logo and the others are
 * covers, with its name and time played under it. The systems sit in a panel below as wide cards; Down
 * scrolls the page to them.
 */
internal class HomeView(
    context: Context,
    private val theme: OrbitThemes.Theme,
    private val recent: List<Pair<SystemSpec, Game>>,
    private val systems: List<SystemSpec>,
    private val artwork: GameLogoRows,
    private val gameCount: (SystemSpec) -> Int,
    initial: Int,
    private val selected: (Int) -> Unit,
    /** The selection has rested on a game for a moment (for fetching its achievements). */
    private val settled: (SystemSpec, Game) -> Unit,
    private val openGame: (SystemSpec, Game) -> Unit,
    private val openSystem: (SystemSpec) -> Unit,
    /** Y on a system: its popup menu. */
    private val systemOptions: (SystemSpec) -> Unit = {}
) : View(context) {
    /** One row of cards: a run of indexes in the shared index space (games first, then systems). */
    private class Row(val title: String, val start: Int, val size: Int, val games: Boolean) {
        /** The card the row is scrolled to; between two indexes while it moves. */
        var pos = start.toFloat()
        var animator: ValueAnimator? = null
        /** The card this row returns to when focus comes back to it. */
        var last = start
        operator fun contains(index: Int) = index in start until start + size
    }

    private val rows = listOfNotNull(
        recent.takeIf { it.isNotEmpty() }?.let { Row("Recent Games", 0, it.size, games = true) },
        systems.takeIf { it.isNotEmpty() }?.let { Row("Systems", recent.size, it.size, games = false) }
    )
    private val count = recent.size + systems.size
    var cursor = initial.coerceIn(0, maxOf(0, count - 1))
        private set

    private val density = resources.displayMetrics.density
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val text = TextPaint(Paint.ANTI_ALIAS_FLAG)
    private val clip = Path()
    private val rect = RectF()
    private val card = RectF()
    private val location = IntArray(2)

    /** One kind of art for the recent games, loaded as cards come into view. */
    private inner class Art(val media: String, val fallback: String?) {
        private val bitmaps = HashMap<Int, Bitmap?>()
        private val owners = HashMap<Int, Any>()
        operator fun get(index: Int): Bitmap? {
            if (index !in bitmaps) {
                bitmaps[index] = null
                val owner = Any().also { owners[index] = it }
                val (spec, game) = recent[index]
                artwork.artwork(spec, game, media, fallback, owner) { bitmap ->
                    bitmaps[index] = bitmap
                    invalidate()
                    if (index == cursor) updateBackground()
                }
            }
            return bitmaps[index]
        }
        fun cancel() = owners.values.forEach(artwork::cancel)
    }

    private val covers = Art("cover", "3dbox")
    private val wides = Art("fanart", "screenshot")
    private val logos = Art("marquee", null)

    private var background: Bitmap? = null
    private var previousBackground: Bitmap? = null
    private var fade = 1f
    private var fadeAnimator: ValueAnimator? = null

    /** How far the page has scrolled down, as a share of the height; it follows the focused row. */
    private var page = 0f
    private var pageAnimator: ValueAnimator? = null
    private val settle = Runnable { gameAt(cursor)?.let { (spec, game) -> settled(spec, game) } }

    /** Each game's line under its card, read once and again after [refreshInfo]. */
    private val captions = HashMap<Int, String>()
    private val progress = HashMap<Int, GameStats.Progress?>()
    private var battery = -1
    private val tick = object : Runnable {
        override fun run() {
            battery = DeckStyle.readBattery(context)
            invalidate()
            postDelayed(this, 30_000L)
        }
    }

    init {
        isFocusable = true
        isFocusableInTouchMode = true
        defaultFocusHighlightEnabled = false
        rowOf(cursor)?.let { it.last = cursor; it.pos = cursor.toFloat() }
        page = pageFor(cursor)
    }

    private fun gameAt(index: Int) = recent.getOrNull(index)
    private fun systemAt(index: Int) = if (index >= recent.size) systems.getOrNull(index - recent.size) else null
    private fun rowOf(index: Int) = rows.firstOrNull { index in it }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        removeCallbacks(tick)
        tick.run()
    }

    /** For a view drawn off screen, which is never attached: asks for the picture behind the selection. */
    fun prepareOffscreen() = updateBackground()

    /** Rereads playtime and achievements, after a session ends or progress arrives. */
    fun refreshInfo() {
        captions.clear()
        progress.clear()
        invalidate()
    }

    private fun caption(index: Int): String = captions.getOrPut(index) {
        val (spec, game) = recent[index]
        val play = GameStats.play(spec, game)
        val now = System.currentTimeMillis()
        listOfNotNull(
            play?.lastPlayed?.takeIf { it > 0 }?.let { "Last played " + GameStats.lastPlayed(it, now, java.time.ZoneId.systemDefault()) },
            play?.seconds?.takeIf { it >= 60 }?.let { "Play time " + GameStats.duration(it) },
            spec.title.takeIf { play == null }
        ).joinToString("  ·  ").uppercase()
    }

    private fun progressOf(index: Int) = progress.getOrPut(index) {
        val (spec, game) = recent[index]
        GameStats.progress(context, spec, game)
    }

    // ---- Layout (shares of the height, measured from the console's own home screen) ----

    /** Where each row's cards start before the page scrolls: the first under its heading, the second in the panel. */
    private fun rowTop(row: Int) = height * when {
        row == 0 -> 0.128f
        else -> 0.668f
    }
    private fun cardHeight(row: Row) = height * when {
        rows.indexOf(row) == 0 -> 0.335f
        else -> 0.222f
    }
    /** Games are covers that widen into a wide card when selected; systems are always wide. */
    private fun narrowWidth(row: Row) = cardHeight(row) * if (row.games) 0.668f else 1.78f
    private fun wideWidth(row: Row) = cardHeight(row) * if (row.games) 2.14f else 1.78f
    private fun gap(row: Row) = width * if (row.games) 0.0094f else 0.012f
    private val anchor get() = width * 0.028f
    /** How selected a card looks, from 0 to 1, as the row slides towards it. */
    private fun focus(row: Row, index: Int) = (1f - abs(index - row.pos)).coerceIn(0f, 1f)
    private fun cardWidth(row: Row, index: Int): Float {
        val f = if (row.games) focus(row, index) else 0f
        return narrowWidth(row) + (wideWidth(row) - narrowWidth(row)) * f
    }

    /** The left edge of every card in a row, with the card the row is scrolled to at the left margin. */
    private fun lefts(row: Row): FloatArray {
        val offsets = FloatArray(row.size)
        var x = 0f
        for (i in 0 until row.size) { offsets[i] = x; x += cardWidth(row, row.start + i) + gap(row) }
        val base = floor(row.pos).toInt().coerceIn(row.start, row.start + row.size - 1)
        val scroll = offsets[base - row.start] + (row.pos - base) * (cardWidth(row, base) + gap(row))
        for (i in offsets.indices) offsets[i] += anchor - scroll
        return offsets
    }

    private fun pageFor(index: Int) = if (rows.indexOf(rowOf(index)) > 0) 0.4f else 0f

    // ---- Selection ----

    private fun select(index: Int) {
        if (index !in 0 until count) return
        val row = rowOf(index) ?: return
        row.last = index
        animateRow(row, index.toFloat())
        if (index == cursor) return
        cursor = index
        selected(cursor)
        updateBackground()
        animatePage(pageFor(index))
        removeCallbacks(settle)
        postDelayed(settle, SETTLE_MS)
        invalidate()
    }

    private fun animateRow(row: Row, target: Float) {
        row.animator?.cancel()
        if (row.pos == target) return
        row.animator = ValueAnimator.ofFloat(row.pos, target).apply {
            duration = 220L
            interpolator = DecelerateInterpolator(1.6f)
            addUpdateListener { row.pos = it.animatedValue as Float; invalidate() }
            start()
        }
    }

    private fun animatePage(target: Float) {
        if (target == page && pageAnimator?.isRunning != true) return
        pageAnimator?.cancel()
        pageAnimator = ValueAnimator.ofFloat(page, target).apply {
            duration = 280L
            interpolator = DecelerateInterpolator(1.6f)
            addUpdateListener { page = it.animatedValue as Float; invalidate() }
            start()
        }
    }

    private fun moveRow(step: Int) {
        val current = rows.indexOf(rowOf(cursor))
        rows.getOrNull(current + step)?.let { select(it.last) }
    }

    private fun moveAlong(step: Int) {
        val row = rowOf(cursor) ?: return
        val next = cursor + step
        if (next in row) select(next)
    }

    private fun open() {
        gameAt(cursor)?.let { (spec, game) -> openGame(spec, game); return }
        systemAt(cursor)?.let(openSystem)
    }

    /** Left and Right move along a row, Up and Down between rows, A opens, and Y on a system shows its menu. */
    fun handle(event: KeyEvent): Boolean {
        val down = event.action == KeyEvent.ACTION_DOWN
        when (event.keyCode) {
            KeyEvent.KEYCODE_DPAD_LEFT -> if (down) moveAlong(-1)
            KeyEvent.KEYCODE_DPAD_RIGHT -> if (down) moveAlong(1)
            KeyEvent.KEYCODE_DPAD_UP -> if (down) moveRow(-1)
            KeyEvent.KEYCODE_DPAD_DOWN -> if (down) moveRow(1)
            KeyEvent.KEYCODE_BUTTON_Y ->
                if (event.action == KeyEvent.ACTION_UP && !event.isCanceled) systemAt(cursor)?.let(systemOptions)
            KeyEvent.KEYCODE_BUTTON_A, KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER ->
                if (event.action == KeyEvent.ACTION_UP && !event.isCanceled) open()
            else -> return false
        }
        return true
    }

    // ---- Touch: drag a row sideways; tap a card to select it, tap the selected card to open it ----

    private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop
    private var downX = 0f
    private var downPos = 0f
    private var dragRow: Row? = null
    private var dragging = false

    private fun rowAt(y: Float) = rows.firstOrNull { row ->
        val top = rowTop(rows.indexOf(row)) - page * height
        y in top..top + cardHeight(row)
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = event.x; dragging = false
                dragRow = rowAt(event.y)
                dragRow?.let { downPos = it.pos; it.animator?.cancel() }
            }
            MotionEvent.ACTION_MOVE -> {
                val row = dragRow ?: return true
                val dx = event.x - downX
                if (!dragging && abs(dx) > touchSlop) dragging = true
                if (dragging) {
                    row.pos = (downPos - dx / (narrowWidth(row) + gap(row)))
                        .coerceIn(row.start.toFloat(), (row.start + row.size - 1).toFloat())
                    invalidate()
                }
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                val row = dragRow ?: return true
                if (dragging) select(row.pos.roundToInt())
                else if (event.actionMasked == MotionEvent.ACTION_UP) {
                    val lefts = lefts(row)
                    val hit = (row.start until row.start + row.size).firstOrNull { index ->
                        event.x in lefts[index - row.start]..lefts[index - row.start] + cardWidth(row, index)
                    }
                    if (hit == cursor) open() else if (hit != null) select(hit)
                }
                dragRow = null
            }
        }
        return true
    }

    // ---- Artwork ----

    /** The selected game's fan art (or screenshot, or cover) behind everything; a system's own art for a system. */
    private fun updateBackground() {
        val game = gameAt(cursor)
        val system = systemAt(cursor)
        showBackground(when {
            game != null -> wides[cursor] ?: covers[cursor]
            system != null -> hero(system)
            else -> null
        })
    }

    private val heroRequests = HashSet<String>()
    private fun hero(system: SystemSpec): Bitmap? {
        val bitmap = OrbitThemeArtwork.image(context, theme, "hero", system)
        if (bitmap == null && heroRequests.add(system.id)) OrbitThemeArtwork.requestHero(context, theme, system) {
            invalidate()
            if (systemAt(cursor)?.id == system.id) updateBackground()
        }
        return bitmap
    }

    private val logoRequests = HashSet<String>()
    private fun systemLogo(system: SystemSpec): Bitmap? {
        val bitmap = OrbitThemeArtwork.systemLogo(theme, system)
        if (bitmap == null && logoRequests.add(system.id)) OrbitThemeArtwork.requestSystemLogo(context, theme, system) { invalidate() }
        return bitmap
    }

    private fun showBackground(bitmap: Bitmap?) {
        if (bitmap === background) return
        previousBackground = background
        background = bitmap
        fadeAnimator?.cancel()
        fade = 0f
        fadeAnimator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 260L
            addUpdateListener { fade = it.animatedValue as Float; invalidate() }
            addListener(object : android.animation.AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: android.animation.Animator) { previousBackground = null }
            })
            start()
        }
    }

    override fun onDetachedFromWindow() {
        removeCallbacks(settle)
        removeCallbacks(tick)
        rows.forEach { it.animator?.cancel() }
        pageAnimator?.cancel(); fadeAnimator?.cancel()
        covers.cancel(); wides.cancel(); logos.cancel()
        super.onDetachedFromWindow()
    }

    // ---- Drawing ----

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat(); val h = height.toFloat()
        if (w <= 0f || h <= 0f) return
        getLocationInWindow(location)
        // The page sits under the status bar, so the art and the clock reach up past the view's top edge.
        val screenTop = -location[1].toFloat()
        drawBackground(canvas, w, h, screenTop)
        val shift = page * h
        if (count == 0) drawEmpty(canvas, w, h)
        if (rows.size > 1) drawPanel(canvas, w, h, h * 0.555f - shift)
        rows.forEachIndexed { index, row ->
            val top = rowTop(index) - shift
            if (index == 0) drawHeading(canvas, row.title, top - h * 0.03f, h)
            drawRow(canvas, row, top, w, h)
            if (index == 0) drawCaption(canvas, row, top + cardHeight(row), h)
        }
        DeckStyle.drawStatus(context, canvas, w, h, paint, text, battery, density, screenTop)
        val hints = listOfNotNull(
            // A theme that opens on Home keeps it, so X has no view to change to.
            if (theme.systemsView == null) DeckStyle.Hint("X", "CHANGE VIEW") else if (count > 0) DeckStyle.Hint("X", "SEARCH") else null,
            if (systemAt(cursor) != null) DeckStyle.Hint("Y", "OPTIONS") else null,
            if (count > 0) DeckStyle.Hint("A", "SELECT") else null
        )
        DeckStyle.drawFooter(canvas, w, h, paint, text, hints)
    }

    /** The selected item's art, darkened and tinted towards the theme's blue-grey. */
    private fun drawBackground(canvas: Canvas, w: Float, h: Float, top: Float) {
        paint.shader = null
        paint.color = theme.background
        canvas.drawRect(0f, top, w, h, paint)
        // Fading to nothing fades the old picture out; otherwise the new one fades in over it.
        previousBackground?.let { drawCropped(canvas, it, w, top, h, if (background == null) (255 * (1f - fade)).toInt() else 255) }
        background?.let { drawCropped(canvas, it, w, top, h, (255 * fade).toInt()) }
        paint.color = Color.argb(165, 14, 22, 28)
        canvas.drawRect(0f, top, w, h, paint)
        paint.shader = LinearGradient(0f, top, 0f, h * 0.14f, Color.argb(130, 0, 0, 0), Color.TRANSPARENT, Shader.TileMode.CLAMP)
        canvas.drawRect(0f, top, w, h * 0.14f, paint)
        paint.shader = null
    }

    /** The lower panel the systems sit in, a shade lighter than the art above it. */
    private fun drawPanel(canvas: Canvas, w: Float, h: Float, top: Float) {
        paint.shader = LinearGradient(0f, top, 0f, top + h * 0.5f,
            Color.argb(235, 30, 44, 57), Color.argb(250, 22, 33, 44), Shader.TileMode.CLAMP)
        canvas.drawRect(0f, top, w, h * 2f, paint)
        paint.shader = null
        // One pill names what the panel holds, as the console's does for its sections.
        text.typeface = Typeface.DEFAULT_BOLD
        text.textSize = h * 0.018f
        text.letterSpacing = 0.04f
        val label = "SYSTEMS"
        val width = text.measureText(label) + h * 0.05f
        DeckStyle.drawPill(canvas, paint, text, label, (w - width) / 2f, top + h * 0.035f, h, lit = true)
    }

    private fun drawCropped(canvas: Canvas, bitmap: Bitmap, w: Float, top: Float, bottom: Float, alpha: Int) {
        val h = bottom - top
        val scale = maxOf(w / bitmap.width, h / bitmap.height)
        val dw = bitmap.width * scale; val dh = bitmap.height * scale
        // Anchored near the top, where art usually keeps its subject.
        rect.set((w - dw) / 2f, top - (dh - h) * 0.25f, (w + dw) / 2f, top - (dh - h) * 0.25f + dh)
        paint.alpha = alpha
        canvas.drawBitmap(bitmap, null, rect, paint)
        paint.alpha = 255
    }

    private fun drawHeading(canvas: Canvas, value: String, baseline: Float, h: Float) {
        text.typeface = Typeface.DEFAULT_BOLD
        text.textSize = h * 0.032f
        text.color = Color.WHITE
        text.textAlign = Paint.Align.LEFT
        text.setShadowLayer(3f * density, 0f, density, Color.argb(120, 0, 0, 0))
        canvas.drawText(value, anchor, baseline, text)
        text.clearShadowLayer()
    }

    private fun drawEmpty(canvas: Canvas, w: Float, h: Float) {
        text.typeface = Typeface.DEFAULT_BOLD
        text.textSize = h * 0.04f
        text.color = Color.WHITE
        text.textAlign = Paint.Align.CENTER
        canvas.drawText("No games yet", w / 2f, h * 0.45f, text)
        text.typeface = Typeface.DEFAULT
        text.textSize = h * 0.026f
        text.color = DeckStyle.MUTED
        canvas.drawText("Add a ROM folder in Settings → Library", w / 2f, h * 0.51f, text)
        text.textAlign = Paint.Align.LEFT
    }

    private fun ellipsize(value: String, room: Float) =
        TextUtils.ellipsize(value, text, room, TextUtils.TruncateAt.END).toString()

    private fun drawRow(canvas: Canvas, row: Row, top: Float, w: Float, h: Float) {
        val ch = cardHeight(row)
        if (top > h || top + ch < -h * 0.2f) return
        val lefts = lefts(row)
        val focusedRow = rowOf(cursor) === row
        val radius = h * 0.004f
        var focused = -1
        for (index in row.start until row.start + row.size) {
            val x = lefts[index - row.start]
            val cw = cardWidth(row, index)
            if (x > w || x + cw < 0f) continue
            // The selected card is drawn last so its neighbours never cover its outline.
            if (focusedRow && index == cursor) { focused = index; continue }
            drawCard(canvas, row, index, x, top, cw, ch, radius, selected = false)
        }
        if (focused >= 0) {
            val x = lefts[focused - row.start]
            val cw = cardWidth(row, focused)
            canvas.save()
            if (!row.games) canvas.scale(1.03f, 1.03f, x + cw / 2f, top + ch / 2f)
            drawCard(canvas, row, focused, x, top, cw, ch, radius, selected = true)
            canvas.restore()
        }
    }

    private fun drawCard(canvas: Canvas, row: Row, index: Int, x: Float, top: Float, cw: Float, ch: Float, radius: Float, selected: Boolean) {
        val system = if (row.games) null else systems[index - recent.size]
        // A system card carries a strip under its art with its name, like the console's news cards.
        val strip = if (system != null && rows.indexOf(row) > 0) height * 0.075f else 0f
        card.set(x, top, x + cw, top + ch)
        if (selected) {
            paint.color = Color.argb(110, 0, 0, 0)
            paint.setShadowLayer(14f * density, 0f, 6f * density, Color.argb(160, 0, 0, 0))
            canvas.drawRoundRect(card.left, card.top, card.right, card.bottom + strip, radius, radius, paint)
            paint.clearShadowLayer()
        }
        canvas.save()
        clip.reset(); clip.addRoundRect(card.left, card.top, card.right, card.bottom + strip, radius, radius, Path.Direction.CW)
        canvas.clipPath(clip)
        paint.color = Color.rgb(30, 36, 45)
        canvas.drawRect(card, paint)
        if (system == null) drawGameCard(canvas, row, index) else drawSystemCard(canvas, system)
        if (strip > 0f && system != null) {
            paint.color = if (selected) Color.rgb(61, 72, 86) else Color.rgb(45, 55, 68)
            canvas.drawRect(card.left, card.bottom, card.right, card.bottom + strip, paint)
            text.typeface = Typeface.DEFAULT
            text.textSize = height * 0.016f
            text.letterSpacing = 0.03f
            text.color = DeckStyle.MUTED
            val games = gameCount(system)
            canvas.drawText(if (games == 1) "1 GAME" else "$games GAMES", card.left + cw * 0.04f, card.bottom + strip * 0.4f, text)
            text.letterSpacing = 0f
            text.typeface = Typeface.DEFAULT_BOLD
            text.textSize = height * 0.021f
            text.color = Color.WHITE
            canvas.drawText(ellipsize(system.title, cw * 0.92f), card.left + cw * 0.04f, card.bottom + strip * 0.8f, text)
        }
        canvas.restore()
        if (selected) {
            paint.style = Paint.Style.STROKE
            paint.strokeWidth = 2f * density
            paint.color = Color.argb(225, 255, 255, 255)
            rect.set(card.left, card.top, card.right, card.bottom + strip); rect.inset(-paint.strokeWidth / 2f, -paint.strokeWidth / 2f)
            canvas.drawRoundRect(rect, radius + paint.strokeWidth, radius + paint.strokeWidth, paint)
            paint.style = Paint.Style.FILL
        }
    }

    /** A cover, widening into the game's fan art with its logo as the row arrives at it. */
    private fun drawGameCard(canvas: Canvas, row: Row, index: Int) {
        val f = focus(row, index)
        val cover = covers[index]
        val wide = if (f > 0f) wides[index] else null
        if (cover != null && (wide == null || f < 1f)) drawFill(canvas, cover, 255)
        if (wide != null) drawFill(canvas, wide, (255 * f).toInt())
        if (cover == null && wide == null) drawCardTitle(canvas, recent[index].second.title)
        if (f > 0f && wide != null) {
            // The logo over the art, on the right as on the console's wide banners.
            val logo = logos[index]
            if (logo != null) {
                val boxW = card.width() * 0.4f; val boxH = card.height() * 0.4f
                val scale = minOf(boxW / logo.width, boxH / logo.height)
                val dw = logo.width * scale; val dh = logo.height * scale
                val cx = card.left + card.width() * 0.72f
                rect.set(cx - dw / 2f, card.centerY() - dh / 2f, cx + dw / 2f, card.centerY() + dh / 2f)
                paint.alpha = (255 * f).toInt()
                canvas.drawBitmap(logo, null, rect, paint)
                paint.alpha = 255
            } else drawCardTitle(canvas, recent[index].second.title, alpha = (255 * f).toInt())
        }
    }

    /** The system's art on its own, as the console's cards show; its logo only when it has no art. */
    private fun drawSystemCard(canvas: Canvas, system: SystemSpec) {
        hero(system)?.let {
            drawFill(canvas, it, 255)
            return
        }
        val logo = systemLogo(system)
        if (logo != null) {
            val padW = card.width() * 0.16f; val padH = card.height() * 0.24f
            val scale = minOf((card.width() - padW * 2) / logo.width, (card.height() - padH * 2) / logo.height)
            val dw = logo.width * scale; val dh = logo.height * scale
            rect.set(card.centerX() - dw / 2f, card.centerY() - dh / 2f, card.centerX() + dw / 2f, card.centerY() + dh / 2f)
            paint.colorFilter = LogoHalo.systemFilter(system.id)
            canvas.drawBitmap(logo, null, rect, paint)
            paint.colorFilter = null
        } else drawCardTitle(canvas, system.title)
    }

    private fun drawFill(canvas: Canvas, bitmap: Bitmap, alpha: Int) {
        val scale = maxOf(card.width() / bitmap.width, card.height() / bitmap.height)
        val dw = bitmap.width * scale; val dh = bitmap.height * scale
        rect.set(card.centerX() - dw / 2f, card.centerY() - dh / 2f, card.centerX() + dw / 2f, card.centerY() + dh / 2f)
        canvas.save()
        canvas.clipRect(card)
        paint.alpha = alpha
        canvas.drawBitmap(bitmap, null, rect, paint)
        paint.alpha = 255
        canvas.restore()
    }

    private fun drawCardTitle(canvas: Canvas, value: String, alpha: Int = 255) {
        text.typeface = Typeface.DEFAULT_BOLD
        text.textSize = minOf(card.height() * 0.08f, card.width() * 0.1f)
        text.color = DeckStyle.withAlpha(Color.WHITE, alpha)
        text.textAlign = Paint.Align.CENTER
        text.setShadowLayer(4f * density, 0f, density, Color.argb(alpha * 2 / 3, 0, 0, 0))
        canvas.drawText(ellipsize(value, card.width() * 0.86f), card.centerX(),
            card.centerY() - (text.ascent() + text.descent()) / 2f, text)
        text.clearShadowLayer()
        text.textAlign = Paint.Align.LEFT
    }

    /** The selected item's name under the first row, with a green ▶ and a short line in small capitals. */
    private fun drawCaption(canvas: Canvas, row: Row, bottom: Float, h: Float) {
        if (bottom > h || bottom < -h * 0.12f) return
        val index = row.last
        val name: String
        val line: String
        var done: GameStats.Progress? = null
        if (row.games) {
            name = recent[index].second.title
            line = caption(index)
            done = progressOf(index)
        } else {
            val system = systems[index - recent.size]
            name = system.title
            val games = gameCount(system)
            line = (if (games == 1) "1 game" else "$games games").uppercase()
        }
        val left = anchor
        val room = width * 0.6f
        text.textAlign = Paint.Align.LEFT
        text.setShadowLayer(3f * density, 0f, density, Color.argb(120, 0, 0, 0))
        text.typeface = Typeface.DEFAULT_BOLD
        text.textSize = h * 0.026f
        text.color = Color.WHITE
        var y = bottom + h * 0.045f
        canvas.drawText(ellipsize(name, room), left, y, text)
        y += h * 0.03f
        text.typeface = Typeface.DEFAULT_BOLD
        text.textSize = h * 0.0165f
        text.letterSpacing = 0.04f
        text.clearShadowLayer()
        // The green play mark in front of the line, as the console shows it.
        val mark = h * 0.016f
        val markTop = y - mark * 0.9f
        clip.reset()
        clip.moveTo(left, markTop); clip.lineTo(left + mark * 0.85f, markTop + mark / 2f); clip.lineTo(left, markTop + mark); clip.close()
        paint.color = DeckStyle.PLAY
        canvas.drawPath(clip, paint)
        val textLeft = left + mark * 1.4f
        text.color = DeckStyle.MUTED
        val shown = ellipsize(line, room)
        canvas.drawText(shown, textLeft, y, text)
        done?.let {
            var x = textLeft + (if (shown.isEmpty()) 0f else text.measureText(shown) + h * 0.03f)
            val label = GameStats.progressText(it).uppercase()
            canvas.drawText(label, x, y, text)
            x += text.measureText(label) + h * 0.015f
            val barWidth = width * 0.06f
            val barHeight = (h * 0.006f).coerceAtLeast(3f)
            rect.set(x, y - h * 0.009f, x + barWidth, y - h * 0.009f + barHeight)
            paint.color = DeckStyle.TRACK
            canvas.drawRect(rect, paint)
            if (it.total > 0 && it.earned > 0) {
                rect.right = x + barWidth * (it.earned.toFloat() / it.total).coerceIn(0f, 1f)
                paint.color = if (it.earned >= it.total) Color.rgb(242, 196, 64) else DeckStyle.ACCENT
                canvas.drawRect(rect, paint)
            }
        }
        text.letterSpacing = 0f
    }

    // Last, once every field the art loading uses is set.
    init {
        updateBackground()
        postDelayed(settle, SETTLE_MS)
    }

    private companion object {
        const val SETTLE_MS = 150L
    }
}

/**
 * A line in the top-right corner of a game list: the selected game's time played and achievement progress.
 */
internal class GameInfoLine(context: Context, private val theme: OrbitThemes.Theme) : LinearLayout(context) {
    private val density = resources.displayMetrics.density
    private val label = TextView(context).apply {
        textSize = 14f
        setTextColor(Color.WHITE)
        gravity = android.view.Gravity.END
        setShadowLayer(4f * density, 0f, density, Color.argb(170, 0, 0, 0))
    }
    private val bar = ProgressLine(context, theme.accent).apply { isIndeterminate = false }
    private var shown: Pair<SystemSpec, Game>? = null

    init {
        orientation = VERTICAL
        gravity = android.view.Gravity.END
        addView(label, LayoutParams(-2, -2))
        addView(bar, LayoutParams((140 * density).toInt(), (4 * density).toInt()).apply { topMargin = (5 * density).toInt() })
        visibility = GONE
    }

    fun show(system: SystemSpec, game: Game) {
        shown = system to game
        refresh()
    }

    fun isShowing(system: SystemSpec, game: Game) = shown?.let { it.first.id == system.id && it.second.uri == game.uri } == true

    fun refresh() {
        val (system, game) = shown ?: return
        val play = GameStats.playSummary(GameStats.play(system, game))
        val progress = GameStats.progress(context, system, game)
        label.text = listOfNotNull(play, progress?.let(GameStats::progressText)).joinToString("  ·  ")
        bar.visibility = if (progress != null && progress.total > 0) VISIBLE else GONE
        if (progress != null) { bar.max = maxOf(1, progress.total); bar.progress = progress.earned }
        visibility = if (play == null && progress == null) GONE else VISIBLE
    }
}
