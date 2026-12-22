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
import kotlin.math.abs
import kotlin.math.ceil

/**
 * A system's games in the console look: the systems as tabs along the top (L1 and R1 switch them) over a grid
 * of covers. A opens a game's page, with its banner and logo, a green Play button and its time played and
 * achievements; A there plays it and B goes back to the grid.
 */
internal class DeckLibraryView(
    context: Context,
    private val theme: OrbitThemes.Theme,
    private val system: SystemSpec,
    private val games: List<Game>,
    /** Every system's name and game count, in tab order, and which one this is. */
    private val tabs: List<Pair<String, Int>>,
    private val currentTab: Int,
    private val artwork: GameLogoRows,
    initial: Int,
    initialPage: Boolean,
    private val selected: (Int) -> Unit,
    /** The selection has rested on a game for a moment (for its achievements and the other screen's media). */
    private val settled: (Int) -> Unit,
    private val pageChanged: (Boolean) -> Unit,
    private val play: (Int) -> Unit,
    /** For a list drawn from several systems: the system each game belongs to, and the list's name. */
    private val systemOf: ((Int) -> SystemSpec)? = null,
    private val heading: String? = null
) : View(context) {
    private fun specAt(index: Int) = systemOf?.invoke(index) ?: system
    var cursor = initial.coerceIn(0, maxOf(0, games.size - 1))
        private set
    /** Whether the selected game's page is open. */
    var pageOpen = initialPage && games.isNotEmpty()
        private set
    /** How far the page has come in, from 0 (the grid) to 1 (the page). */
    private var pageAmount = if (pageOpen) 1f else 0f
    private var pageAnimator: ValueAnimator? = null

    private val density = resources.displayMetrics.density
    /** The glow look: rounded covers outlined in the theme's accent, and the game's page as a floating card. */
    private val glow = DeckStyle.glow(theme)
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val text = TextPaint(Paint.ANTI_ALIAS_FLAG)
    private val clip = Path()
    private val rect = RectF()
    private val card = RectF()
    private val location = IntArray(2)

    private val covers = HashMap<Int, Bitmap?>()
    private val coverOwners = HashMap<Int, Any>()
    private var banner: Bitmap? = null
    private var logo: Bitmap? = null
    private val bannerOwner = Any()
    private val logoOwner = Any()
    private var pageArtFor = -1
    /** The selected game's fanart (or a screenshot), shown clear behind the covers in the glow look, and which game it is for. */
    private var fanart: Bitmap? = null
    private var fanartFor = -1
    private val fanartOwner = Any()
    private val loadFanart = Runnable {
        if (!glow || games.isEmpty()) return@Runnable
        val index = cursor
        if (fanartFor == index) return@Runnable
        artwork.artwork(specAt(index), games[index], "fanart", "screenshot", fanartOwner) { bitmap ->
            if (cursor == index) { fanartFor = index; fanart = bitmap; invalidate() }
        }
    }

    private var scroll = 0f
    private var scrollAnimator: ValueAnimator? = null
    private var battery = -1
    private val settle = Runnable { if (games.isNotEmpty()) settled(cursor) }
    private val tick = object : Runnable {
        override fun run() {
            battery = DeckStyle.readBattery(context)
            invalidate()
            postDelayed(this, 30_000L)
        }
    }
    private var info: Triple<GameStats.Play?, GameStats.Progress?, Int>? = null

    init {
        isFocusable = true
        isFocusableInTouchMode = true
        defaultFocusHighlightEnabled = false
        if (pageOpen) loadPageArt()
        postDelayed(settle, SETTLE_MS)
    }

    /** Drawn off screen (a theme's preview): asks for the selected game's fan art, as showing on screen would. */
    fun prepareOffscreen() = loadFanart.run()

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        removeCallbacks(tick)
        tick.run()
        // Asked for before the first frame: a picture already loaded (Home has just shown it) is there at once.
        loadFanart.run()
    }

    override fun onDetachedFromWindow() {
        removeCallbacks(settle); removeCallbacks(tick); removeCallbacks(loadFanart)
        scrollAnimator?.cancel(); pageAnimator?.cancel(); backdropAnimator?.cancel()
        coverOwners.values.forEach(artwork::cancel)
        artwork.cancel(bannerOwner); artwork.cancel(logoOwner); artwork.cancel(fanartOwner)
        super.onDetachedFromWindow()
    }

    /** Rereads the selected game's playtime and achievements. */
    fun refreshInfo() {
        info = null
        invalidate()
    }

    private fun stats(): Triple<GameStats.Play?, GameStats.Progress?, Int> {
        info?.takeIf { it.third == cursor }?.let { return it }
        val game = games[cursor]
        return Triple(GameStats.play(specAt(cursor), game), GameStats.progress(context, specAt(cursor), game), cursor).also { info = it }
    }

    // ---- Grid layout (shares of the size, measured from the console's library) ----

    private val columns get() = if (width >= height * 1.5f) 6 else 5
    private val margin get() = width * if (glow) 0.073f else 0.028f
    private val gapX get() = (width - margin * 2 - cardWidth * columns) / (columns - 1)
    private val cardWidth get() = width * (if (glow) (if (columns == 6) 0.125f else 0.152f) else if (columns == 6) 0.148f else 0.176f)
    /** Cards take the shape of the system's covers: tall for most, square for disc cases, wide for some boxes. */
    private val cardHeight get() = cardWidth / (if (systemOf != null) 0.667f else coverShapes[system.id] ?: 0.667f)
    private val rowPitch get() = cardHeight + height * 0.03f
    private val gridTop get() = height * if (glow) 0.3f else 0.2f
    private val gridClip get() = height * if (glow) 0.132f else 0.17f
    private val gridBottom get() = height * (1f - if (glow) GlowStyle.FOOTER else DeckStyle.FOOTER)

    private fun cardLeft(index: Int) = margin + (index % columns) * (cardWidth + gapX)
    private fun cardTop(index: Int) = gridTop + (index / columns) * rowPitch

    private fun scrollFor(index: Int): Float {
        val top = cardTop(index); val bottom = top + cardHeight
        val pad = height * 0.03f
        var target = scroll
        if (top - target < gridTop - pad * 0.5f) target = top - gridTop
        if (glow && index < columns) target = 0f
        if (bottom - target > gridBottom - pad) target = bottom - (gridBottom - pad)
        val rows = ceil(games.size / columns.toFloat()).toInt()
        val end = maxOf(0f, gridTop + rows * rowPitch - (gridBottom - pad))
        return target.coerceIn(0f, end)
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        scrollAnimator?.cancel()
        scroll = 0f
        scroll = scrollFor(cursor)
    }

    // ---- Selection ----

    /** Moves the selection straight to [index], without animating, as when the app returns to the list. */
    fun jumpTo(index: Int) {
        if (games.isEmpty()) return
        cursor = index.coerceIn(0, games.size - 1)
        info = null
        scrollAnimator?.cancel()
        if (width > 0) scroll = scrollFor(cursor)
        removeCallbacks(loadFanart)
        post(loadFanart)
        invalidate()
    }

    private fun select(index: Int) {
        val next = index.coerceIn(0, games.size - 1)
        if (next == cursor) return
        cursor = next
        info = null
        selected(cursor)
        val target = scrollFor(cursor)
        if (target != scroll) {
            scrollAnimator?.cancel()
            scrollAnimator = ValueAnimator.ofFloat(scroll, target).apply {
                duration = 200L
                interpolator = DecelerateInterpolator(1.6f)
                addUpdateListener { scroll = it.animatedValue as Float; invalidate() }
                start()
            }
        }
        removeCallbacks(settle)
        postDelayed(settle, SETTLE_MS)
        // The fanart behind follows once the selection rests a moment, so running along a row loads none in between.
        removeCallbacks(loadFanart)
        postDelayed(loadFanart, FANART_DELAY_MS)
        invalidate()
    }

    private fun openPage(open: Boolean) {
        if (open == pageOpen || games.isEmpty()) return
        pageOpen = open
        pageChanged(open)
        if (open) loadPageArt()
        pageAnimator?.cancel()
        pageAnimator = ValueAnimator.ofFloat(pageAmount, if (open) 1f else 0f).apply {
            duration = 200L
            interpolator = DecelerateInterpolator(1.4f)
            addUpdateListener { pageAmount = it.animatedValue as Float; invalidate() }
            start()
        }
    }

    private fun loadPageArt() {
        val index = cursor
        if (pageArtFor == index) return
        pageArtFor = index
        banner = null; logo = null
        val game = games[index]
        artwork.artwork(specAt(index), game, "fanart", "screenshot", bannerOwner) { bitmap ->
            if (pageArtFor == index) { banner = bitmap; invalidate() }
        }
        artwork.artwork(specAt(index), game, "marquee", null, logoOwner) { bitmap ->
            if (pageArtFor == index) { logo = bitmap; invalidate() }
        }
    }

    /** The grid moves with the d-pad and A opens a game's page; on the page A plays and B goes back. */
    fun handle(event: KeyEvent): Boolean {
        if (games.isEmpty()) return false
        val down = event.action == KeyEvent.ACTION_DOWN
        val up = event.action == KeyEvent.ACTION_UP && !event.isCanceled
        if (pageOpen) {
            when (event.keyCode) {
                KeyEvent.KEYCODE_BUTTON_A, KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER -> if (up) play(cursor)
                // Both halves of B are kept here, so the press that closes the page cannot also leave the library.
                KeyEvent.KEYCODE_BUTTON_B, KeyEvent.KEYCODE_BACK -> if (up) openPage(false)
                KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT, KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN -> Unit
                else -> return false
            }
            return true
        }
        when (event.keyCode) {
            KeyEvent.KEYCODE_DPAD_LEFT -> if (down && cursor % columns > 0) select(cursor - 1)
            KeyEvent.KEYCODE_DPAD_RIGHT -> if (down && cursor % columns < columns - 1) select(cursor + 1)
            KeyEvent.KEYCODE_DPAD_UP -> if (down && cursor >= columns) select(cursor - columns)
            KeyEvent.KEYCODE_DPAD_DOWN -> if (down && cursor / columns < (games.size - 1) / columns) select(cursor + columns)
            KeyEvent.KEYCODE_BUTTON_A, KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER -> if (up) openPage(true)
            else -> return false
        }
        return true
    }

    // ---- Touch: drag the grid up and down, tap a cover to select it and again to open its page ----

    private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop
    private var downY = 0f
    private var downScroll = 0f
    private var dragging = false

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (games.isEmpty()) return true
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> { downY = event.y; downScroll = scroll; dragging = false; scrollAnimator?.cancel() }
            MotionEvent.ACTION_MOVE -> if (!pageOpen) {
                val dy = event.y - downY
                if (!dragging && abs(dy) > touchSlop) dragging = true
                if (dragging) {
                    val rows = ceil(games.size / columns.toFloat()).toInt()
                    val end = maxOf(0f, gridTop + rows * rowPitch - gridBottom + height * 0.03f)
                    scroll = (downScroll - dy).coerceIn(0f, end)
                    invalidate()
                }
            }
            MotionEvent.ACTION_UP -> if (!dragging) {
                if (pageOpen) {
                    if (playBounds().contains(event.x, event.y)) play(cursor)
                    // The glow look's card has a close button, and a tap outside the card closes it too.
                    else if (glow && (closeBounds().contains(event.x, event.y) || !pageCard().contains(event.x, event.y))) openPage(false)
                } else {
                    val index = (0 until games.size).firstOrNull { i ->
                        val top = cardTop(i) - scroll
                        event.y >= gridClip && event.x in cardLeft(i)..cardLeft(i) + cardWidth && event.y in top..top + cardHeight
                    }
                    if (index == cursor) openPage(true) else if (index != null) select(index)
                }
            }
        }
        return true
    }

    // ---- Drawing ----

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat(); val h = height.toFloat()
        if (w <= 0f || h <= 0f) return
        getLocationInWindow(location)
        val screenTop = -location[1].toFloat()
        if (pageAmount < 1f) {
            val faded = pageAmount > 0f
            if (faded) canvas.saveLayerAlpha(0f, screenTop, w, h, (255 * (1f - pageAmount)).toInt())
            drawGrid(canvas, w, h, screenTop)
            if (faded) canvas.restore()
        }
        if (pageAmount > 0f && games.isNotEmpty()) {
            val faded = pageAmount < 1f
            if (glow) {
                // The grid stays behind, dimmed, and the page floats over it as a rounded card.
                drawGrid(canvas, w, h, screenTop)
                paint.shader = null
                paint.color = Color.argb((120 * pageAmount).toInt(), 0, 0, 0)
                canvas.drawRect(0f, gridClip, w, h, paint)
            }
            if (faded) canvas.saveLayerAlpha(0f, screenTop, w, h, (255 * pageAmount).toInt())
            if (glow) drawGlowPage(canvas, w, h) else drawPage(canvas, w, h, screenTop)
            if (faded) canvas.restore()
        }
        if (glow) {
            // The tab bar fills the top here, so there is no clock; the glass strip names the buttons.
            val hints = if (menuOpen) listOf(DeckStyle.Hint("Y", "Close"), DeckStyle.Hint("B", "Back"), DeckStyle.Hint("A", "Select"))
                else listOf(DeckStyle.Hint("SELECT+X", "Search"), DeckStyle.Hint("Y", "Options"), DeckStyle.Hint("B", if (pageOpen) "Close" else "Back"), DeckStyle.Hint("A", if (pageOpen) "Play" else "Select"))
            GlowStyle.drawFooter(canvas, w, h, paint, text, hints, density)
            return
        }
        DeckStyle.drawStatus(context, canvas, w, h, paint, text, battery, density, screenTop)
        val hints = if (pageOpen) listOf(DeckStyle.Hint("X", "SEARCH"), DeckStyle.Hint("Y", "OPTIONS"), DeckStyle.Hint("A", "PLAY"), DeckStyle.Hint("B", "BACK"))
            else listOf(DeckStyle.Hint("X", "SEARCH"), DeckStyle.Hint("Y", "OPTIONS"), DeckStyle.Hint("A", "SELECT"), DeckStyle.Hint("B", "BACK"))
        DeckStyle.drawFooter(canvas, w, h, paint, text, hints)
    }

    /** True while the Y menu is open over the grid: the strip of hints names the menu's buttons. */
    var menuOpen = false
        set(value) { field = value; invalidate() }

    /** True while the Y menu holds the selected cover up; its place in the grid stays empty meanwhile. */
    var lifted = false
        set(value) { field = value; invalidate() }

    /**
     * The selected cover as the grid draws it, and where it stands in the window, so the Y menu can lift it
     * towards the screen. Null on a game's page, where no cover stands in the grid.
     */
    fun selectedCover(): Pair<Bitmap, RectF>? {
        if (pageOpen || games.isEmpty() || width <= 0) return null
        val grown = if (glow) 1.07f else 1.05f
        val left = cardLeft(cursor); val top = cardTop(cursor) - scroll
        val w = (cardWidth * grown).toInt().coerceAtLeast(1); val h = (cardHeight * grown).toInt().coerceAtLeast(1)
        val image = runCatching { Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888) }.getOrNull() ?: return null
        val canvas = Canvas(image)
        canvas.scale(grown, grown)
        canvas.translate(-left, -top)
        drawCover(canvas, cursor, selected = false)
        val place = IntArray(2).also(::getLocationInWindow)
        val cx = place[0] + left + cardWidth / 2f; val cy = place[1] + top + cardHeight / 2f
        return image to RectF(cx - w / 2f, cy - h / 2f, cx + w / 2f, cy + h / 2f)
    }

    private fun drawGrid(canvas: Canvas, w: Float, h: Float, screenTop: Float) {
        if (glow) drawBackdrop(canvas, w, h, screenTop)
        else {
            paint.shader = LinearGradient(0f, screenTop, 0f, h, DeckStyle.LIBRARY_TOP, DeckStyle.LIBRARY_BOTTOM, Shader.TileMode.CLAMP)
            canvas.drawRect(0f, screenTop, w, h, paint)
            paint.shader = null
        }
        canvas.save()
        canvas.clipRect(0f, gridClip, w, gridBottom)
        if (glow) {
            // The system's name and how many games it has, above the first row; it scrolls away with the grid.
            val baseline = h * 0.225f - scroll
            text.typeface = GlowStyle.MEDIUM
            text.textSize = h * 0.034f
            text.letterSpacing = 0f
            text.color = GlowStyle.ink()
            text.textAlign = Paint.Align.LEFT
            val name = heading ?: system.title
            canvas.drawText(name, w * 0.028f, baseline, text)
            val after = w * 0.028f + text.measureText(name) + h * 0.03f
            text.typeface = Typeface.DEFAULT
            text.textSize = h * 0.022f
            text.color = GlowStyle.ink(190)
            canvas.drawText(if (games.size == 1) "(1 game)" else "(${games.size} games)", after, baseline, text)
        }
        val first = (((scroll + gridClip - gridTop) / rowPitch).toInt() - 1).coerceAtLeast(0) * columns
        val last = minOf(games.size - 1, ((scroll + gridBottom - gridTop) / rowPitch).toInt() * columns + columns - 1)
        for (index in first..last) if (index != cursor) drawCover(canvas, index, selected = false)
        if (cursor in first..last && !lifted) drawCover(canvas, cursor, selected = true)
        canvas.restore()
        releaseFarCovers(first, last)
        drawTabs(canvas, w, h)
        // The selected game's name at the bottom of the grid, above the bar.
        if (games.isNotEmpty() && !glow) {
            text.typeface = Typeface.DEFAULT_BOLD
            text.textSize = h * 0.021f
            text.color = Color.WHITE
            text.textAlign = Paint.Align.LEFT
            text.setShadowLayer(4f * density, 0f, density, Color.argb(200, 0, 0, 0))
            canvas.drawText(ellipsize(games[cursor].title, w * 0.5f), margin, h * 0.155f, text)
            text.clearShadowLayer()
            text.typeface = Typeface.DEFAULT
            text.textSize = h * 0.017f
            text.letterSpacing = 0.04f
            text.color = DeckStyle.MUTED
            text.textAlign = Paint.Align.RIGHT
            canvas.drawText("${cursor + 1} / ${games.size}", w - margin, h * 0.155f, text)
            text.textAlign = Paint.Align.LEFT
            text.letterSpacing = 0f
        }
    }

    /** Lets go of cover requests that scrolled well out of view, so the ones on screen come first. */
    private fun releaseFarCovers(first: Int, last: Int) {
        val keepFrom = first - columns * 3; val keepTo = last + columns * 3
        val far = coverOwners.keys.filter { (it < keepFrom || it > keepTo) && covers[it] == null }
        for (index in far) { coverOwners.remove(index)?.let(artwork::cancel); covers.remove(index) }
    }

    private fun cover(index: Int): Bitmap? {
        if (index !in covers) {
            covers[index] = null
            val owner = Any().also { coverOwners[index] = it }
            artwork.artwork(specAt(index), games[index], "cover", "3dbox", owner) { bitmap ->
                if (coverOwners[index] === owner) {
                    covers[index] = bitmap
                    bitmap?.let(::learnShape)
                    invalidate()
                }
            }
        }
        return covers[index]
    }

    /** Settles the system's card shape from the first covers that load, then keeps it, so the grid moves once at most. */
    private fun learnShape(bitmap: Bitmap) {
        if (systemOf != null || system.id in coverShapes) return
        shapeSamples += bitmap.width.toFloat() / bitmap.height
        if (shapeSamples.size < 4) return
        val shape = shapeSamples.sorted()[shapeSamples.size / 2].coerceIn(0.667f, 1.45f)
        coverShapes[system.id] = if (abs(shape - 0.667f) < 0.08f) 0.667f else shape
        scrollAnimator?.cancel()
        scroll = scrollFor(cursor).let { if (width > 0) it else 0f }
        invalidate()
    }
    private val shapeSamples = ArrayList<Float>()

    private fun drawCover(canvas: Canvas, index: Int, selected: Boolean) {
        val left = cardLeft(index); val top = cardTop(index) - scroll
        card.set(left, top, left + cardWidth, top + cardHeight)
        val radius = height * if (glow) 0.016f else 0.004f
        canvas.save()
        if (selected) {
            val grown = if (glow) 1.07f else 1.05f
            canvas.scale(grown, grown, card.centerX(), card.centerY())
            paint.color = Color.argb(90, 0, 0, 0)
            if (glow) paint.setShadowLayer(12f * density, 0f, 0f, DeckStyle.withAlpha(theme.accent, 150))
            else paint.setShadowLayer(16f * density, 0f, 6f * density, Color.argb(180, 0, 0, 0))
            canvas.drawRoundRect(card, radius, radius, paint)
            paint.clearShadowLayer()
            // Back to full strength, or the cover would be drawn as faint as the shadow.
            paint.color = Color.WHITE
        }
        canvas.save()
        clip.reset(); clip.addRoundRect(card, radius, radius, Path.Direction.CW)
        canvas.clipPath(clip)
        val bitmap = cover(index)
        // A cover-less game gets the console's plain card: a blue-grey gradient with its name.
        paint.shader = LinearGradient(0f, card.top, 0f, card.bottom, Color.rgb(62, 76, 92), Color.rgb(27, 36, 48), Shader.TileMode.CLAMP)
        canvas.drawRect(card, paint)
        paint.shader = null
        if (bitmap != null) {
            val aspect = bitmap.width.toFloat() / bitmap.height
            val shape = card.width() / card.height()
            // Covers near the card's shape fill it; others sit whole in its middle.
            val scale = if (abs(aspect - shape) < shape * 0.2f) maxOf(card.width() / bitmap.width, card.height() / bitmap.height)
                else minOf(card.width() / bitmap.width, card.height() / bitmap.height)
            val dw = bitmap.width * scale; val dh = bitmap.height * scale
            rect.set(card.centerX() - dw / 2f, card.centerY() - dh / 2f, card.centerX() + dw / 2f, card.centerY() + dh / 2f)
            canvas.drawBitmap(bitmap, null, rect, paint)
        } else {
            text.typeface = Typeface.DEFAULT_BOLD
            text.textSize = card.width() * 0.1f
            text.color = Color.argb(230, 255, 255, 255)
            text.textAlign = Paint.Align.CENTER
            drawWrapped(canvas, games[index].title, card.centerX(), card.top + card.height() * 0.3f, card.width() * 0.84f, 3)
            text.textAlign = Paint.Align.LEFT
        }
        // In a list of every system's games, each cover carries its system's mark.
        if (glow && systemOf != null) GlowStyle.drawBadge(canvas, paint, text, specAt(index).short, card, height.toFloat())
        canvas.restore()
        if (selected) {
            paint.style = Paint.Style.STROKE
            paint.strokeWidth = 2f * density
            paint.color = if (glow) theme.accent else Color.argb(230, 255, 255, 255)
            rect.set(card); rect.inset(-paint.strokeWidth / 2f, -paint.strokeWidth / 2f)
            canvas.drawRoundRect(rect, radius + paint.strokeWidth, radius + paint.strokeWidth, paint)
            paint.style = Paint.Style.FILL
        }
        canvas.restore()
    }

    /** Up to [lines] lines of [value], centred on [cx], breaking between words. */
    private fun drawWrapped(canvas: Canvas, value: String, cx: Float, top: Float, room: Float, lines: Int) {
        val words = value.split(' ')
        val out = ArrayList<String>()
        var line = ""
        for (word in words) {
            val next = if (line.isEmpty()) word else "$line $word"
            if (text.measureText(next) <= room || line.isEmpty()) line = next else { out += line; line = word }
        }
        if (line.isNotEmpty()) out += line
        val shown = out.take(lines).toMutableList()
        if (out.size > lines) shown[lines - 1] = ellipsize(shown[lines - 1] + "…", room)
        val step = text.textSize * 1.25f
        shown.forEachIndexed { i, s -> canvas.drawText(ellipsize(s, room), cx, top + i * step, text) }
    }

    /** The systems as tabs, the open one lit, between L1 and R1. */
    private fun drawTabs(canvas: Canvas, w: Float, h: Float) {
        if (glow) { drawGlowTabs(canvas, w, h); return }
        val cy = h * 0.085f
        val badge = h * 0.038f
        fun shoulder(label: String, left: Float) {
            rect.set(left, cy - badge / 2f, left + badge * 1.2f, cy + badge / 2f)
            paint.color = Color.WHITE
            canvas.drawRoundRect(rect, h * 0.005f, h * 0.005f, paint)
            text.typeface = Typeface.DEFAULT_BOLD
            text.textSize = h * 0.019f
            text.color = Color.BLACK
            text.textAlign = Paint.Align.CENTER
            canvas.drawText(label, rect.centerX(), cy - (text.ascent() + text.descent()) / 2f, text)
            text.textAlign = Paint.Align.LEFT
        }
        shoulder("L1", margin)
        shoulder("R1", w - margin - badge * 1.2f)
        val roomLeft = margin + badge * 1.2f + h * 0.03f
        val roomRight = w - margin - badge * 1.2f - h * 0.03f
        text.typeface = Typeface.DEFAULT_BOLD
        text.textSize = h * 0.018f
        text.letterSpacing = 0.04f
        val pad = h * 0.024f
        val widths = tabs.map { (name, count) -> text.measureText(name.uppercase()) + text.measureText("  $count") + pad * 2 }
        // Tabs are laid out from the left, shifted so the open one stays in view, a little left of the middle.
        val offsets = FloatArray(tabs.size)
        var x = 0f
        for (i in tabs.indices) { offsets[i] = x; x += widths[i] + h * 0.006f }
        val total = x
        val room = roomRight - roomLeft
        val shift = if (total <= room) (room - total) / 2f
            else (room * 0.4f - offsets.getOrElse(currentTab) { 0f }).coerceIn(room - total, 0f)
        canvas.save()
        canvas.clipRect(roomLeft, cy - badge, roomRight, cy + badge)
        val pillH = h * 0.042f
        for (i in tabs.indices) {
            val left = roomLeft + shift + offsets[i]
            if (left > roomRight || left + widths[i] < roomLeft) continue
            val (name, count) = tabs[i]
            val lit = i == currentTab
            rect.set(left, cy - pillH / 2f, left + widths[i], cy + pillH / 2f)
            val baseline = cy - (text.ascent() + text.descent()) / 2f
            if (lit) { paint.color = Color.WHITE; canvas.drawRoundRect(rect, pillH / 2f, pillH / 2f, paint) }
            val label = name.uppercase()
            text.color = if (lit) Color.rgb(20, 24, 30) else Color.WHITE
            canvas.drawText(label, left + pad, baseline, text)
            text.color = if (lit) Color.rgb(80, 86, 96) else DeckStyle.MUTED
            canvas.drawText("  $count", left + pad + text.measureText(label), baseline, text)
        }
        canvas.restore()
        text.letterSpacing = 0f
    }

    private fun playBounds() = if (glow) RectF(width * 0.1f, height * 0.758f, width * 0.216f, height * 0.829f)
        else RectF(width * 0.028f, height * 0.483f, width * 0.028f + width * 0.155f, height * 0.544f)

    // ---- The glow look ----

    private var backdrop: Bitmap? = null
    private var previousBackdrop: Bitmap? = null
    private var backdropFade = 1f
    private var backdropAnimator: ValueAnimator? = null
    /** Whether a frame has been drawn; the picture there on the first one shows without fading in. */
    private var drewBackdrop = false

    /**
     * The selected game's fanart (or a screenshot), clear across the screen under a shade, fading to the next as the
     * selection moves. A game with neither leaves the theme's own background.
     */
    private fun drawBackdrop(canvas: Canvas, w: Float, h: Float, screenTop: Float) {
        val next = if (games.isEmpty()) null else if (fanartFor == cursor) fanart else backdrop
        if (!drewBackdrop) { backdrop = next; backdropFade = 1f }
        drewBackdrop = true
        if (next !== backdrop) {
            previousBackdrop = backdrop
            backdrop = next
            backdropAnimator?.cancel()
            backdropFade = 0f
            backdropAnimator = ValueAnimator.ofFloat(0f, 1f).apply {
                duration = 320L
                addUpdateListener { backdropFade = it.animatedValue as Float; invalidate() }
                start()
            }
        }
        GlowStyle.drawBase(canvas, paint, theme, w, screenTop, h)
        // With nothing coming in, the old picture fades out rather than vanishing at the end.
        previousBackdrop?.takeIf { backdropFade < 1f }?.let {
            GlowStyle.drawFill(canvas, paint, it, 0f, screenTop, w, h, if (backdrop == null) (255 * (1f - backdropFade)).toInt() else 255)
        }
        backdrop?.let { GlowStyle.drawFill(canvas, paint, it, 0f, screenTop, w, h, (255 * backdropFade).toInt()) }
        paint.color = DeckStyle.withAlpha(theme.background, 130)
        canvas.drawRect(0f, screenTop, w, h, paint)
    }

    /** The systems as tabs in a glass band across the top, from L1 to R1, the open one bold over an accent bar. */
    private fun drawGlowTabs(canvas: Canvas, w: Float, h: Float) {
        getLocationOnScreen(location)
        // Only a page on screen says where the library stands; a theme's preview drawn off screen does not.
        if (isAttachedToWindow && (GlowStyle.libraryTop != location[1] || GlowStyle.libraryHeight != height)) {
            GlowStyle.libraryTop = location[1]; GlowStyle.libraryHeight = height
            // Kept for next time, so a shelf opened from Home before any page is drawn still lines up.
            context.getSharedPreferences("glow_layout", Context.MODE_PRIVATE).edit()
                .putInt("libraryTop", location[1]).putInt("libraryHeight", height).apply()
        }
        getLocationInWindow(location)
        val top = -location[1].toFloat()
        GlowStyle.drawLibraryTabs(canvas, paint, text, tabs.map { it.first }, currentTab, w, h, top, theme.accent, this)
    }

    private fun pageCard() = RectF(width * 0.064f, height * 0.1125f, width * 0.936f, height * 0.886f)
    private fun closeBounds(): RectF {
        val card = pageCard(); val r = height * 0.024f
        val cx = card.right - width * 0.045f; val cy = card.top + height * 0.073f
        return RectF(cx - r, cy - r, cx + r, cy + r)
    }

    /** The game's page as a card floating over the grid: its art, its logo, and a glass bar with Play and its stats. */
    private fun drawGlowPage(canvas: Canvas, w: Float, h: Float) {
        loadPageArt()
        val game = games[cursor]
        val page = pageCard()
        val radius = h * 0.018f
        paint.shader = null
        paint.color = Color.argb(120, 0, 0, 0)
        paint.setShadowLayer(24f * density, 0f, 8f * density, Color.argb(170, 0, 0, 0))
        canvas.drawRoundRect(page, radius, radius, paint)
        paint.clearShadowLayer()
        canvas.save()
        clip.reset(); clip.addRoundRect(page, radius, radius, Path.Direction.CW)
        canvas.clipPath(clip)
        paint.color = Color.rgb(12, 12, 20)
        canvas.drawRect(page, paint)
        val art = banner
        if (art != null) GlowStyle.drawFill(canvas, paint, art, page.left, page.top, page.right, page.bottom)
        else cover(cursor)?.let(GlowStyle::blur)?.let { GlowStyle.drawFill(canvas, paint, it, page.left, page.top, page.right, page.bottom) }
        // Shade towards the bottom, where the words and the bar sit.
        paint.shader = LinearGradient(0f, page.top + page.height() * 0.4f, 0f, page.bottom, Color.TRANSPARENT, Color.argb(175, 0, 0, 0), Shader.TileMode.CLAMP)
        canvas.drawRect(page, paint)
        paint.shader = null
        val left = page.left + w * 0.034f
        // Its logo in the top corner, or its name.
        val logoArt = logo
        if (logoArt != null) {
            val scale = minOf(w * 0.2f / logoArt.width, h * 0.13f / logoArt.height)
            rect.set(left, page.top + h * 0.035f, left + logoArt.width * scale, page.top + h * 0.035f + logoArt.height * scale)
            canvas.drawBitmap(logoArt, null, rect, paint)
        } else {
            text.typeface = Typeface.DEFAULT_BOLD
            text.textSize = h * 0.045f
            text.color = Color.WHITE
            text.setShadowLayer(6f * density, 0f, 2f * density, Color.argb(200, 0, 0, 0))
            drawWrappedLeft(canvas, game.title, left, page.top + h * 0.085f, w * 0.42f, 2)
            text.clearShadowLayer()
        }
        // The close button, and the system as a pill beside it.
        val close = closeBounds()
        paint.color = Color.argb(70, 255, 255, 255)
        canvas.drawOval(close, paint)
        paint.style = Paint.Style.STROKE; paint.strokeWidth = 1.4f * density; paint.color = Color.WHITE
        val arm = close.width() * 0.17f
        canvas.drawLine(close.centerX() - arm, close.centerY() - arm, close.centerX() + arm, close.centerY() + arm, paint)
        canvas.drawLine(close.centerX() - arm, close.centerY() + arm, close.centerX() + arm, close.centerY() - arm, paint)
        paint.style = Paint.Style.FILL
        text.typeface = Typeface.DEFAULT
        text.textSize = h * 0.02f
        text.letterSpacing = 0f
        text.color = Color.WHITE
        text.textAlign = Paint.Align.LEFT
        val pillPad = h * 0.022f
        val pillName = specAt(cursor).title
        val pillWidth = text.measureText(pillName) + pillPad * 2
        rect.set(close.left - h * 0.016f - pillWidth, close.top, close.left - h * 0.016f, close.bottom)
        paint.color = Color.argb(70, 255, 255, 255)
        canvas.drawRoundRect(rect, rect.height() / 2f, rect.height() / 2f, paint)
        canvas.drawText(pillName, rect.left + pillPad, rect.centerY() - (text.ascent() + text.descent()) / 2f, text)
        // Its name and file above the bar.
        text.typeface = GlowStyle.MEDIUM
        text.textSize = h * 0.027f
        text.setShadowLayer(4f * density, 0f, density, Color.argb(190, 0, 0, 0))
        canvas.drawText(ellipsize(game.title, w * 0.5f), left, h * 0.655f, text)
        text.typeface = Typeface.DEFAULT
        text.textSize = h * 0.02f
        text.color = Color.argb(200, 255, 255, 255)
        canvas.drawText(ellipsize(RecompGames.fileLine(game).second, w * 0.5f), left, h * 0.698f, text)
        text.clearShadowLayer()
        // The glass bar: Play, then the game's stats.
        rect.set(w * 0.082f, h * 0.732f, w * 0.918f, h * 0.854f)
        paint.color = Color.argb(72, 255, 255, 255)
        canvas.drawRoundRect(rect, h * 0.018f, h * 0.018f, paint)
        val barRight = rect.right
        val play = playBounds()
        GlowStyle.drawGlass(canvas, paint, play, h * 0.012f, true, theme.accent, density)
        text.typeface = GlowStyle.MEDIUM
        text.textSize = h * 0.026f
        text.color = Color.WHITE
        text.textAlign = Paint.Align.CENTER
        canvas.drawText("Play", play.centerX(), play.centerY() - (text.ascent() + text.descent()) / 2f, text)
        text.textAlign = Paint.Align.LEFT
        val (playInfo, progress) = stats()
        val now = System.currentTimeMillis()
        val columns = listOfNotNull(
            "TOTAL PLAY TIME" to (playInfo?.seconds?.takeIf { it >= 60 }?.let { GameStats.duration(it) } ?: "None yet"),
            "LAST PLAYED" to (playInfo?.lastPlayed?.takeIf { it > 0 }?.let {
                GameStats.lastPlayed(it, now, java.time.ZoneId.systemDefault()).replaceFirstChar(Char::uppercase)
            } ?: "Never"),
            progress?.let { "ACHIEVEMENTS" to "${it.earned}/${it.total}" }
        )
        var x = play.right + w * 0.022f
        for ((label, value) in columns) {
            text.typeface = Typeface.DEFAULT
            text.textSize = h * 0.016f
            text.letterSpacing = 0.12f
            text.color = Color.argb(190, 255, 255, 255)
            canvas.drawText(label, x, h * 0.781f, text)
            val labelWidth = text.measureText(label)
            text.letterSpacing = 0f
            text.typeface = GlowStyle.MEDIUM
            text.textSize = h * 0.028f
            text.color = Color.WHITE
            canvas.drawText(value, x, h * 0.82f, text)
            x += maxOf(labelWidth, text.measureText(value)) + w * 0.024f
        }
        // A square options button on the right, as Y opens the game's options.
        val size = h * 0.052f
        rect.set(barRight - w * 0.018f - size, play.centerY() - size / 2f, barRight - w * 0.018f, play.centerY() + size / 2f)
        paint.color = Color.argb(50, 255, 255, 255)
        canvas.drawRoundRect(rect, h * 0.01f, h * 0.01f, paint)
        paint.color = Color.WHITE
        for (i in -1..1) canvas.drawCircle(rect.centerX() + i * size * 0.18f, rect.centerY(), size * 0.045f, paint)
        canvas.restore()
    }

    /** The game's page: its banner across the top with its logo, then Play and its stats. */
    private fun drawPage(canvas: Canvas, w: Float, h: Float, screenTop: Float) {
        loadPageArt()
        val game = games[cursor]
        val bannerBottom = h * 0.46f
        // The page under the banner.
        paint.shader = LinearGradient(0f, bannerBottom, 0f, h, DeckStyle.PAGE_TOP, DeckStyle.PAGE_BOTTOM, Shader.TileMode.CLAMP)
        canvas.drawRect(0f, screenTop, w, h, paint)
        paint.shader = null
        canvas.save()
        canvas.clipRect(0f, screenTop, w, bannerBottom)
        paint.color = Color.rgb(24, 30, 38)
        canvas.drawRect(0f, screenTop, w, bannerBottom, paint)
        val art = banner ?: cover(cursor)
        if (art != null) {
            val bh = bannerBottom - screenTop
            val scale = maxOf(w / art.width, bh / art.height)
            val dw = art.width * scale; val dh = art.height * scale
            rect.set((w - dw) / 2f, screenTop - (dh - bh) * 0.3f, (w + dw) / 2f, screenTop - (dh - bh) * 0.3f + dh)
            canvas.drawBitmap(art, null, rect, paint)
            if (banner == null) { paint.color = Color.argb(150, 10, 14, 20); canvas.drawRect(0f, screenTop, w, bannerBottom, paint) }
        }
        // A soft shade on the left, so the logo reads on bright art.
        paint.shader = LinearGradient(0f, 0f, w * 0.5f, 0f, Color.argb(110, 0, 0, 0), Color.TRANSPARENT, Shader.TileMode.CLAMP)
        canvas.drawRect(0f, screenTop, w * 0.5f, bannerBottom, paint)
        paint.shader = null
        canvas.restore()
        val logoArt = logo
        val boxLeft = w * 0.058f; val boxW = w * 0.24f; val boxH = h * 0.2f
        val boxCy = (maxOf(screenTop, 0f) + bannerBottom) / 2f + h * 0.02f
        if (logoArt != null) {
            val scale = minOf(boxW / logoArt.width, boxH / logoArt.height)
            val dw = logoArt.width * scale; val dh = logoArt.height * scale
            rect.set(boxLeft, boxCy - dh / 2f, boxLeft + dw, boxCy + dh / 2f)
            canvas.drawBitmap(logoArt, null, rect, paint)
        } else {
            text.typeface = Typeface.DEFAULT_BOLD
            text.textSize = h * 0.055f
            text.color = Color.WHITE
            text.setShadowLayer(6f * density, 0f, 2f * density, Color.argb(200, 0, 0, 0))
            drawWrappedLeft(canvas, game.title, boxLeft, boxCy - h * 0.02f, w * 0.42f, 2)
            text.clearShadowLayer()
        }
        // Play.
        val play = playBounds()
        paint.color = DeckStyle.PLAY
        canvas.drawRoundRect(play, h * 0.003f, h * 0.003f, paint)
        val mark = play.height() * 0.38f
        val mx = play.left + play.width() * 0.11f
        clip.reset()
        clip.moveTo(mx, play.centerY() - mark / 2f); clip.lineTo(mx + mark * 0.86f, play.centerY()); clip.lineTo(mx, play.centerY() + mark / 2f); clip.close()
        paint.color = Color.WHITE
        canvas.drawPath(clip, paint)
        text.typeface = Typeface.DEFAULT_BOLD
        text.textSize = h * 0.024f
        text.color = Color.WHITE
        canvas.drawText("Play", mx + mark * 1.6f, play.centerY() - (text.ascent() + text.descent()) / 2f, text)
        // Stats beside it.
        val (playInfo, progress) = stats()
        val now = System.currentTimeMillis()
        val columns = listOfNotNull(
            "LAST PLAYED" to (playInfo?.lastPlayed?.takeIf { it > 0 }?.let {
                GameStats.lastPlayed(it, now, java.time.ZoneId.systemDefault()).replaceFirstChar(Char::uppercase)
            } ?: "Never"),
            "PLAY TIME" to (playInfo?.seconds?.takeIf { it >= 60 }?.let { GameStats.duration(it) } ?: "None yet"),
            progress?.let { "ACHIEVEMENTS" to "${it.earned}/${it.total}" }
        )
        var x = play.right + w * 0.012f
        for ((label, value) in columns) {
            text.typeface = Typeface.DEFAULT_BOLD
            text.textSize = h * 0.0165f
            text.letterSpacing = 0.03f
            text.color = DeckStyle.MUTED
            canvas.drawText(label, x, play.top + h * 0.02f, text)
            val labelWidth = text.measureText(label)
            text.letterSpacing = 0f
            text.typeface = Typeface.DEFAULT
            text.textSize = h * 0.022f
            text.color = Color.WHITE
            canvas.drawText(value, x, play.bottom - h * 0.01f, text)
            var columnWidth = maxOf(labelWidth, text.measureText(value))
            if (label == "ACHIEVEMENTS" && progress != null) {
                val barLeft = x + text.measureText(value) + h * 0.012f
                val barWidth = w * 0.06f
                rect.set(barLeft, play.bottom - h * 0.022f, barLeft + barWidth, play.bottom - h * 0.016f)
                paint.color = DeckStyle.TRACK
                canvas.drawRect(rect, paint)
                if (progress.total > 0 && progress.earned > 0) {
                    rect.right = barLeft + barWidth * (progress.earned.toFloat() / progress.total).coerceIn(0f, 1f)
                    paint.color = DeckStyle.ACCENT
                    canvas.drawRect(rect, paint)
                }
                columnWidth = maxOf(columnWidth, barLeft + barWidth - x)
            }
            x += columnWidth + w * 0.016f
        }
        // A square options button on the right, as Y opens the game's options.
        val size = play.height()
        rect.set(w - w * 0.028f - size, play.top, w - w * 0.028f, play.bottom)
        paint.color = DeckStyle.BUTTON
        canvas.drawRoundRect(rect, h * 0.004f, h * 0.004f, paint)
        paint.color = Color.WHITE
        for (i in -1..1) canvas.drawCircle(rect.centerX() + i * size * 0.18f, rect.centerY(), size * 0.05f, paint)
        // The section pills and a details panel, as the console's game info.
        val pillsY = h * 0.604f
        text.typeface = Typeface.DEFAULT_BOLD
        text.textSize = h * 0.018f
        text.letterSpacing = 0.04f
        val label = "GAME INFO"
        val pillWidth = text.measureText(label) + h * 0.05f
        DeckStyle.drawPill(canvas, paint, text, label, (w - pillWidth) / 2f, pillsY, h, lit = true, fill = Color.rgb(82, 90, 103))
        text.typeface = Typeface.DEFAULT_BOLD
        text.textSize = h * 0.026f
        text.color = Color.WHITE
        canvas.drawText("Details", w * 0.028f, h * 0.675f, text)
        val panelTop = h * 0.7f
        rect.set(w * 0.028f, panelTop, w - w * 0.028f, minOf(h * (1f - DeckStyle.FOOTER) - h * 0.02f, panelTop + h * 0.2f))
        paint.color = Color.argb(70, 120, 134, 150)
        canvas.drawRect(rect, paint)
        val rows = listOf("SYSTEM" to system.title, RecompGames.fileLine(game))
        var y = panelTop + h * 0.05f
        for ((name, value) in rows) {
            text.typeface = Typeface.DEFAULT_BOLD
            text.textSize = h * 0.0165f
            text.letterSpacing = 0.03f
            text.color = DeckStyle.MUTED
            canvas.drawText(name, rect.left + w * 0.012f, y, text)
            text.letterSpacing = 0f
            text.typeface = Typeface.DEFAULT
            text.textSize = h * 0.021f
            text.color = Color.WHITE
            canvas.drawText(ellipsize(value, rect.width() * 0.7f), rect.left + w * 0.11f, y, text)
            y += h * 0.055f
        }
    }

    private fun drawWrappedLeft(canvas: Canvas, value: String, left: Float, top: Float, room: Float, lines: Int) {
        text.textAlign = Paint.Align.LEFT
        val words = value.split(' ')
        val out = ArrayList<String>()
        var line = ""
        for (word in words) {
            val next = if (line.isEmpty()) word else "$line $word"
            if (text.measureText(next) <= room || line.isEmpty()) line = next else { out += line; line = word }
        }
        if (line.isNotEmpty()) out += line
        val step = text.textSize * 1.15f
        out.take(lines).forEachIndexed { i, s ->
            val shown = if (i == lines - 1 && out.size > lines) "$s…" else s
            canvas.drawText(ellipsize(shown, room), left, top + i * step, text)
        }
    }

    private fun ellipsize(value: String, room: Float) =
        TextUtils.ellipsize(value, text, room, TextUtils.TruncateAt.END).toString()

    private companion object {
        const val SETTLE_MS = 150L
        const val FANART_DELAY_MS = 120L
        /** Each system's cover shape (width over height), learned once per run. */
        val coverShapes = HashMap<String, Float>()
    }
}
