package au.orbit.frontend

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
        bloom(w * 0.22f, top + h * 0.2f, h * 0.7f, theme.accent, 70)
        bloom(w * 0.78f, top + h * 0.62f, h * 0.6f, theme.surface, 150)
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
    fun drawTabs(canvas: Canvas, paint: Paint, text: TextPaint, labels: List<String>, current: Int, left: Float, cy: Float, h: Float, accent: Int): List<RectF> {
        val space = h * 0.047f
        val bounds = ArrayList<RectF>(labels.size)
        var x = left
        text.textSize = h * 0.027f
        text.letterSpacing = 0f
        text.textAlign = Paint.Align.LEFT
        labels.forEachIndexed { index, label ->
            val lit = index == current
            text.typeface = if (lit) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
            text.color = if (lit) Color.WHITE else Color.argb(205, 255, 255, 255)
            val width = text.measureText(label)
            canvas.drawText(label, x, cy - (text.ascent() + text.descent()) / 2f, text)
            if (lit) {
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
        val cx = card.right - r - h * 0.009f; val cy = card.bottom - r - h * 0.009f
        paint.shader = null; paint.style = Paint.Style.FILL
        paint.color = Color.argb(215, 20, 24, 34)
        canvas.drawCircle(cx, cy, r, paint)
        text.typeface = Typeface.DEFAULT_BOLD
        text.textSize = r * (if (label.length > 2) 0.72f else 0.9f)
        text.letterSpacing = 0f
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
        paint.color = Color.argb(70, 0, 0, 0)
        canvas.drawRect(0f, top, w, h, paint)
        paint.color = Color.argb(30, 255, 255, 255)
        canvas.drawRect(0f, top, w, top + density, paint)
        val cy = top + (h - top) / 2f
        text.typeface = Typeface.DEFAULT
        text.textSize = h * 0.021f
        text.letterSpacing = 0f
        text.color = Color.WHITE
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
                paint.style = Paint.Style.STROKE; paint.strokeWidth = density; paint.color = Color.WHITE
                canvas.drawCircle(x, cy, reach * 1.15f, paint)
                for (i in -1..1) canvas.drawLine(x - reach * 0.55f, cy + i * reach * 0.42f, x + reach * 0.55f, cy + i * reach * 0.42f, paint)
                paint.style = Paint.Style.FILL
                x -= reach + h * 0.045f
                continue
            }
            // Four dots laid out as the face buttons are; the filled one is the button to press.
            val places = listOf("Y" to (0f to -1f), "B" to (1f to 0f), "A" to (0f to 1f), "X" to (-1f to 0f))
            for ((name, place) in places) {
                val cx = x + place.first * reach; val dy = cy + place.second * reach
                if (name == hint.button) { paint.style = Paint.Style.FILL; paint.color = Color.WHITE }
                else { paint.style = Paint.Style.STROKE; paint.strokeWidth = density; paint.color = Color.argb(200, 255, 255, 255) }
                canvas.drawCircle(cx, dy, dot, paint)
            }
            paint.style = Paint.Style.FILL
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
 * The glass panel beside a page of settings in the glow look. It shows the focused setting large:
 * its name, what it does, and what it is set to.
 */
internal class GlowDetailPanel(context: android.content.Context) : android.widget.LinearLayout(context) {
    private val density = resources.displayMetrics.density
    private val title = android.widget.TextView(context).apply {
        textSize = 30f; setTextColor(Color.WHITE); typeface = GlowStyle.MEDIUM
    }
    private val body = android.widget.TextView(context).apply {
        textSize = 15f; setTextColor(Color.argb(210, 255, 255, 255)); setLineSpacing(0f, 1.25f)
    }
    private val value = android.widget.TextView(context).apply {
        textSize = 15f; setTextColor(Color.WHITE); gravity = android.view.Gravity.CENTER
        background = android.graphics.drawable.GradientDrawable().apply {
            setColor(Color.argb(30, 255, 255, 255)); cornerRadius = 9 * density
            setStroke(density.toInt().coerceAtLeast(1), Color.argb(70, 255, 255, 255))
        }
        setPadding((14 * density).toInt(), (9 * density).toInt(), (14 * density).toInt(), (9 * density).toInt())
    }

    init {
        orientation = VERTICAL
        val pad = (24 * density).toInt()
        setPadding(pad, (30 * density).toInt(), pad, pad)
        background = android.graphics.drawable.GradientDrawable().apply {
            setColor(Color.argb(40, 255, 255, 255)); cornerRadius = 14 * density
            setStroke(density.toInt().coerceAtLeast(1), Color.argb(56, 255, 255, 255))
        }
        addView(title, LayoutParams(-1, -2))
        addView(body, LayoutParams(-1, -2).apply { topMargin = (16 * density).toInt() })
        addView(value, LayoutParams(-1, -2).apply { topMargin = (22 * density).toInt() })
        value.visibility = GONE
    }

    /** Shows the setting that [focused] is, or is inside; anything else leaves the panel as it was. */
    fun show(focused: android.view.View?) {
        var view: android.view.View? = focused
        repeat(3) {
            val group = view as? android.view.ViewGroup
            val label = group?.let { g -> (0 until g.childCount).map(g::getChildAt).filterIsInstance<DeckRowLabel>().firstOrNull() }
            if (group != null && label != null) {
                val parts = label.text.toString().split("  \u00b7  ", limit = 2)
                title.text = parts[0]
                val about = (0 until group.childCount).map(group::getChildAt)
                    .filterIsInstance<android.widget.TextView>().firstOrNull { it !== label }?.text?.toString().orEmpty()
                body.text = about
                body.visibility = if (about.isBlank()) GONE else VISIBLE
                value.text = parts.getOrNull(1).orEmpty()
                value.visibility = if (parts.size > 1 && parts[1].isNotBlank()) VISIBLE else GONE
                return
            }
            view = view?.parent as? android.view.View
        }
    }

    companion object {
        /** Whether a page is a list of settings rows, which the panel can explain. */
        fun suits(view: android.view.View): Boolean = when (view) {
            is DeckRowLabel -> true
            is android.view.ViewGroup -> (0 until view.childCount).any { suits(view.getChildAt(it)) }
            else -> false
        }
    }
}
