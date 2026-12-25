package au.retrocove.frontend

import android.animation.ValueAnimator
import android.app.Activity
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.text.TextPaint
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.view.animation.DecelerateInterpolator
import android.widget.FrameLayout

/**
 * The Y menus on the Systems and game screens. The selected item's logo or artwork lifts out of its
 * place towards the centre of the screen and the options slide up beneath it, in the theme's colours.
 */
internal class QuickMenuOverlay(
    private val activity: Activity,
    private val theme: OrbitThemes.Theme,
    /** Shown when there is no artwork to lift. */
    private val title: String,
    private val logo: Bitmap?,
    /** Tints the lifted logo; set it again to recolour the logo while the menu is open. */
    logoFilter: android.graphics.ColorFilter?,
    /** Where the logo sits before it lifts, in window coordinates. */
    private val from: RectF,
    initialActions: List<Action>,
    /** The view showing the artwork in its place; hidden while lifted so only one copy is ever seen. */
    private val source: View? = null,
    /** False keeps the artwork at its original size as it lifts (game artwork); true grows it (system logos). */
    private val grow: Boolean = true,
    private val closed: () -> Unit
) : View(activity) {
    var logoFilter: android.graphics.ColorFilter? = logoFilter
        set(value) { field = value; invalidate() }
    /**
     * [opens]: runs an action that opens a window over this screen. The menu stays as it is until the action says its
     * window is up, so the screen behind never shows in between.
     */
    class Action(val label: () -> String, val closes: Boolean = false, val opens: ((shown: () -> Unit) -> Unit)? = null, val run: () -> Unit = {})
    private class Page(val title: String?, val actions: List<Action>, val index: Int, val scroll: Int)

    private var actions = initialActions
    private var pageTitle: String? = null
    private val pages = ArrayDeque<Page>()
    private var scroll = 0
    /**
     * The console look: a panel down the right edge, like a quick settings panel, in place of the lifted logo.
     * Ember lifts the artwork towards the screen, as the other themes do.
     */
    private val deck = DeckStyle.active(theme) && !DeckStyle.glow(theme)
    /** Ember: the panel and rows are drawn as its own glass, and its strip of button hints stays clear below. */
    private val glow = DeckStyle.glow(theme)
    private val density = activity.resources.displayMetrics.density
    /** Ember: the artwork comes forward to the middle of the screen and the menu opens out beside it. */
    private val beside = glow && logo != null
    /** How far the menu is still shifted towards the artwork as it opens out (Ember); the frost behind follows it. */
    private var shiftX = 0f

    /** Where the artwork comes to rest in Ember: large, in the middle of the screen. */
    private fun besideArt(): RectF {
        val w = width.toFloat(); val h = height.toFloat()
        val aspect = logo?.let { it.width / it.height.toFloat() } ?: 1f
        val artHeight = minOf(h * 0.5f, w * 0.3f / aspect)
        val artWidth = artHeight * aspect
        val cy = h * (1f - GlowStyle.FOOTER) / 2f
        return RectF(w / 2f - artWidth / 2f, cy - artHeight / 2f, w / 2f + artWidth / 2f, cy + artHeight / 2f)
    }
    private val maxVisible get() = if (deck) deckVisible else 6
    private var battery = -1
    private var index = 0
    private var progress = 0f
    private var closing = false
    private var animator: ValueAnimator? = null
    /** The page sliding out while another slides in; null when no page change is under way. */
    private var leaving: Page? = null
    /** 1 when going a page deeper (the new page comes in from the right), -1 when going back. */
    private var slideDirection = 1
    private var slide = 1f
    private var slideAnimator: ValueAnimator? = null
    private val clip = android.graphics.Path()
    /** A tiny copy of the screen behind the menu; enlarged with filtering it reads as frosted glass. */
    private var frost: Bitmap? = null
    private var frostDarken = 0
    private val frostRect = RectF()
    private val shadowPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val sheenPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val location = IntArray(2)
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val textPaint = TextPaint(Paint.ANTI_ALIAS_FLAG)
    private val rect = RectF()
    private val logoRect = RectF()

    fun open() {
        if (deck) battery = DeckStyle.readBattery(activity) else captureFrost()
        val host = activity.findViewById<ViewGroup>(android.R.id.content)
        host.addView(this, FrameLayout.LayoutParams(-1, -1))
        elevation = 100f
        if (!deck) source?.alpha = 0f
        animateTo(1f, if (deck) 200L else 240L)
    }

    /** Opens a further page inside the same panel; B returns to the page before it. */
    fun openPage(title: String, pageActions: List<Action>) {
        if (pageActions.isEmpty()) return
        val from = Page(pageTitle, actions, index, scroll)
        pages.addLast(from)
        pageTitle = title; actions = pageActions; index = 0; scroll = 0
        startSlide(from, 1)
    }

    /** Slides [from] out sideways as the current page slides in, so a level deeper or back is clear. */
    private fun startSlide(from: Page, direction: Int) {
        slideAnimator?.cancel()
        leaving = from; slideDirection = direction; slide = 0f
        slideAnimator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 220L
            interpolator = DecelerateInterpolator(1.6f)
            addUpdateListener { slide = it.animatedValue as Float; invalidate() }
            addListener(object : android.animation.AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: android.animation.Animator) {
                    if (slideAnimator === animation) { leaving = null; slide = 1f; invalidate() }
                }
            })
            start()
        }
    }

    /** Replaces the current page's rows in place (for drop-downs), keeping the highlighted row. */
    fun replaceActions(pageActions: List<Action>, keepIndex: Int = index) {
        if (pageActions.isEmpty()) return
        actions = pageActions
        index = keepIndex.coerceIn(actions.indices)
        // A collapsed drop-down shortens the list; keep the scroll within it.
        scroll = scroll.coerceIn(0, maxOf(0, actions.size - maxVisible))
        if (index < scroll) scroll = index
        if (index >= scroll + maxVisible) scroll = index - maxVisible + 1
        invalidate()
    }

    private fun back() {
        val page = pages.removeLastOrNull() ?: return dismiss()
        val from = Page(pageTitle, actions, index, scroll)
        pageTitle = page.title; actions = page.actions; index = page.index; scroll = page.scroll
        startSlide(from, -1)
    }

    /** Sends the artwork back to its place with the lift animation reversed, then closes. */
    fun dismiss() {
        if (closing) return
        closing = true
        animateTo(0f, 220L) { finish(null) }
    }

    /** Closes at once, for actions that leave this screen. */
    fun close(after: (() -> Unit)? = null) {
        if (closing) return
        closing = true
        animator?.cancel()
        finish(after)
    }

    /** The original artwork returns in the same frame the lifted copy is removed, so nothing flashes. */
    private fun finish(after: (() -> Unit)?) {
        slideAnimator?.cancel()
        source?.alpha = 1f
        (parent as? ViewGroup)?.removeView(this)
        closed()
        after?.invoke()
    }

    private fun animateTo(target: Float, duration: Long, end: (() -> Unit)? = null) {
        animator?.cancel()
        animator = ValueAnimator.ofFloat(progress, target).apply {
            this.duration = duration
            interpolator = DecelerateInterpolator(1.6f)
            addUpdateListener { progress = it.animatedValue as Float; invalidate() }
            if (end != null) addListener(object : android.animation.AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: android.animation.Animator) = end()
            })
            start()
        }
    }

    private fun move(step: Int) {
        index = (index + step + actions.size) % actions.size
        if (index < scroll) scroll = index
        if (index >= scroll + maxVisible) scroll = index - maxVisible + 1
        invalidate()
    }

    /** Takes every controller key while open: Up/Down choose, A selects, B goes back a page, Y closes. */
    fun handle(event: KeyEvent): Boolean {
        if (closing) return true
        val down = event.action == KeyEvent.ACTION_DOWN
        val up = event.action == KeyEvent.ACTION_UP && !event.isCanceled
        when (event.keyCode) {
            KeyEvent.KEYCODE_DPAD_UP -> if (down) move(-1)
            KeyEvent.KEYCODE_DPAD_DOWN -> if (down) move(1)
            KeyEvent.KEYCODE_BUTTON_A, KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER -> if (up) choose(index)
            KeyEvent.KEYCODE_BUTTON_B, KeyEvent.KEYCODE_BACK -> if (up) back()
            KeyEvent.KEYCODE_BUTTON_Y -> if (up) dismiss()
        }
        return true
    }

    private fun choose(position: Int) {
        val action = actions.getOrNull(position) ?: return
        val opens = action.opens
        if (opens != null) {
            if (closing) return
            closing = true
            opens { if (parent != null) finish(null) }
        } else if (action.closes) close(action.run) else { action.run(); invalidate() }
    }

    override fun onTouchEvent(event: android.view.MotionEvent): Boolean {
        if (event.actionMasked != android.view.MotionEvent.ACTION_UP) return true
        val hit = (if (deck) deckRects() else itemRects()).indexOfFirst { it.contains(event.x, event.y) }
        if (hit >= 0) { index = scroll + hit; choose(index) } else dismiss()
        return true
    }

    private val itemHeight get() = height * 0.075f
    private fun headerHeight(title: String?) = if (title == null) 0f else itemHeight * 0.75f
    private val visibleCount get() = minOf(actions.size, maxVisible)
    private val cornerRadius get() = if (glow) 14 * density else height * 0.034f

    private fun menuBounds(title: String? = pageTitle, count: Int = visibleCount): RectF {
        val w = width.toFloat(); val h = height.toFloat()
        if (beside) {
            // Beside the artwork, level with its middle.
            val art = besideArt()
            val menuHeight = headerHeight(title) + itemHeight * count + itemHeight * 0.3f
            val left = art.right + w * 0.03f
            val right = minOf(w - w * 0.03f, left + w * 0.3f)
            val top = (art.centerY() - menuHeight / 2f).coerceIn(h * 0.06f, maxOf(h * 0.06f, h * (1f - GlowStyle.FOOTER) - menuHeight - h * 0.02f))
            return RectF(left, top, right, top + menuHeight)
        }
        val menuWidth = w * if (w > h) 0.38f else 0.86f
        val top = h * if (w > h) 0.44f else 0.40f
        return RectF((w - menuWidth) / 2f, top, (w + menuWidth) / 2f,
            top + headerHeight(title) + itemHeight * count + itemHeight * 0.3f)
    }

    /** The panel as drawn: while pages slide it grows or shrinks from the old page's height to the new one's. */
    private fun panelBounds(): RectF {
        val menu = menuBounds()
        val from = leaving ?: return menu
        menu.bottom = lerp(menuBounds(from.title, minOf(from.actions.size, maxVisible)).bottom, menu.bottom, slide)
        return menu
    }

    /** The visible rows of a page, from its scroll position, shifted sideways by [dx]. */
    private fun itemRects(title: String? = pageTitle, count: Int = visibleCount, dx: Float = 0f): List<RectF> {
        val menu = menuBounds(title, count)
        val header = headerHeight(title)
        return (0 until count).map { i ->
            RectF(menu.left + itemHeight * 0.15f + dx, menu.top + header + itemHeight * (0.15f + i),
                menu.right - itemHeight * 0.15f + dx, menu.top + header + itemHeight * (1.15f + i))
        }
    }

    /**
     * Takes a tiny copy of the screen before the menu covers it. Enlarged with filtering behind the
     * panel it reads as frosted glass, the same way the Systems panel softens its hero.
     */
    private fun captureFrost() {
        val window = activity.window ?: return
        val decor = window.decorView
        if (decor.width <= 0 || decor.height <= 0) return
        val small = Bitmap.createBitmap(192, maxOf(1, 192 * decor.height / decor.width), Bitmap.Config.ARGB_8888)
        frostRect.set(0f, 0f, decor.width.toFloat(), decor.height.toFloat())
        runCatching {
            android.view.PixelCopy.request(window, small, { result ->
                if (result != android.view.PixelCopy.SUCCESS || closing) return@request
                val soft = Bitmap.createScaledBitmap(small, 40, maxOf(1, 40 * small.height / small.width), true)
                if (soft !== small) small.recycle()
                // Even out the brightness, so text on the glass stays easy to read over light screens.
                val pixels = IntArray(soft.width * soft.height).also { soft.getPixels(it, 0, soft.width, 0, 0, soft.width, soft.height) }
                val luminance = pixels.map { (0.2126f * Color.red(it) + 0.7152f * Color.green(it) + 0.0722f * Color.blue(it)) / 255f }.average().toFloat()
                frostDarken = if (luminance > FROST_LUMINANCE) ((1f - FROST_LUMINANCE / luminance) * 255).toInt() else 0
                frost = soft
                invalidate()
            }, android.os.Handler(android.os.Looper.getMainLooper()))
        }
    }

    private fun lerp(a: Float, b: Float, t: Float) = a + (b - a) * t

    override fun onDraw(canvas: Canvas) {
        if (deck) { drawDeck(canvas); return }
        val p = progress
        val w = width.toFloat(); val h = height.toFloat()
        // A light dim, so the screen stays visible behind the menu while settings change it.
        if (glow) {
            // Ember's strip of button hints stays clear: it names this menu's buttons while it is open.
            paint.style = Paint.Style.FILL; paint.color = Color.argb((70 * p).toInt(), 0, 0, 0)
            canvas.drawRect(0f, 0f, w, h * (1f - GlowStyle.FOOTER), paint)
        } else canvas.drawColor(Color.argb((70 * p).toInt(), 0, 0, 0))

        // The logo lifts from its place in the view towards the centre, growing as it comes forward.
        getLocationInWindow(location)
        val start = RectF(from.left - location[0], from.top - location[1], from.right - location[0], from.bottom - location[1])
        val aspect = if (logo != null) logo.width / logo.height.toFloat() else 4f
        val art = if (beside) besideArt() else null
        val targetHeight = art?.height() ?: if (grow) minOf(h * 0.2f, w * 0.44f / aspect) else start.height()
        val targetWidth = art?.width() ?: if (grow) targetHeight * aspect else start.width()
        // Above the menu, but never off the top of the screen for tall artwork.
        val targetCentreY = art?.centerY() ?: maxOf(menuBounds().top - h * 0.05f - targetHeight / 2f, targetHeight / 2f + h * 0.02f)
        val cx = lerp(start.centerX(), w / 2f, p); val cy = lerp(start.centerY(), targetCentreY, p)
        val lw = lerp(start.width(), targetWidth, p); val lh = lerp(start.height(), targetHeight, p)
        logoRect.set(cx - lw / 2f, cy - lh / 2f, cx + lw / 2f, cy + lh / 2f)

        // An accent glow behind the lifted logo.
        val glowRadius = maxOf(logoRect.width(), logoRect.height()) * 0.75f
        if (glowRadius > 1f) {
            // A clean paint: the rows leave their highlight's fade on it, which would dim the glow mid-slide.
            paint.style = Paint.Style.FILL
            paint.color = Color.WHITE
            paint.shader = RadialGradient(cx, cy, glowRadius,
                Color.argb((110 * p).toInt(), Color.red(theme.accent), Color.green(theme.accent), Color.blue(theme.accent)),
                Color.TRANSPARENT, Shader.TileMode.CLAMP)
            canvas.drawCircle(cx, cy, glowRadius, paint)
            paint.shader = null
        }
        paint.alpha = 255
        if (logo != null) {
            paint.colorFilter = logoFilter
            canvas.drawBitmap(logo, null, logoRect, paint)
            paint.colorFilter = null
        } else {
            textPaint.color = theme.text
            textPaint.textSize = logoRect.height() * 0.6f
            textPaint.textAlign = Paint.Align.CENTER
            canvas.drawText(title, cx, cy - (textPaint.ascent() + textPaint.descent()) / 2f, textPaint)
        }

        // Options slide up beneath it on a glass panel, matching the Systems panel. In Ember they open out to its side.
        val rise = if (beside) 0f else (1f - p) * h * 0.06f
        shiftX = if (beside) -(1f - p) * w * 0.06f else 0f
        canvas.save()
        canvas.translate(shiftX, rise)
        val menu = panelBounds()
        drawGlass(canvas, menu, p, rise)
        canvas.save()
        clip.reset(); clip.addRoundRect(menu, cornerRadius, cornerRadius, android.graphics.Path.Direction.CW)
        canvas.clipPath(clip)
        val from = leaving
        if (from != null) {
            // The old page leaves one way as the new one arrives from the other.
            val travel = menu.width()
            drawPage(canvas, from.title, from.actions, from.index, from.scroll, -slideDirection * travel * slide, p * (1f - 0.6f * slide))
            drawPage(canvas, pageTitle, actions, index, scroll, slideDirection * travel * (1f - slide), p * (0.4f + 0.6f * slide))
        } else drawPage(canvas, pageTitle, actions, index, scroll, 0f, p)
        canvas.restore()
        canvas.restore()
    }

    private fun gradient(x0: Float, y0: Float, x1: Float, y1: Float, colors: IntArray, stops: FloatArray) =
        android.graphics.LinearGradient(x0, y0, x1, y1, colors, stops, Shader.TileMode.CLAMP)

    private fun white(alpha: Float) = Color.argb(alpha.toInt().coerceIn(0, 255), 255, 255, 255)

    /** Frosted glass: the softened screen behind, the panel colour over it, light across it and a soft shadow. */
    private fun drawGlass(canvas: Canvas, menu: RectF, p: Float, rise: Float) {
        if (glow) { drawGlowGlass(canvas, menu, p, rise); return }
        val h = height.toFloat()
        val radius = cornerRadius
        shadowPaint.style = Paint.Style.FILL
        shadowPaint.color = Color.argb((255 * p).toInt(), 0, 0, 0)
        shadowPaint.setShadowLayer(radius * 1.2f, 0f, radius * 0.35f, Color.argb((150 * p).toInt(), 0, 0, 0))
        canvas.drawRoundRect(menu, radius, radius, shadowPaint)

        canvas.save()
        clip.reset(); clip.addRoundRect(menu, radius, radius, android.graphics.Path.Direction.CW)
        canvas.clipPath(clip)
        val image = frost
        if (image != null) {
            // Lined up with the screen behind, undoing the panel's rise as it opens.
            getLocationInWindow(location)
            rect.set(frostRect); rect.offset(-location[0].toFloat(), -location[1] - rise)
            paint.alpha = (255 * p).toInt()
            canvas.drawBitmap(image, null, rect, paint)
            paint.alpha = 255
            canvas.drawColor(Color.argb((frostDarken * p).toInt(), 0, 0, 0))
            canvas.drawColor(Color.argb((90 * p).toInt(), Color.red(theme.surface), Color.green(theme.surface), Color.blue(theme.surface)))
            val tint = SystemsPanel.glassTint(theme)
            canvas.drawColor(Color.argb((Color.alpha(tint) * p).toInt(), Color.red(tint), Color.green(tint), Color.blue(tint)))
        } else {
            paint.style = Paint.Style.FILL
            paint.color = theme.surface; paint.alpha = (235 * p).toInt()
            canvas.drawRect(menu, paint)
        }
        // Light falls across the surface from the top left, with a bright rim along the top like the glass's edge.
        sheenPaint.style = Paint.Style.FILL
        sheenPaint.shader = gradient(menu.left, menu.top, menu.left + menu.width() * 0.9f, menu.top + menu.height() * 0.75f,
            intArrayOf(white(54 * p), white(12 * p), white(0f)), floatArrayOf(0f, 0.45f, 1f))
        canvas.drawRect(menu, sheenPaint)
        val rim = (h * 0.008f).coerceIn(3f, 10f)
        sheenPaint.shader = gradient(0f, menu.top, 0f, menu.top + rim, intArrayOf(white(110 * p), white(0f)), floatArrayOf(0f, 1f))
        canvas.drawRect(menu.left, menu.top, menu.right, menu.top + rim, sheenPaint)
        sheenPaint.shader = null
        canvas.restore()

        // A fine edge in the panel colour.
        val edge = SystemsPanel.fillColor(SystemsPanel.Style.GLASS, theme)
        paint.style = Paint.Style.STROKE; paint.strokeWidth = (h * 0.002f).coerceAtLeast(1.5f)
        paint.color = Color.argb((110 * p).toInt(), Color.red(edge), Color.green(edge), Color.blue(edge))
        canvas.drawRoundRect(menu, radius, radius, paint)
        paint.style = Paint.Style.FILL
    }

    /**
     * Ember's glass panel, as its settings panel is drawn: the softened screen behind, washed with Ember's background
     * so it reads as one of its panels, then a faint white glass and a fine light edge.
     */
    private fun drawGlowGlass(canvas: Canvas, menu: RectF, p: Float, rise: Float) {
        val radius = cornerRadius
        shadowPaint.style = Paint.Style.FILL
        shadowPaint.color = Color.argb((255 * p).toInt(), 0, 0, 0)
        shadowPaint.setShadowLayer(radius * 1.6f, 0f, radius * 0.4f, Color.argb((110 * p).toInt(), 0, 0, 0))
        canvas.drawRoundRect(menu, radius, radius, shadowPaint)
        canvas.save()
        clip.reset(); clip.addRoundRect(menu, radius, radius, android.graphics.Path.Direction.CW)
        canvas.clipPath(clip)
        frost?.let { image ->
            getLocationInWindow(location)
            rect.set(frostRect); rect.offset(-location[0] - shiftX, -location[1] - rise)
            paint.alpha = (255 * p).toInt()
            canvas.drawBitmap(image, null, rect, paint)
            paint.alpha = 255
        }
        val base = theme.background
        canvas.drawColor(Color.argb(((if (frost == null) 245 else 175) * p).toInt(), Color.red(base), Color.green(base), Color.blue(base)))
        canvas.drawColor(Color.argb((40 * p).toInt(), 255, 255, 255))
        canvas.restore()
        paint.style = Paint.Style.STROKE; paint.strokeWidth = density
        paint.color = Color.argb((56 * p).toInt(), 255, 255, 255)
        canvas.drawRoundRect(menu, radius, radius, paint)
        paint.style = Paint.Style.FILL
    }

    /** One page's title and rows, shifted sideways by [dx]. A row's value (after " · ") sits at its right edge. */
    private fun drawPage(canvas: Canvas, title: String?, rows: List<Action>, selected: Int, first: Int, dx: Float, alpha: Float) {
        val h = height.toFloat()
        val a = alpha.coerceIn(0f, 1f)
        val count = minOf(rows.size, maxVisible)
        val menu = menuBounds(title, count)
        val radius = cornerRadius * 0.55f
        textPaint.textAlign = Paint.Align.LEFT
        title?.let { header ->
            textPaint.color = if (glow) GlowStyle.ink(170) else theme.muted; textPaint.alpha = (Color.alpha(textPaint.color) * a).toInt()
            textPaint.textSize = h * 0.026f
            canvas.drawText(header, menu.left + h * 0.03f + dx, menu.top + headerHeight(title) * 0.72f, textPaint)
        }
        textPaint.textSize = h * 0.032f
        val pad = h * 0.025f
        itemRects(title, count, dx).forEachIndexed { row, item ->
            val i = first + row
            val action = rows.getOrNull(i) ?: return@forEachIndexed
            val chosen = i == selected
            if (glow) {
                // Ember's settings rows: faint glass, the chosen one brighter and outlined in the accent.
                val r = 10 * density
                paint.style = Paint.Style.FILL
                paint.color = Color.argb(((if (chosen) 66 else 34) * a).toInt(), 255, 255, 255)
                canvas.drawRoundRect(item, r, r, paint)
                paint.style = Paint.Style.STROKE; paint.strokeWidth = (if (chosen) 2 else 1) * density
                paint.color = if (chosen) DeckStyle.withAlpha(DeckStyle.ACCENT, (255 * a).toInt()) else Color.argb((48 * a).toInt(), 255, 255, 255)
                canvas.drawRoundRect(item, r, r, paint)
                paint.style = Paint.Style.FILL
            } else if (chosen) {
                paint.style = Paint.Style.FILL
                paint.color = theme.accent; paint.alpha = (70 * a).toInt()
                canvas.drawRoundRect(item, radius, radius, paint)
                paint.style = Paint.Style.STROKE; paint.strokeWidth = (h * 0.003f).coerceAtLeast(1.5f); paint.alpha = (230 * a).toInt()
                canvas.drawRoundRect(item, radius, radius, paint)
                paint.style = Paint.Style.FILL
            }
            val label = action.label()
            val split = label.indexOf(" · ")
            val name = if (split >= 0) label.substring(0, split) else label
            val value = if (split >= 0) label.substring(split + 3) else null
            val baseline = item.centerY() - (textPaint.ascent() + textPaint.descent()) / 2f
            var room = item.width() - pad * 2
            if (value != null) {
                val shown = android.text.TextUtils.ellipsize(value, textPaint, item.width() * 0.5f,
                    android.text.TextUtils.TruncateAt.END).toString()
                textPaint.color = if (glow) GlowStyle.ink() else if (chosen) theme.text else theme.muted
                textPaint.alpha = ((if (glow) 170 else if (chosen) 200 else 190) * a).toInt()
                textPaint.textAlign = Paint.Align.RIGHT
                canvas.drawText(shown, item.right - pad, baseline, textPaint)
                textPaint.textAlign = Paint.Align.LEFT
                room -= textPaint.measureText(shown) + pad
            }
            textPaint.color = if (glow) GlowStyle.ink() else if (chosen) theme.text else theme.muted
            textPaint.alpha = ((if (glow && !chosen) 215 else 255) * a).toInt()
            val shownName = android.text.TextUtils.ellipsize(name, textPaint, room.coerceAtLeast(0f),
                android.text.TextUtils.TruncateAt.END).toString()
            canvas.drawText(shownName, item.left + pad, baseline, textPaint)
        }
    }

    // ---- The console look: a panel that slides in from the right edge ----

    private val deckTop get() = height * 0.052f
    private val deckBottom get() = height * (1f - DeckStyle.FOOTER)
    private val deckPanelWidth get() = width * if (width > height) 0.27f else 0.82f
    private val deckIconWidth get() = deckPanelWidth * 0.14f
    private val deckRowsTop get() = deckTop + height * 0.095f
    private val deckRowHeight get() = height * 0.06f
    private val deckVisible get() = if (height == 0) 10 else ((deckBottom - deckRowsTop) / deckRowHeight).toInt().coerceAtLeast(3)
    private val deckLeft get() = width - deckPanelWidth * progress

    private fun deckRects(count: Int = visibleCount, dx: Float = 0f): List<RectF> {
        val left = deckLeft + deckIconWidth
        return (0 until count).map { i ->
            RectF(left + dx, deckRowsTop + deckRowHeight * i, width + dx, deckRowsTop + deckRowHeight * (i + 1))
        }
    }

    private fun drawDeck(canvas: Canvas) {
        val p = progress
        val w = width.toFloat(); val h = height.toFloat()
        canvas.drawColor(Color.argb((205 * p).toInt(), 9, 12, 19))
        val left = deckLeft
        paint.shader = null
        paint.style = Paint.Style.FILL
        paint.color = DeckStyle.PANEL
        canvas.drawRect(left, 0f, w, h, paint)
        // The column of section icons down the panel's left side, with this menu's lit.
        val cell = deckIconWidth
        rect.set(left, deckTop + h * 0.03f, left + cell, deckTop + h * 0.03f + cell)
        paint.color = DeckStyle.ROW
        canvas.drawRect(rect, paint)
        paint.color = Color.WHITE
        val lineW = cell * 0.36f; val lineH = (cell * 0.05f).coerceAtLeast(2f)
        for (i in -1..1) {
            val y = rect.centerY() + i * cell * 0.13f
            canvas.drawRoundRect(rect.centerX() - lineW / 2f, y - lineH / 2f, rect.centerX() + lineW / 2f, y + lineH / 2f, lineH, lineH, paint)
        }
        canvas.save()
        canvas.clipRect(left + cell, deckTop, w, deckBottom)
        val from = leaving
        if (from != null) {
            val travel = deckPanelWidth - cell
            drawDeckPage(canvas, from.title, from.actions, from.index, from.scroll, -slideDirection * travel * slide, 1f - slide)
            drawDeckPage(canvas, pageTitle, actions, index, scroll, slideDirection * travel * (1f - slide), slide)
        } else drawDeckPage(canvas, pageTitle, actions, index, scroll, 0f, 1f)
        canvas.restore()
        // The bars above and below go black while the panel is open.
        paint.color = Color.argb((255 * p).toInt(), 0, 0, 0)
        canvas.drawRect(0f, 0f, w, deckTop, paint)
        DeckStyle.drawStatus(activity, canvas, w, h, paint, textPaint, battery, resources.displayMetrics.density)
        DeckStyle.drawFooter(canvas, w, h, paint, textPaint, listOf(DeckStyle.Hint("A", "SELECT"), DeckStyle.Hint("B", "BACK")))
    }

    /** One page: its title, then rows split by fine lines, each value at the right and On or Off as a switch. */
    private fun drawDeckPage(canvas: Canvas, header: String?, rows: List<Action>, selected: Int, first: Int, dx: Float, alpha: Float) {
        val h = height.toFloat()
        val a = alpha.coerceIn(0f, 1f)
        val left = deckLeft + deckIconWidth + dx
        val pad = h * 0.028f
        textPaint.textAlign = Paint.Align.LEFT
        textPaint.typeface = android.graphics.Typeface.DEFAULT_BOLD
        textPaint.textSize = h * 0.032f
        textPaint.color = Color.WHITE; textPaint.alpha = (255 * a).toInt()
        textPaint.letterSpacing = 0f
        val heading = header ?: title
        canvas.drawText(android.text.TextUtils.ellipsize(heading, textPaint, deckPanelWidth - deckIconWidth - pad * 2,
            android.text.TextUtils.TruncateAt.END).toString(), left + pad, deckTop + h * 0.062f, textPaint)
        val count = minOf(rows.size, maxVisible)
        deckRects(count, dx).forEachIndexed { row, item ->
            val i = first + row
            val action = rows.getOrNull(i) ?: return@forEachIndexed
            val chosen = i == selected
            paint.style = Paint.Style.FILL
            if (chosen) {
                paint.color = Color.rgb(47, 53, 66); paint.alpha = (255 * a).toInt()
                canvas.drawRect(item, paint)
            }
            paint.color = DeckStyle.ROW; paint.alpha = (255 * a).toInt()
            canvas.drawRect(item.left + pad, item.bottom - (h * 0.0018f).coerceAtLeast(1f), item.right, item.bottom, paint)
            val label = action.label()
            val split = label.indexOf(" · ")
            val name = if (split >= 0) label.substring(0, split) else label
            val value = if (split >= 0) label.substring(split + 3) else null
            textPaint.typeface = android.graphics.Typeface.DEFAULT
            textPaint.textSize = h * 0.023f
            val baseline = item.centerY() - (textPaint.ascent() + textPaint.descent()) / 2f
            var room = item.width() - pad * 2
            val switch = value?.let { if (it.equals("On", true)) true else if (it.equals("Off", true)) false else null }
            if (switch != null) {
                val trackW = h * 0.055f; val trackH = h * 0.03f
                rect.set(item.right - pad - trackW, item.centerY() - trackH / 2f, item.right - pad, item.centerY() + trackH / 2f)
                paint.color = if (switch) DeckStyle.ACCENT else Color.rgb(61, 68, 80); paint.alpha = (255 * a).toInt()
                canvas.drawRoundRect(rect, trackH / 2f, trackH / 2f, paint)
                paint.color = Color.WHITE; paint.alpha = (255 * a).toInt()
                val knob = trackH * 0.42f
                canvas.drawCircle(if (switch) rect.right - trackH / 2f else rect.left + trackH / 2f, rect.centerY(), knob, paint)
                room -= trackW + pad
            } else if (value != null) {
                textPaint.color = DeckStyle.MUTED; textPaint.alpha = (255 * a).toInt()
                val shown = android.text.TextUtils.ellipsize(value, textPaint, item.width() * 0.45f,
                    android.text.TextUtils.TruncateAt.END).toString()
                textPaint.textAlign = Paint.Align.RIGHT
                canvas.drawText(shown, item.right - pad, baseline, textPaint)
                textPaint.textAlign = Paint.Align.LEFT
                room -= textPaint.measureText(shown) + pad
            }
            textPaint.color = Color.WHITE; textPaint.alpha = (255 * a).toInt()
            canvas.drawText(android.text.TextUtils.ellipsize(name, textPaint, room.coerceAtLeast(0f),
                android.text.TextUtils.TruncateAt.END).toString(), item.left + pad, baseline, textPaint)
        }
        // A thin bar on the right when the list runs past the panel.
        if (rows.size > count) {
            val track = deckBottom - deckRowsTop
            val barH = track * count / rows.size
            val barTop = deckRowsTop + track * first / rows.size
            paint.color = Color.argb((120 * a).toInt(), 255, 255, 255)
            canvas.drawRect(width - h * 0.005f + dx, barTop, width.toFloat() + dx, barTop + barH, paint)
        }
        textPaint.typeface = android.graphics.Typeface.DEFAULT
    }

    private companion object {
        /** Brightness the frost is brought down to, so text on the panel stays easy to read. */
        const val FROST_LUMINANCE = 0.22f
    }
}
