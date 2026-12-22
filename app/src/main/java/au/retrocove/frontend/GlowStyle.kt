package au.retrocove.frontend

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.text.TextPaint
import java.util.WeakHashMap
import kotlin.math.roundToInt

/**
 * The drawing the glow look's screens share: a blurred picture behind everything, frosted glass cards,
 * a tab bar between the shoulder buttons with a short accent bar under the open tab, and a glass strip
 * along the bottom naming what the buttons do.
 */
internal object GlowStyle {
    /** Winhanced's round arrow at the end of a row that opens a page. */
    class ArrowMark(private val density: Float) : android.graphics.drawable.Drawable() {
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE; strokeWidth = 1.3f * density; strokeCap = Paint.Cap.ROUND; color = ink(200)
        }
        override fun getIntrinsicWidth() = (30 * density).toInt()
        override fun getIntrinsicHeight() = (30 * density).toInt()
        override fun draw(canvas: Canvas) {
            val cx = bounds.exactCenterX(); val cy = bounds.exactCenterY()
            val r = minOf(bounds.width(), bounds.height()) / 2f - paint.strokeWidth
            canvas.drawCircle(cx, cy, r, paint)
            val a = r * 0.32f
            canvas.drawLine(cx - a * 0.45f, cy - a, cx + a * 0.55f, cy, paint)
            canvas.drawLine(cx + a * 0.55f, cy, cx - a * 0.45f, cy + a, paint)
        }
        override fun setAlpha(alpha: Int) { paint.alpha = alpha }
        override fun setColorFilter(filter: android.graphics.ColorFilter?) { paint.colorFilter = filter }
        @Deprecated("Deprecated in Java") override fun getOpacity() = android.graphics.PixelFormat.TRANSLUCENT
    }

    val MEDIUM: Typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)

    private val blurred = WeakHashMap<Bitmap, Bitmap>()
    private val source = Rect()
    private val rect = RectF()

    /** A small, heavily softened copy of a picture; stretched over the screen it reads as a deep blur. */
    fun blur(bitmap: Bitmap): Bitmap? = blurred[bitmap] ?: runCatching {
        val soft = if (bitmap.config == Bitmap.Config.HARDWARE) bitmap.copy(Bitmap.Config.ARGB_8888, false) else bitmap
        val w = 72
        val h = (w.toFloat() * soft.height / soft.width).roundToInt().coerceIn(16, 128)
        val small = Bitmap.createScaledBitmap(soft, w, h, true)
        val pixels = IntArray(w * h)
        small.getPixels(pixels, 0, w, 0, 0, w, h)
        val other = IntArray(w * h)
        repeat(3) {
            box(pixels, other, w, h, 5, horizontal = true)
            box(other, pixels, w, h, 5, horizontal = false)
        }
        Bitmap.createBitmap(pixels, w, h, Bitmap.Config.ARGB_8888)
    }.getOrNull()?.also { blurred[bitmap] = it }

    private fun box(from: IntArray, to: IntArray, w: Int, h: Int, radius: Int, horizontal: Boolean) {
        val lines = if (horizontal) h else w
        val length = if (horizontal) w else h
        for (line in 0 until lines) {
            for (i in 0 until length) {
                var r = 0; var g = 0; var b = 0; var n = 0
                for (k in -radius..radius) {
                    val j = (i + k).coerceIn(0, length - 1)
                    val c = if (horizontal) from[line * w + j] else from[j * w + line]
                    r += c shr 16 and 255; g += c shr 8 and 255; b += c and 255; n++
                }
                val out = Color.rgb(r / n, g / n, b / n)
                if (horizontal) to[line * w + i] else to[i * w + line] = out
            }
        }
    }

    /** Fills the area with a picture, cropped from its middle to keep its shape. */
    fun drawFill(canvas: Canvas, paint: Paint, bitmap: Bitmap, left: Float, top: Float, right: Float, bottom: Float, alpha: Int = 255) {
        val w = right - left; val h = bottom - top
        if (w <= 0f || h <= 0f) return
        val scale = maxOf(w / bitmap.width, h / bitmap.height)
        val sw = (w / scale).roundToInt().coerceIn(1, bitmap.width)
        val sh = (h / scale).roundToInt().coerceIn(1, bitmap.height)
        val sx = (bitmap.width - sw) / 2; val sy = (bitmap.height - sh) / 2
        source.set(sx, sy, sx + sw, sy + sh)
        rect.set(left, top, right, bottom)
        paint.alpha = alpha
        canvas.drawBitmap(bitmap, source, rect, paint)
        paint.alpha = 255
    }

    /** Whether a glow theme is drawn light, as Winhanced is by default: dark type over a pale grey backdrop. */
    fun light(theme: OrbitThemes.Theme?) = theme != null && DeckStyle.glow(theme) && Color.luminance(theme.background) > 0.5f
    /** Whether the current theme is drawn light. */
    val light get() = light(runCatching { OrbitThemes.current() }.getOrNull())
    /** Type and marks: white over the dark backdrop, near-black over the light one. */
    fun ink(alpha: Int = 255) = if (light) Color.argb(alpha, 27, 27, 27) else Color.argb(alpha, 255, 255, 255)
    /**
     * The accent for small type: the theme's own where it stands out from the glass behind it, otherwise moved towards
     * the ink until it does. A raspberry accent over violet was all but invisible.
     */
    fun accentInk(): Int {
        val theme = runCatching { OrbitThemes.current() }.getOrNull() ?: return DeckStyle.ACCENT
        // About the brightest a selected row gets: the backdrop with the accent's bloom, under two sheets of glass.
        val behind = mix(mix(theme.background, theme.accent, 0.2f), Color.WHITE, if (light) 0f else 0.3f)
        return readable(theme.accent, behind, 4.5f)
    }
    /** [color], moved towards the ink only as far as it takes to stand out from [behind] by [contrast]. */
    fun readable(color: Int, behind: Int, contrast: Float): Int {
        val ink = ink()
        for (step in 0..10) {
            val shade = mix(color, ink, step / 10f)
            val a = Color.luminance(shade); val b = Color.luminance(behind)
            if ((maxOf(a, b) + 0.05f) / (minOf(a, b) + 0.05f) >= contrast) return shade
        }
        return ink
    }
    fun mix(from: Int, to: Int, amount: Float) = Color.rgb(
        (Color.red(from) + (Color.red(to) - Color.red(from)) * amount).toInt(),
        (Color.green(from) + (Color.green(to) - Color.green(from)) * amount).toInt(),
        (Color.blue(from) + (Color.blue(to) - Color.blue(from)) * amount).toInt())
    /** A soft shadow that keeps type readable over pictures: dark under white type, a pale glow under dark type. */
    fun halo(alpha: Int) = if (light) Color.argb(alpha, 255, 255, 255) else Color.argb(alpha, 0, 0, 0)
    /** A band that sets part of the screen apart, such as the tab row or the strip of hints: darker, lightly so when light. */
    fun shade(alpha: Int) = Color.argb(if (light) alpha / 4 else alpha, 0, 0, 0)

    /** The screen behind everything: the theme's colour with soft blooms of its accent, under any blurred picture. */
    fun drawBase(canvas: Canvas, paint: Paint, theme: OrbitThemes.Theme, w: Float, top: Float, bottom: Float) {
        paint.shader = null
        paint.color = theme.background
        canvas.drawRect(0f, top, w, bottom, paint)
        val h = bottom - top
        fun bloom(cx: Float, cy: Float, radius: Float, color: Int, alpha: Int) {
            paint.shader = RadialGradient(cx, cy, radius, DeckStyle.withAlpha(color, alpha), DeckStyle.withAlpha(color, 0), Shader.TileMode.CLAMP)
            canvas.drawRect(0f, top, w, bottom, paint)
        }
        if (light(theme)) {
            // Winhanced's default: pale grey washed with soft blue, teal and violet light.
            // The first is the accent's light, as in Winhanced: blue with its default accent.
            bloom(w * 0.06f, top + h * 0.55f, h * 0.75f, androidx.core.graphics.ColorUtils.blendARGB(theme.accent, Color.WHITE, 0.45f), 150)
            bloom(w * 0.55f, top + h * 0.1f, h * 0.6f, Color.rgb(95, 180, 165), 120)
            bloom(w * 0.62f, top + h * 0.72f, h * 0.6f, theme.surface, 130)
        } else {
            // The accent glows in from the left, as Winhanced's does, and the background's lighter shade from the right.
            bloom(w * 0.04f, top + h * 0.16f, h * 0.8f, theme.accent, 105)
            bloom(w * 0.08f, top + h * 0.98f, h * 0.55f, theme.accent, 80)
            bloom(w * 0.78f, top + h * 0.5f, h * 0.65f, theme.surface, 150)
        }
        paint.shader = null
    }

    /** A frosted card; the focused one is brighter and outlined in the accent. */
    fun drawGlass(canvas: Canvas, paint: Paint, bounds: RectF, radius: Float, focused: Boolean, accent: Int, density: Float) {
        paint.shader = null
        paint.style = Paint.Style.FILL
        paint.color = Color.argb(if (focused) 62 else 38, 255, 255, 255)
        canvas.drawRoundRect(bounds, radius, radius, paint)
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = (if (focused) 2f else 1f) * density
        paint.color = if (focused) accent else Color.argb(56, 255, 255, 255)
        canvas.drawRoundRect(bounds, radius, radius, paint)
        paint.style = Paint.Style.FILL
    }

    /** A shoulder button's badge beside a tab bar. */
    fun drawShoulder(canvas: Canvas, paint: Paint, text: TextPaint, label: String, cx: Float, cy: Float, h: Float) {
        val bw = h * 0.042f; val bh = h * 0.026f
        rect.set(cx - bw / 2f, cy - bh / 2f, cx + bw / 2f, cy + bh / 2f)
        paint.shader = null; paint.style = Paint.Style.FILL
        paint.color = Color.rgb(24, 27, 36)
        canvas.drawRoundRect(rect, bh * 0.36f, bh * 0.36f, paint)
        text.typeface = Typeface.DEFAULT_BOLD
        text.textSize = h * 0.015f
        text.letterSpacing = 0f
        text.color = Color.WHITE
        text.textAlign = Paint.Align.CENTER
        canvas.drawText(label, cx, cy - (text.ascent() + text.descent()) / 2f, text)
        text.textAlign = Paint.Align.LEFT
    }

    /**
     * Tabs in a line starting at [left], the open one bold with a short accent bar under it.
     * Returns where each tab was drawn, for touch.
     */
    fun drawTabs(canvas: Canvas, paint: Paint, text: TextPaint, labels: List<String>, current: Int, left: Float, cy: Float, h: Float, accent: Int,
        bar: Boolean = true): List<RectF> {
        val space = h * 0.047f
        val bounds = ArrayList<RectF>(labels.size)
        var x = left
        text.textSize = h * 0.027f
        text.letterSpacing = 0f
        text.textAlign = Paint.Align.LEFT
        labels.forEachIndexed { index, label ->
            val lit = index == current
            text.typeface = if (lit) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
            text.color = if (lit) ink() else ink(205)
            val width = text.measureText(label)
            canvas.drawText(label, x, cy - (text.ascent() + text.descent()) / 2f, text)
            if (lit && bar) {
                val bar = h * 0.0085f; val barWidth = h * 0.055f
                paint.shader = null; paint.style = Paint.Style.FILL; paint.color = accent
                rect.set(x + (width - barWidth) / 2f, cy + h * 0.03f, x + (width + barWidth) / 2f, cy + h * 0.03f + bar)
                canvas.drawRoundRect(rect, bar / 2f, bar / 2f, paint)
            }
            bounds += RectF(x - space / 2f, cy - h * 0.04f, x + width + space / 2f, cy + h * 0.045f)
            x += width + space
        }
        return bounds
    }

    /**
     * The library's tab row: a dark band across the top with the shoulder marks, and the tab names sliding so the
     * open one stays in view. The library's pages and the Theatre draw the same row in the same place, and when
     * the open tab changes the names and the bar under them slide from where they last stood, so holding a
     * shoulder button carries the bar smoothly from name to name.
     *
     * [h] is the height the row is measured against and [top] where the screen's top edge lies (the band reaches
     * up to it); [view] is redrawn while the slide runs.
     */
    fun drawLibraryTabs(canvas: Canvas, paint: Paint, text: TextPaint, names: List<String>, current: Int, w: Float, h: Float,
        top: Float, accent: Int, view: android.view.View) {
        val bandBottom = h * 0.132f
        paint.shader = null
        paint.style = Paint.Style.FILL
        paint.color = shade(60)
        canvas.drawRect(0f, top, w, bandBottom, paint)
        paint.color = Color.argb(40, 255, 255, 255)
        canvas.drawRect(0f, bandBottom - view.resources.displayMetrics.density, w, bandBottom, paint)
        val cy = h * 0.061f
        drawShoulder(canvas, paint, text, "L1", w * 0.028f, cy, h)
        drawShoulder(canvas, paint, text, "R1", w - w * 0.028f, cy, h)
        val roomLeft = w * 0.06f; val room = w * 0.88f
        val space = h * 0.047f
        // Where each name starts and how wide it is. Every name is measured in the same weight, so making the open
        // one bold never nudges the others along.
        text.textSize = h * 0.027f
        text.letterSpacing = 0f
        text.typeface = Typeface.DEFAULT
        var x = 0f
        val starts = FloatArray(names.size); val widths = FloatArray(names.size)
        names.forEachIndexed { index, label ->
            starts[index] = x; widths[index] = text.measureText(label); x += widths[index] + space
        }
        val total = x - space
        val now = android.os.SystemClock.uptimeMillis()
        // Only the page in front moves the row. One behind it, or one on its way out, keeps drawing the row as it
        // last stood, so it can never pull the row back to its own tab.
        // A view drawn off screen (a theme's preview) never leads, so it leaves the real row's slide alone.
        val leads = view.isAttachedToWindow && tabsLeader?.get().let { leader -> if (leader == null) view !is GlowTheatreView else leader === view }
        val held = if (leads) null else tabsDrawn[view]
        if (held == null && !leads) {
            // Behind from the start: the row as it would stand with nothing before it.
            val start = starts.getOrElse(current) { 0f }; val end = start + widths.getOrElse(current) { 0f }
            val shift = if (total <= room) 0f else (room * 0.82f - end).coerceAtMost(0f).coerceIn(room - total, 0f)
            drawTabNames(canvas, text, names, current, starts, widths, roomLeft + shift, roomLeft, room, top, bandBottom, cy, h)
            drawTabBar(canvas, paint, roomLeft + shift + (start + end) / 2f, cy, h, accent)
            return
        }
        if (held != null) {
            drawTabNames(canvas, text, names, current, starts, widths, roomLeft + held[0], roomLeft, room, top, bandBottom, cy, h)
            drawTabBar(canvas, paint, held[1], cy, h, accent)
            return
        }
        if (names != slideNames || current != slideCurrent) {
            // Only a step along the same row slides; a different row starts where it stands.
            val along = names == slideNames && slideCurrent >= 0
            // The row stays still while the bar moves along it, and only slides when the open tab comes near
            // an edge, by just enough to keep the next name or so beside it in view.
            val start = starts.getOrElse(current) { 0f }; val end = start + widths.getOrElse(current) { 0f }
            val margin = room * 0.18f
            var shift = if (along) slideToShift else 0f
            if (start + shift < margin) shift = margin - start
            if (end + shift > room - margin) shift = room - margin - end
            shift = if (total <= room) 0f else shift.coerceIn(room - total, 0f)
            slideFromShift = if (along) slideShift else shift
            slideFromBar = if (along) slideBar else roomLeft + shift + (start + end) / 2f
            slideToShift = shift
            slideStart = now
            slideNames = names; slideCurrent = current
        }
        val shift = slideToShift
        val barCentre = roomLeft + shift + starts.getOrElse(current) { 0f } + widths.getOrElse(current) { 0f } / 2f
        val t = ((now - slideStart) / TAB_SLIDE_MS.toFloat()).coerceIn(0f, 1f)
        val eased = 1f - (1f - t) * (1f - t) * (1f - t)
        slideShift = slideFromShift + (shift - slideFromShift) * eased
        slideBar = slideFromBar + (barCentre - slideFromBar) * eased
        tabsDrawn[view] = floatArrayOf(slideShift, slideBar)
        drawTabNames(canvas, text, names, current, starts, widths, roomLeft + slideShift, roomLeft, room, top, bandBottom, cy, h)
        drawTabBar(canvas, paint, slideBar, cy, h, accent)
        if (t < 1f) view.postInvalidateOnAnimation()
    }

    private fun drawTabNames(canvas: Canvas, text: TextPaint, names: List<String>, current: Int, starts: FloatArray, widths: FloatArray,
        left: Float, roomLeft: Float, room: Float, top: Float, bandBottom: Float, cy: Float, h: Float) {
        canvas.save()
        canvas.clipRect(roomLeft - h * 0.01f, top, roomLeft + room + h * 0.01f, bandBottom)
        names.forEachIndexed { index, label ->
            val lit = index == current
            text.typeface = if (lit) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
            text.color = if (lit) ink() else ink(205)
            // The bold name is centred where the plain one would stand.
            val drawn = if (lit) (widths[index] - text.measureText(label)) / 2f else 0f
            canvas.drawText(label, left + starts[index] + drawn, cy - (text.ascent() + text.descent()) / 2f, text)
        }
        text.typeface = Typeface.DEFAULT
        canvas.restore()
    }

    private fun drawTabBar(canvas: Canvas, paint: Paint, centre: Float, cy: Float, h: Float, accent: Int) {
        val bar = h * 0.0085f; val barWidth = h * 0.055f
        paint.shader = null; paint.style = Paint.Style.FILL; paint.color = accent
        rect.set(centre - barWidth / 2f, cy + h * 0.03f, centre + barWidth / 2f, cy + h * 0.03f + bar)
        canvas.drawRoundRect(rect, bar / 2f, bar / 2f, paint)
    }

    /**
     * The page whose tab row leads: a shelf (the Theatre or PS Remote Play) while it is in front, or, when this is
     * empty, the library's pages. The others draw their row as they last left it.
     */
    var tabsLeader: java.lang.ref.WeakReference<android.view.View>? = null
    private val tabsDrawn = java.util.WeakHashMap<android.view.View, FloatArray>()

    private const val TAB_SLIDE_MS = 220L
    private var slideToShift = 0f
    private var slideNames: List<String>? = null
    private var slideCurrent = -1
    private var slideShift = 0f
    private var slideBar = 0f
    private var slideFromShift = 0f
    private var slideFromBar = 0f
    private var slideStart = 0L

    /** The tab row is coming into view from elsewhere (Home, Systems): its bar starts on the open tab, with no slide. */
    fun jumpLibraryTabs() { slideCurrent = -1 }

    /** Where the library's pages stand on the screen (their top and height), so the Theatre lines its tab row up with theirs. */
    var libraryTop = -1
    var libraryHeight = -1

    /** How wide [drawTabs] draws these labels. */
    fun tabsWidth(text: TextPaint, labels: List<String>, current: Int, h: Float): Float {
        text.textSize = h * 0.027f
        text.letterSpacing = 0f
        var total = 0f
        labels.forEachIndexed { index, label ->
            text.typeface = if (index == current) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
            total += text.measureText(label)
        }
        return total + h * 0.047f * (labels.size - 1)
    }

    /** A small round badge in a cover's bottom corner naming its system, as a store's mark would. */
    fun drawBadge(canvas: Canvas, paint: Paint, text: TextPaint, label: String, card: RectF, h: Float) {
        val r = h * 0.017f
        text.typeface = Typeface.DEFAULT_BOLD
        text.textSize = r * (if (label.length > 2) 0.8f else 0.9f)
        text.letterSpacing = 0f
        // Round for two letters, and as wide as it needs to be for more.
        val half = maxOf(r, text.measureText(label) / 2f + r * 0.5f)
        val cx = card.right - half - h * 0.009f; val cy = card.bottom - r - h * 0.009f
        paint.shader = null; paint.style = Paint.Style.FILL
        paint.color = Color.argb(215, 20, 24, 34)
        canvas.drawRoundRect(cx - half, cy - r, cx + half, cy + r, r, r, paint)
        text.color = Color.WHITE
        text.textAlign = Paint.Align.CENTER
        canvas.drawText(label, cx, cy - (text.ascent() + text.descent()) / 2f, text)
        text.textAlign = Paint.Align.LEFT
    }

    const val FOOTER = 0.055f

    /** The glass strip along the bottom: each button as its place among the four face buttons, then what it does. */
    fun drawFooter(canvas: Canvas, w: Float, h: Float, paint: Paint, text: TextPaint, hints: List<DeckStyle.Hint>, density: Float) {
        val top = h * (1f - FOOTER)
        paint.shader = null; paint.style = Paint.Style.FILL
        paint.color = shade(70)
        canvas.drawRect(0f, top, w, h, paint)
        paint.color = Color.argb(30, 255, 255, 255)
        canvas.drawRect(0f, top, w, top + density, paint)
        val cy = top + (h - top) / 2f
        text.typeface = Typeface.DEFAULT
        text.textSize = h * 0.021f
        text.letterSpacing = 0f
        text.color = ink()
        text.textAlign = Paint.Align.LEFT
        var x = w - w * 0.04f
        val dot = h * 0.0048f; val reach = h * 0.0105f
        for (hint in hints.asReversed()) {
            val width = text.measureText(hint.label)
            x -= width
            canvas.drawText(hint.label, x, cy - (text.ascent() + text.descent()) / 2f, text)
            x -= h * 0.022f + reach
            if (hint.button == "START") {
                // Start is drawn as its own mark: three lines in a ring.
                paint.style = Paint.Style.STROKE; paint.strokeWidth = density; paint.color = ink()
                canvas.drawCircle(x, cy, reach * 1.15f, paint)
                for (i in -1..1) canvas.drawLine(x - reach * 0.55f, cy + i * reach * 0.42f, x + reach * 0.55f, cy + i * reach * 0.42f, paint)
                paint.style = Paint.Style.FILL
                x -= reach + h * 0.045f
                continue
            }
            // Four dots laid out as the face buttons are; the filled one is the button to press.
            val places = listOf("Y" to (0f to -1f), "B" to (1f to 0f), "A" to (0f to 1f), "X" to (-1f to 0f))
            val face = hint.button.removePrefix("SELECT+")
            for ((name, place) in places) {
                val cx = x + place.first * reach; val dy = cy + place.second * reach
                if (name == face) { paint.style = Paint.Style.FILL; paint.color = ink() }
                else { paint.style = Paint.Style.STROKE; paint.strokeWidth = density; paint.color = ink(200) }
                canvas.drawCircle(cx, dy, dot, paint)
            }
            paint.style = Paint.Style.FILL
            if (face != hint.button) {
                // Held with Select: a plus, then Select's own mark, two overlapping windows in a ring.
                x -= reach + h * 0.026f
                text.textAlign = Paint.Align.CENTER
                canvas.drawText("+", x, cy - (text.ascent() + text.descent()) / 2f, text)
                text.textAlign = Paint.Align.LEFT
                x -= h * 0.02f + reach * 1.15f
                paint.style = Paint.Style.STROKE; paint.strokeWidth = density; paint.color = ink()
                canvas.drawCircle(x, cy, reach * 1.15f, paint)
                canvas.drawRect(x - reach * 0.55f, cy - reach * 0.45f, x + reach * 0.15f, cy + reach * 0.15f, paint)
                canvas.drawRect(x - reach * 0.15f, cy - reach * 0.15f, x + reach * 0.55f, cy + reach * 0.45f, paint)
                paint.style = Paint.Style.FILL
                x -= reach * 0.15f
            }
            x -= reach + h * 0.045f
        }
    }
}

/** The glow look's backdrop for a full-screen menu: the theme's colour with soft blooms of its accent. */
internal class GlowBackdrop(private val theme: OrbitThemes.Theme) : android.graphics.drawable.Drawable() {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    override fun draw(canvas: Canvas) {
        val b = bounds
        GlowStyle.drawBase(canvas, paint, theme, b.width().toFloat(), b.top.toFloat(), b.bottom.toFloat())
    }
    override fun setAlpha(alpha: Int) = Unit
    override fun setColorFilter(filter: android.graphics.ColorFilter?) = Unit
    @Deprecated("Deprecated in Java") override fun getOpacity() = android.graphics.PixelFormat.OPAQUE
}

/** The glow look's glass strip of button hints, for screens built from views. */
internal class GlowFooterView(context: android.content.Context, private val hints: List<DeckStyle.Hint>) : android.view.View(context) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val text = TextPaint(Paint.ANTI_ALIAS_FLAG)
    override fun onDraw(canvas: Canvas) {
        // Drawn as the bottom of a whole screen this tall, so it matches the drawn screens exactly.
        val full = height / GlowStyle.FOOTER
        canvas.save()
        canvas.translate(0f, height - full)
        GlowStyle.drawFooter(canvas, width.toFloat(), full, paint, text, hints, resources.displayMetrics.density)
        canvas.restore()
    }
}

/**
 * The glass panel beside a page of settings in the glow look. It shows the focused setting large: its name, what it
 * does, and what it is set to. Choosing a setting that has its own options opens them here, under its name, as
 * Winhanced does, while the list stays beside it.
 */
internal class GlowDetailPanel(context: android.content.Context) : android.widget.LinearLayout(context) {
    /** Left moves about inside the panel but never out of it to the list: that is B's job alone. */
    override fun focusSearch(focused: android.view.View?, direction: Int): android.view.View? {
        val next = super.focusSearch(focused, direction)
        if (direction != FOCUS_LEFT || focused == null || next == null) return next
        return if (generateSequence(next.parent) { it.parent }.any { it === this }) next else focused
    }

    /**
     * Opens the page the panel is only previewing, as A on its row in the list does. A touch on a preview runs it
     * first and then lands on the opened page, whose options stand where the preview showed them.
     */
    var preview: (() -> Unit)? = null
    private var waitingTouches: ArrayList<android.view.MotionEvent>? = null
    private val touchSlop = android.view.ViewConfiguration.get(context).scaledTouchSlop
    private var tapping = false
    private var tapX = 0f
    private var tapY = 0f
    /** What a tap on the setting's value or picture does: the same as pressing its row. */
    private var press: (() -> Unit)? = null

    override fun dispatchTouchEvent(event: android.view.MotionEvent): Boolean {
        waitingTouches?.let { it += android.view.MotionEvent.obtain(event); return true }
        // A page on its way out is only there to look at.
        if (held) return true
        when (event.actionMasked) {
            android.view.MotionEvent.ACTION_DOWN -> {
                preview?.let { open ->
                    preview = null
                    waitingTouches = arrayListOf(android.view.MotionEvent.obtain(event))
                    open()
                    // The opened page is laid out and has taken the selection within two frames.
                    postOnAnimation { postOnAnimation { post(::passTouchesOn) } }
                    return true
                }
                tapping = true; tapX = event.x; tapY = event.y
            }
            android.view.MotionEvent.ACTION_MOVE ->
                if (kotlin.math.abs(event.x - tapX) > touchSlop || kotlin.math.abs(event.y - tapY) > touchSlop) tapping = false
            android.view.MotionEvent.ACTION_POINTER_DOWN, android.view.MotionEvent.ACTION_CANCEL -> tapping = false
            // Android spends the first tap on a row only selecting it; selected already, it is pressed by that tap.
            android.view.MotionEvent.ACTION_UP -> if (tapping) touched(this, event.x, event.y)?.let { if (!it.isFocused) it.requestFocus() }
        }
        return super.dispatchTouchEvent(event)
    }

    private fun passTouchesOn() {
        val touches = waitingTouches ?: return
        waitingTouches = null
        for (touch in touches) {
            if (isAttachedToWindow) dispatchTouchEvent(touch)
            touch.recycle()
        }
    }

    /** The innermost option under a point of [group]. */
    private fun touched(group: android.view.ViewGroup, x: Float, y: Float): android.view.View? {
        for (i in group.childCount - 1 downTo 0) {
            val child = group.getChildAt(i)
            val inX = x + group.scrollX - child.left; val inY = y + group.scrollY - child.top
            if (child.visibility != VISIBLE || inX < 0 || inY < 0 || inX >= child.width || inY >= child.height) continue
            (child as? android.view.ViewGroup)?.let { touched(it, inX, inY) }?.let { return it }
            if (child.isEnabled && child.isClickable && child.isFocusableInTouchMode) return child
        }
        return null
    }

    private val density = resources.displayMetrics.density
    private val title = android.widget.TextView(context).apply {
        textSize = 30f; setTextColor(GlowStyle.ink()); typeface = GlowStyle.MEDIUM
    }
    private val body = android.widget.TextView(context).apply {
        textSize = 15f; setTextColor(GlowStyle.ink(210)); setLineSpacing(0f, 1.25f)
    }
    private val value = android.widget.TextView(context).apply {
        textSize = 15f; setTextColor(GlowStyle.ink()); gravity = android.view.Gravity.CENTER
        background = android.graphics.drawable.GradientDrawable().apply {
            setColor(Color.argb(30, 255, 255, 255)); cornerRadius = 9 * density
            setStroke(density.toInt().coerceAtLeast(1), Color.argb(70, 255, 255, 255))
        }
        setPadding((14 * density).toInt(), (9 * density).toInt(), (14 * density).toInt(), (9 * density).toInt())
    }

    /** A setting's picture, between its name and what it does (the Home layouts). */
    private val mediaHost = android.widget.FrameLayout(context)
    private var mediaOwner: java.lang.ref.WeakReference<android.view.View>? = null

    /** Where a setting's own options open, under its name. */
    private val nestedHost = android.widget.FrameLayout(context)
    /** A scrolling column for options built as rows. */
    val nestedScroll = android.widget.ScrollView(context).apply { defaultFocusHighlightEnabled = false; isVerticalScrollBarEnabled = false }
    private val nestedRows = android.widget.LinearLayout(context).apply { orientation = VERTICAL }
    init { nestedScroll.addView(nestedRows, android.widget.FrameLayout.LayoutParams(-1, -2)) }

    init {
        orientation = VERTICAL
        val pad = (24 * density).toInt()
        setPadding(pad, (30 * density).toInt(), pad, pad)
        background = android.graphics.drawable.GradientDrawable().apply {
            setColor(Color.argb(40, 255, 255, 255)); cornerRadius = 14 * density
            setStroke(density.toInt().coerceAtLeast(1), Color.argb(56, 255, 255, 255))
        }
        for (part in listOf(value, mediaHost)) { part.setOnClickListener { press?.invoke() }; part.isFocusable = false }
        addView(title, LayoutParams(-1, -2))
        addView(mediaHost, LayoutParams(-1, -2).apply { topMargin = (14 * density).toInt() })
        mediaHost.visibility = GONE
        addView(body, LayoutParams(-1, -2).apply { topMargin = (16 * density).toInt() })
        addView(value, LayoutParams(-1, -2).apply { topMargin = (22 * density).toInt() })
        value.visibility = GONE
        addView(nestedHost, LayoutParams(-1, 0, 1f).apply { topMargin = (18 * density).toInt() })
        nestedHost.visibility = GONE
    }

    /** Whether a setting's options are open here; the panel then keeps its name rather than following focus. */
    val nested get() = nestedHost.visibility == VISIBLE && !held

    /** Set while a page that has been left stays on show until what replaces it is ready, so the panel never empties. */
    var held = false
        private set

    /** Whether it has shown nothing yet. */
    val blank get() = title.text.isEmpty()

    /** Lets go of a page left on show by [closeNested]. */
    private fun settle() {
        if (!held) return
        held = false
        nestedHost.descendantFocusability = FOCUS_BEFORE_DESCENDANTS
        nestedHost.visibility = GONE
        nestedHost.removeAllViews()
        nestedRows.removeAllViews()
    }

    /** Shows [owner]'s picture, if it has one, keeping the one already shown for it. */
    private fun showMedia(owner: android.view.View?) {
        val make = owner?.let { media[it] }
        if (make == null) {
            if (mediaHost.childCount > 0) mediaHost.removeAllViews()
            mediaHost.visibility = GONE
            mediaOwner = null
            return
        }
        if (mediaOwner?.get() === owner && mediaHost.childCount > 0) return
        mediaHost.removeAllViews()
        runCatching(make).onSuccess { mediaHost.addView(it, android.widget.FrameLayout.LayoutParams(-1, -2)) }
        mediaHost.visibility = if (mediaHost.childCount > 0) VISIBLE else GONE
        mediaOwner = java.lang.ref.WeakReference(owner)
    }

    private fun openNested(name: String?) {
        settle()
        preview = null
        showMedia(null)
        if (name != null) title.text = name
        value.visibility = GONE
        nestedHost.removeAllViews()
        nestedHost.visibility = VISIBLE
    }

    /** Opens an empty column of option rows under [name], for the caller to fill. */
    fun openRows(name: String): android.widget.LinearLayout {
        openNested(name)
        nestedRows.removeAllViews()
        nestedRows.isFocusableInTouchMode = false; nestedRows.isFocusable = false
        nestedScroll.scrollTo(0, 0)
        nestedHost.addView(nestedScroll, android.widget.FrameLayout.LayoutParams(-1, -1))
        return nestedRows
    }

    /** Opens a page of its own, such as a list or gallery, under [name] (or the name already shown). */
    fun openView(name: String?, view: android.view.View) {
        openNested(name)
        (view.parent as? android.view.ViewGroup)?.removeView(view)
        nestedHost.addView(view, android.widget.FrameLayout.LayoutParams(-1, -1))
    }

    /**
     * Closes the options, leaving the panel to explain the focused setting again. With [keepShown] they stay in sight,
     * out of reach, until the panel is next given something to show; closing again without it clears them.
     */
    fun closeNested(keepShown: Boolean = false) {
        preview = null
        if (keepShown) {
            if (nested) { held = true; nestedHost.descendantFocusability = FOCUS_BLOCK_DESCENDANTS }
            return
        }
        settle()
        if (!nested) return
        nestedHost.visibility = GONE
        nestedHost.removeAllViews()
        nestedRows.removeAllViews()
    }

    /** Shows a row described directly, for lists that are not built from settings rows (the emulators). */
    fun showText(name: String, about: String, state: String = "", pressed: (() -> Unit)? = null) {
        if (nested) return
        settle()
        press = pressed
        showMedia(null)
        title.text = name
        body.text = about
        body.visibility = if (about.isBlank()) GONE else VISIBLE
        value.text = state
        value.visibility = if (state.isBlank()) GONE else VISIBLE
    }

    /**
     * Follows the selection. A row that opens a page is left to show itself together with its page a moment later;
     * naming it here first made the panel flash empty before the page appeared.
     */
    fun follow(focused: android.view.View?) {
        if (focused != null && pages.containsKey(focused)) return
        show(focused)
    }

    /** Shows the setting that [focused] is, or is inside; anything else leaves the panel as it was. */
    fun show(focused: android.view.View?) {
        if (nested) return
        var view: android.view.View? = focused
        repeat(3) {
            val group = view as? android.view.ViewGroup
            val label = group?.let { g -> (0 until g.childCount).map(g::getChildAt).filterIsInstance<DeckRowLabel>().firstOrNull() }
            if (group != null && label != null) {
                settle()
                val row = java.lang.ref.WeakReference(group)
                press = { row.get()?.takeIf { it.isAttachedToWindow }?.performClick() }
                val parts = label.text.toString().split("  \u00b7  ", limit = 2)
                title.text = parts[0]
                showMedia(group)
                val about = (0 until group.childCount).map(group::getChildAt)
                    .filterIsInstance<android.widget.TextView>().firstOrNull { it !== label }?.text?.toString().orEmpty()
                body.text = about
                body.visibility = if (about.isBlank()) GONE else VISIBLE
                value.text = parts.getOrNull(1).orEmpty().removePrefix("› ")
                // A row with a picture names its choice under it.
                value.visibility = if (parts.size > 1 && parts[1].isNotBlank() && mediaHost.visibility != VISIBLE) VISIBLE else GONE
                return
            }
            view = view?.parent as? android.view.View
        }
    }

    companion object {
        /** Pictures for particular rows, made when the row is selected. */
        val media = java.util.WeakHashMap<android.view.View, () -> android.view.View>()
        /** Rows that open a page, which draw it in the panel themselves when they are selected. */
        val pages = java.util.WeakHashMap<android.view.View, Boolean>()
        /** The panel somewhere under [root], if the page has one. */
        fun find(root: android.view.View): GlowDetailPanel? {
            if (root is GlowDetailPanel) return root
            val group = root as? android.view.ViewGroup ?: return null
            for (i in 0 until group.childCount) find(group.getChildAt(i))?.let { return it }
            return null
        }
        /** Whether a page is a list of settings rows, which the panel can explain. */
        fun suits(view: android.view.View): Boolean = when {
            view is DeckRowLabel || view.tag == DESCRIBED -> true
            else -> (view as? android.view.ViewGroup)?.let { group -> (0 until group.childCount).any { suits(group.getChildAt(it)) } } == true
        }
        /** The tag of a list whose rows describe themselves to the panel through [showText]. */
        const val DESCRIBED = "glowDescribedRows"
        /** The tag of a whole page of settings, which always fills the window rather than opening in the panel. */
        const val SETTINGS_PAGE = "glowSettingsPage"
    }
}
