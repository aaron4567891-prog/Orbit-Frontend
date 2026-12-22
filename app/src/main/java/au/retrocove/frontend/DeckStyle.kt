package au.retrocove.frontend

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.os.BatteryManager
import android.text.TextPaint

/**
 * The colours and the shared bars of the console look a theme turns on with `"style": "steam"`: a black bar
 * along the bottom with what the buttons do, and the time and battery in the top-right corner.
 */
internal object DeckStyle {
    const val STYLE = "steam"
    /** A second console look: full-colour art, rounded covers that glow in the theme's accent, floating game pages. */
    const val GLOW = "glow"

    private val glowNow get() = runCatching { OrbitThemes.current().style == GLOW }.getOrDefault(false)
    private val themeAccent get() = runCatching { OrbitThemes.current().accent }.getOrDefault(Color.rgb(26, 159, 255))

    /** Side panels and menus. */
    val PANEL get() = if (glowNow) Color.rgb(20, 15, 17) else Color.rgb(13, 20, 28)
    /** The highlighted row in a panel, and lines between rows. */
    val ROW get() = if (glowNow) Color.rgb(46, 37, 41) else Color.rgb(35, 38, 47)
    val ACCENT get() = if (glowNow) themeAccent else Color.rgb(26, 159, 255)
    val PLAY get() = if (glowNow) themeAccent else Color.rgb(89, 191, 64)
    /** The page under a game's banner, from its top to its bottom. */
    val PAGE_TOP get() = if (glowNow) Color.rgb(38, 22, 27) else Color.rgb(32, 37, 43)
    val PAGE_BOTTOM get() = if (glowNow) Color.rgb(20, 12, 15) else Color.rgb(22, 26, 32)
    /** The library behind its covers, from its top to its bottom. */
    val LIBRARY_TOP get() = if (glowNow) Color.rgb(52, 22, 30) else Color.rgb(42, 50, 62)
    val LIBRARY_BOTTOM get() = if (glowNow) Color.rgb(14, 9, 11) else Color.rgb(20, 25, 31)
    val PILL = Color.rgb(73, 77, 88)
    val BUTTON = Color.rgb(46, 50, 61)
    val MUTED = Color.rgb(137, 143, 155)
    val TRACK = Color.rgb(21, 22, 26)

    fun active(theme: OrbitThemes.Theme?) = theme?.style == STYLE || theme?.style == GLOW
    fun glow(theme: OrbitThemes.Theme?) = theme?.style == GLOW

    /** The share of the height the bottom bar takes. */
    const val FOOTER = 0.05f

    fun buttonColor(button: String) = when (button) {
        "A" -> Color.rgb(98, 191, 59)
        "B" -> Color.rgb(226, 62, 58)
        "X" -> Color.rgb(46, 124, 222)
        "Y" -> Color.rgb(231, 182, 47)
        else -> Color.rgb(200, 204, 210)
    }

    data class Hint(val button: String, val label: String)

    private val rect = RectF()

    /** The black bar along the bottom: START MENU on the left, the buttons' hints on the right. */
    fun drawFooter(canvas: Canvas, w: Float, h: Float, paint: Paint, text: TextPaint, hints: List<Hint>, menu: Boolean = true, bar: Boolean = true) {
        val top = h * (1f - FOOTER)
        paint.shader = null
        paint.style = Paint.Style.FILL
        paint.color = Color.BLACK
        if (bar) canvas.drawRect(0f, top, w, h, paint)
        val cy = (top + h) / 2f
        val margin = w * 0.028f
        val size = h * 0.0185f
        text.typeface = Typeface.DEFAULT_BOLD
        text.textSize = size
        text.letterSpacing = 0.03f
        text.clearShadowLayer()
        val baseline = cy - (text.ascent() + text.descent()) / 2f
        if (menu) {
            // A white pill naming the button, as the console names its own.
            text.textSize = size * 0.8f
            val label = "START"
            val pillW = text.measureText(label) + h * 0.018f
            val pillH = h * 0.026f
            rect.set(margin, cy - pillH / 2f, margin + pillW, cy + pillH / 2f)
            paint.color = Color.WHITE
            canvas.drawRoundRect(rect, pillH / 2f, pillH / 2f, paint)
            text.color = Color.BLACK
            text.textAlign = Paint.Align.CENTER
            canvas.drawText(label, rect.centerX(), cy - (text.ascent() + text.descent()) / 2f, text)
            text.textSize = size
            text.color = Color.WHITE
            text.textAlign = Paint.Align.LEFT
            canvas.drawText("MENU", rect.right + h * 0.012f, baseline, text)
        }
        val badge = h * 0.03f
        var x = w - margin
        for (hint in hints.reversed()) {
            text.color = Color.WHITE
            text.textAlign = Paint.Align.RIGHT
            text.textSize = size
            canvas.drawText(hint.label, x, baseline, text)
            x -= text.measureText(hint.label) + h * 0.011f
            paint.color = buttonColor(hint.button)
            canvas.drawCircle(x - badge / 2f, cy, badge / 2f, paint)
            text.color = Color.WHITE
            text.textAlign = Paint.Align.CENTER
            text.textSize = size * 0.95f
            canvas.drawText(hint.button, x - badge / 2f, cy - (text.ascent() + text.descent()) / 2f, text)
            x -= badge + h * 0.03f
        }
        text.letterSpacing = 0f
        text.textAlign = Paint.Align.LEFT
    }

    /** The battery and time in the top-right corner; [top] is where the screen starts above the view. */
    fun drawStatus(context: Context, canvas: Canvas, w: Float, h: Float, paint: Paint, text: TextPaint, battery: Int, density: Float, top: Float = 0f, pill: Boolean = false) {
        val cy = top + h * if (pill) 0.074f else 0.03f
        text.typeface = Typeface.DEFAULT_BOLD
        text.textSize = h * 0.024f
        if (pill) { drawStatusPill(context, canvas, w, h, paint, text, battery, density, cy); return }
        text.color = Color.WHITE
        text.textAlign = Paint.Align.RIGHT
        text.letterSpacing = 0f
        text.setShadowLayer(3f * density, 0f, density, Color.argb(140, 0, 0, 0))
        val time = android.text.format.DateFormat.getTimeFormat(context).format(java.util.Date())
        var x = w - w * 0.028f
        canvas.drawText(time, x, cy - (text.ascent() + text.descent()) / 2f, text)
        text.clearShadowLayer()
        text.textAlign = Paint.Align.LEFT
        x -= text.measureText(time) + h * 0.022f
        if (battery >= 0) {
            val bw = h * 0.036f; val bh = h * 0.019f
            rect.set(x - bw, cy - bh / 2f, x, cy + bh / 2f)
            paint.shader = null
            paint.style = Paint.Style.STROKE; paint.strokeWidth = 1.4f * density
            paint.color = Color.WHITE
            canvas.drawRoundRect(rect, bh * 0.2f, bh * 0.2f, paint)
            paint.style = Paint.Style.FILL
            canvas.drawRect(rect.right, cy - bh * 0.22f, rect.right + bh * 0.15f, cy + bh * 0.22f, paint)
            val inset = paint.strokeWidth + density
            rect.inset(inset, inset)
            rect.right = rect.left + rect.width() * (battery / 100f).coerceIn(0.05f, 1f)
            paint.color = if (battery <= 15) Color.rgb(230, 72, 60) else Color.rgb(98, 191, 59)
            canvas.drawRect(rect, paint)
        }
    }

    private val pillIcons by lazy {
        listOf(
            "M3,9v6h4l5,5L12,4L7,9L3,9zM16.5,12c0,-1.77 -1.02,-3.29 -2.5,-4.03v8.05c1.48,-0.73 2.5,-2.25 2.5,-4.02zM14,3.23v2.06c2.89,0.86 5,3.54 5,6.71s-2.11,5.85 -5,6.71v2.06c4.01,-0.91 7,-4.49 7,-8.77s-2.99,-7.86 -7,-8.77z",
            "M17.71,7.71L12,2h-1v7.59L6.41,5 5,6.41 10.59,12 5,17.59 6.41,19 11,14.41L11,22h1l5.71,-5.71 -4.3,-4.29 4.3,-4.29zM13,5.83l1.88,1.88L13,9.59L13,5.83zM14.88,16.29L13,18.17v-3.76l1.88,1.88z",
            "M1,9l2,2c4.97,-4.97 13.03,-4.97 18,0l2,-2C16.93,2.93 7.08,2.93 1,9zM9,17l3,3 3,-3c-1.65,-1.66 -4.34,-1.66 -6,0zM5,13l2,2c2.76,-2.76 7.24,-2.76 10,0l2,-2C15.14,9.14 8.87,9.14 5,13z"
        ).mapNotNull { runCatching { androidx.core.graphics.PathParser.createPathFromPathData(it) }.getOrNull() }
    }

    /** Where the status pill last drew its search button, for taps. */
    val searchBounds = RectF()
    private val marks = booleanArrayOf(true, false, false)
    private var marksAt = 0L

    /** Whether sound, Bluetooth and Wi-Fi are on, read at most every few seconds. */
    private fun readMarks(context: Context): BooleanArray {
        val now = android.os.SystemClock.uptimeMillis()
        if (marksAt != 0L && now - marksAt < 4000L) return marks
        marksAt = now
        marks[0] = runCatching {
            (context.getSystemService(Context.AUDIO_SERVICE) as android.media.AudioManager).getStreamVolume(android.media.AudioManager.STREAM_MUSIC) > 0
        }.getOrDefault(true)
        marks[1] = runCatching {
            (context.getSystemService(Context.BLUETOOTH_SERVICE) as android.bluetooth.BluetoothManager).adapter?.isEnabled == true
        }.getOrDefault(false)
        marks[2] = runCatching {
            val manager = context.getSystemService(Context.CONNECTIVITY_SERVICE) as android.net.ConnectivityManager
            manager.getNetworkCapabilities(manager.activeNetwork)?.hasTransport(android.net.NetworkCapabilities.TRANSPORT_WIFI) == true
        }.getOrDefault(false)
        return marks
    }

    /** The glow look's status: a glass pill holding sound, Bluetooth and Wi-Fi marks (dim when off), the battery with its level, and the time. */
    private fun drawStatusPill(context: Context, canvas: Canvas, w: Float, h: Float, paint: Paint, text: TextPaint, battery: Int, density: Float, cy: Float) {
        text.typeface = Typeface.DEFAULT
        text.textSize = h * 0.02f
        text.letterSpacing = 0f
        text.clearShadowLayer()
        val on = readMarks(context)
        val time = android.text.format.DateFormat.getTimeFormat(context).format(java.util.Date())
        val level = if (battery >= 0) "$battery%" else ""
        val icon = h * 0.024f; val space = h * 0.026f
        val bw = h * 0.03f; val bh = h * 0.016f
        val batteryWidth = if (battery >= 0) bw + h * 0.01f + text.measureText(level) + space else 0f
        val content = (pillIcons.size + 1) * (icon + space) + space * 0.8f + batteryWidth + text.measureText(time)
        val padX = h * 0.03f; val half = h * 0.034f
        val right = w - w * 0.018f
        rect.set(right - content - padX * 2, cy - half, right, cy + half)
        paint.shader = null; paint.style = Paint.Style.FILL
        paint.color = if (GlowStyle.light) Color.argb(120, 255, 255, 255) else Color.argb(115, 60, 45, 40)
        canvas.drawRoundRect(rect, half, half, paint)
        paint.style = Paint.Style.STROKE; paint.strokeWidth = density
        paint.color = Color.argb(80, 255, 255, 255)
        canvas.drawRoundRect(rect, half, half, paint)
        paint.style = Paint.Style.FILL
        paint.color = GlowStyle.ink()
        var x = rect.left + padX
        // Search first: a magnifying glass, tappable, then a fine divider.
        searchBounds.set(rect.left, rect.top, x + icon + space * 0.5f, rect.bottom)
        paint.style = Paint.Style.STROKE; paint.strokeWidth = 1.5f * density; paint.color = GlowStyle.ink()
        val lens = icon * 0.3f
        canvas.drawCircle(x + icon * 0.42f, cy - icon * 0.08f, lens, paint)
        canvas.drawLine(x + icon * 0.42f + lens * 0.72f, cy - icon * 0.08f + lens * 0.72f, x + icon * 0.9f, cy + icon * 0.42f, paint)
        paint.style = Paint.Style.FILL
        x += icon + space
        paint.color = GlowStyle.ink(90)
        canvas.drawRect(x - space * 0.5f, cy - half * 0.5f, x - space * 0.5f + density, cy + half * 0.5f, paint)
        x += space * 0.4f
        for ((index, path) in pillIcons.withIndex()) {
            paint.color = if (on.getOrElse(index) { true }) GlowStyle.ink() else GlowStyle.ink(80)
            canvas.save()
            canvas.translate(x, cy - icon / 2f)
            canvas.scale(icon / 24f, icon / 24f)
            canvas.drawPath(path, paint)
            canvas.restore()
            x += icon + space
        }
        // A fine divider between the marks and the battery.
        paint.color = GlowStyle.ink(90)
        canvas.drawRect(x - space * 0.5f, cy - half * 0.5f, x - space * 0.5f + density, cy + half * 0.5f, paint)
        x += space * 0.4f
        val baseline = cy - (text.ascent() + text.descent()) / 2f
        text.color = GlowStyle.ink()
        text.textAlign = Paint.Align.LEFT
        if (battery >= 0) {
            rect.set(x, cy - bh / 2f, x + bw, cy + bh / 2f)
            paint.style = Paint.Style.STROKE; paint.strokeWidth = 1.2f * density; paint.color = GlowStyle.ink()
            canvas.drawRoundRect(rect, bh * 0.2f, bh * 0.2f, paint)
            paint.style = Paint.Style.FILL
            canvas.drawRect(rect.right, cy - bh * 0.22f, rect.right + bh * 0.15f, cy + bh * 0.22f, paint)
            val inset = paint.strokeWidth + density * 0.6f
            rect.inset(inset, inset)
            rect.right = rect.left + rect.width() * (battery / 100f).coerceIn(0.05f, 1f)
            paint.color = if (battery <= 15) Color.rgb(230, 72, 60) else GlowStyle.ink()
            canvas.drawRect(rect, paint)
            x += bw + h * 0.01f
            canvas.drawText(level, x, baseline, text)
            x += text.measureText(level) + space
        }
        canvas.drawText(time, x, baseline, text)
    }

    /** A rounded pill with a label; a lit pill is filled. */
    fun drawPill(canvas: Canvas, paint: Paint, text: TextPaint, label: String, left: Float, cy: Float, h: Float, lit: Boolean, fill: Int = PILL): Float {
        text.typeface = Typeface.DEFAULT_BOLD
        text.textSize = h * 0.018f
        text.letterSpacing = 0.04f
        val pillH = h * 0.045f
        val width = text.measureText(label) + h * 0.05f
        rect.set(left, cy - pillH / 2f, left + width, cy + pillH / 2f)
        if (lit) {
            paint.shader = null
            paint.color = fill
            canvas.drawRoundRect(rect, pillH / 2f, pillH / 2f, paint)
        }
        text.color = if (lit) Color.WHITE else Color.argb(225, 230, 234, 240)
        text.textAlign = Paint.Align.CENTER
        canvas.drawText(label, rect.centerX(), cy - (text.ascent() + text.descent()) / 2f, text)
        text.textAlign = Paint.Align.LEFT
        text.letterSpacing = 0f
        return width
    }

    fun readBattery(context: Context): Int {
        val status = runCatching { context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED)) }.getOrNull() ?: return -1
        val level = status.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
        val scale = status.getIntExtra(BatteryManager.EXTRA_SCALE, -1)
        return if (level < 0 || scale <= 0) -1 else level * 100 / scale
    }

    fun withAlpha(color: Int, alpha: Int) = Color.argb(alpha, Color.red(color), Color.green(color), Color.blue(color))
}

/**
 * The colours Orbit's menus and settings are drawn in. They follow the console look when the theme turns it on:
 * a blue-grey page with each setting on its own panel, a sidebar with a blue glow on its chosen tab, and its
 * brighter blue.
 */
internal object OrbitPalette {
    private val deck get() = runCatching { DeckStyle.active(OrbitThemes.current()) }.getOrDefault(false)
    /** The focused control's outline or accent. */
    val highlight get() = if (deck) DeckStyle.ACCENT else Color.rgb(5, 97, 195)
    /** The fine outline of controls that are not focused; none in the console look. */
    val outline get() = if (deck) Color.TRANSPARENT else Color.rgb(38, 49, 65)
    /** Sidebars and floating panels. */
    val panel get() = if (deck) Color.rgb(37, 40, 48) else Color.rgb(19, 27, 39)
    /** Behind a full-screen menu. */
    val window get() = if (deck) Color.rgb(27, 30, 37) else Color.rgb(12, 17, 25)
    /** The chosen sidebar tab. */
    val chosen get() = if (deck) Color.rgb(59, 66, 76) else Color.rgb(28, 40, 58)
    val muted get() = if (deck) Color.rgb(160, 166, 176) else Color.rgb(148, 161, 180)
    /** Whether focused rows are shown filled rather than outlined. */
    val filledRows get() = deck
    /** A setting's panel, and the same panel focused, in the console look. */
    val row get() = Color.rgb(46, 50, 60)
    val rowFill get() = Color.rgb(84, 90, 101)
    /** The box a settings page's rows sit in; none in the console look. */
    val detail get() = if (deck) Color.TRANSPARENT else Color.rgb(17, 25, 37)

    /** Whether the glow look is on: frosted glass rows and panels over a soft backdrop. */
    val glass get() = runCatching { DeckStyle.glow(OrbitThemes.current()) }.getOrDefault(false)

    /** Paints a row as frosted glass; the focused one is brighter and outlined in the accent. */
    fun glassRow(background: android.graphics.drawable.GradientDrawable, focused: Boolean, density: Float) {
        background.setColor(Color.argb(if (focused) 66 else 34, 255, 255, 255))
        background.cornerRadius = 10 * density
        background.setStroke(((if (focused) 2 else 1) * density).toInt().coerceAtLeast(1),
            if (focused) DeckStyle.ACCENT else Color.argb(48, 255, 255, 255))
    }

    /** The console look's chosen sidebar tab: a blue glow from its left edge, fading out to the right. */
    fun sidebarGlow(focused: Boolean) = android.graphics.drawable.GradientDrawable(
        android.graphics.drawable.GradientDrawable.Orientation.LEFT_RIGHT,
        if (DeckStyle.glow(runCatching { OrbitThemes.current() }.getOrNull())) DeckStyle.ACCENT.let { a ->
            intArrayOf(DeckStyle.withAlpha(a, if (focused) 190 else 110), DeckStyle.withAlpha(a, if (focused) 70 else 40), DeckStyle.withAlpha(a, 0))
        } else if (focused) intArrayOf(Color.rgb(30, 80, 145), Color.rgb(48, 62, 84), Color.argb(0, 48, 62, 84))
        else intArrayOf(Color.rgb(38, 62, 96), Color.rgb(46, 54, 68), Color.argb(0, 46, 54, 68)))
}

/**
 * A settings row's "Title  ·  value" label in the console look: the title on the left and the value in a
 * drop-down box on the right, or a switch for On and Off. The value box turns light while its row has focus.
 */
internal class DeckRowLabel(context: Context) : android.widget.TextView(context) {
    private val density = resources.displayMetrics.density
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val box = RectF()
    private val arrow = android.graphics.Path()

    /** The glow look draws Winhanced's rows: the state on a second line, and a switch, a drop-down box or an arrow. */
    private val glass = OrbitPalette.glass

    init {
        isSingleLine = true
        minHeight = ((if (glass) 56 else 40) * density).toInt()
    }

    override fun onDraw(canvas: Canvas) {
        if (glass) { drawGlass(canvas); return }
        val label = text?.toString().orEmpty()
        val split = label.indexOf("  ·  ")
        val title = if (split >= 0) label.substring(0, split) else label
        val value = if (split >= 0) label.substring(split + 5) else null
        val text = paint
        val focused = (parent as? android.view.View)?.hasFocus() == true || hasFocus()
        val cy = height / 2f
        var right = width - paddingRight.toFloat()
        if (value != null) {
            val switch = when { value.equals("On", true) -> true; value.equals("Off", true) -> false; else -> null }
            if (switch != null) {
                val trackW = 46 * density; val trackH = 24 * density
                box.set(right - trackW, cy - trackH / 2f, right, cy + trackH / 2f)
                fill.color = if (switch) DeckStyle.ACCENT else Color.rgb(96, 102, 114)
                canvas.drawRoundRect(box, trackH / 2f, trackH / 2f, fill)
                fill.color = Color.WHITE
                canvas.drawCircle(if (switch) box.right - trackH / 2f else box.left + trackH / 2f, cy, trackH * 0.4f, fill)
                right = box.left - 16 * density
            } else {
                val size = text.textSize
                text.textSize = size * 0.95f
                val pad = 14 * density
                val boxW = (text.measureText(value) + pad * 2 + 22 * density).coerceIn(width * 0.3f, width * 0.5f)
                val boxH = minOf(height - 4 * density, 38 * density)
                box.set(right - boxW, cy - boxH / 2f, right, cy + boxH / 2f)
                fill.color = if (focused) Color.rgb(233, 235, 230) else Color.rgb(92, 98, 110)
                canvas.drawRoundRect(box, 2 * density, 2 * density, fill)
                // The drop-down mark at the box's right end.
                val ax = box.right - pad; val aw = 6 * density
                arrow.reset()
                arrow.moveTo(ax - aw * 2, cy - aw * 0.5f); arrow.lineTo(ax, cy - aw * 0.5f); arrow.lineTo(ax - aw, cy + aw * 0.6f); arrow.close()
                fill.color = if (focused) Color.rgb(30, 33, 40) else Color.WHITE
                canvas.drawPath(arrow, fill)
                text.color = if (focused) Color.rgb(30, 33, 40) else Color.WHITE
                val shown = android.text.TextUtils.ellipsize(value, text, box.width() - pad * 2 - aw * 3,
                    android.text.TextUtils.TruncateAt.END).toString()
                canvas.drawText(shown, box.left + pad, cy - (text.ascent() + text.descent()) / 2f, text)
                text.textSize = size
                right = box.left - 16 * density
            }
        }
        text.color = currentTextColor
        val shown = android.text.TextUtils.ellipsize(title, text, (right - paddingLeft).coerceAtLeast(0f),
            android.text.TextUtils.TruncateAt.END).toString()
        canvas.drawText(shown, paddingLeft.toFloat(), cy - (text.ascent() + text.descent()) / 2f, text)
    }

    /**
     * As Winhanced draws a setting: its name, and under it the state ("Enabled" in the accent, "Off", or the value);
     * on the right a switch for On and Off, a drop-down box for any other value, or a round arrow for a row that opens a page.
     */
    private fun drawGlass(canvas: Canvas) {
        val label = text?.toString().orEmpty()
        val split = label.indexOf("  ·  ")
        val title = if (split >= 0) label.substring(0, split) else label
        val raw = if (split >= 0) label.substring(split + 5).takeIf { it.isNotBlank() } else null
        // A value marked "› " belongs to a row that opens its own options: it shows under the name, with the round arrow.
        val opens = raw?.startsWith("› ") == true
        val value = if (opens) null else raw
        val text = paint
        val size = text.textSize
        val cy = height / 2f
        var right = width - paddingRight.toFloat()
        val switch = when { value.equals("On", true) -> true; value.equals("Off", true) -> false; else -> null }
        fill.style = Paint.Style.FILL
        when {
            switch != null -> {
                val trackW = 50 * density; val trackH = 26 * density
                box.set(right - trackW, cy - trackH / 2f, right, cy + trackH / 2f)
                if (switch) {
                    fill.color = DeckStyle.ACCENT
                    canvas.drawRoundRect(box, trackH / 2f, trackH / 2f, fill)
                } else {
                    fill.style = Paint.Style.STROKE; fill.strokeWidth = 1.5f * density
                    fill.color = GlowStyle.ink(210)
                    box.inset(fill.strokeWidth / 2f, fill.strokeWidth / 2f)
                    canvas.drawRoundRect(box, trackH / 2f, trackH / 2f, fill)
                    fill.style = Paint.Style.FILL
                }
                fill.color = if (switch) Color.WHITE else GlowStyle.ink()
                canvas.drawCircle(if (switch) box.right - trackH / 2f else box.left + trackH / 2f, cy, trackH * (if (switch) 0.36f else 0.3f), fill)
                right = box.left - 16 * density
            }
            // The one chosen from a list is ticked: it is not a menu to open.
            value == "Selected" -> {
                val r = 15 * density
                val cx = right - r; val a = r * 0.42f
                fill.color = DeckStyle.ACCENT
                canvas.drawCircle(cx, cy, r, fill)
                fill.style = Paint.Style.STROKE; fill.strokeWidth = 2f * density; fill.strokeCap = Paint.Cap.ROUND
                fill.color = Color.WHITE
                canvas.drawLine(cx - a, cy + a * 0.05f, cx - a * 0.25f, cy + a * 0.75f, fill)
                canvas.drawLine(cx - a * 0.25f, cy + a * 0.75f, cx + a, cy - a * 0.65f, fill)
                fill.style = Paint.Style.FILL; fill.strokeCap = Paint.Cap.BUTT
                right = cx - r - 16 * density
            }
            value != null -> {
                text.textSize = size * 0.88f
                val pad = 12 * density; val mark = 10 * density
                val boxW = (text.measureText(value) + pad * 2.6f + mark).coerceIn(width * 0.24f, width * 0.46f)
                val boxH = minOf(height - 12 * density, 34 * density)
                box.set(right - boxW, cy - boxH / 2f, right, cy + boxH / 2f)
                fill.color = if (GlowStyle.light) Color.argb(200, 255, 255, 255) else Color.argb(34, 255, 255, 255)
                canvas.drawRoundRect(box, 6 * density, 6 * density, fill)
                fill.style = Paint.Style.STROKE; fill.strokeWidth = density
                fill.color = if (GlowStyle.light) GlowStyle.ink(40) else Color.argb(70, 255, 255, 255)
                canvas.drawRoundRect(box, 6 * density, 6 * density, fill)
                // A small open chevron pointing down, as Winhanced's drop-downs have.
                fill.strokeWidth = 1.4f * density; fill.strokeCap = Paint.Cap.ROUND
                fill.color = GlowStyle.ink()
                val mx = box.right - pad - mark / 2f
                canvas.drawLine(mx - mark / 2f, cy - mark * 0.22f, mx, cy + mark * 0.26f, fill)
                canvas.drawLine(mx, cy + mark * 0.26f, mx + mark / 2f, cy - mark * 0.22f, fill)
                fill.style = Paint.Style.FILL; fill.strokeCap = Paint.Cap.BUTT
                text.color = GlowStyle.ink()
                val shown = android.text.TextUtils.ellipsize(value, text, box.width() - pad * 2.6f - mark,
                    android.text.TextUtils.TruncateAt.END).toString()
                canvas.drawText(shown, box.left + pad, cy - (text.ascent() + text.descent()) / 2f, text)
                text.textSize = size
                right = box.left - 16 * density
            }
            else -> {
                // A round arrow: this row opens a page or does something.
                val r = 15 * density
                val cx = right - r
                fill.style = Paint.Style.STROKE; fill.strokeWidth = 1.3f * density; fill.strokeCap = Paint.Cap.ROUND
                fill.color = GlowStyle.ink(200)
                canvas.drawCircle(cx, cy, r - fill.strokeWidth, fill)
                val a = r * 0.3f
                canvas.drawLine(cx - a * 0.45f, cy - a, cx + a * 0.55f, cy, fill)
                canvas.drawLine(cx + a * 0.55f, cy, cx - a * 0.45f, cy + a, fill)
                fill.style = Paint.Style.FILL; fill.strokeCap = Paint.Cap.BUTT
                right = cx - r - 16 * density
            }
        }
        val status = when (switch) { true -> "Enabled"; false -> "Off"; null -> if (opens) raw?.drop(2) else value }
        val room = (right - paddingLeft).coerceAtLeast(0f)
        text.color = currentTextColor
        val shownTitle = android.text.TextUtils.ellipsize(title, text, room, android.text.TextUtils.TruncateAt.END).toString()
        if (status == null) {
            canvas.drawText(shownTitle, paddingLeft.toFloat(), cy - (text.ascent() + text.descent()) / 2f, text)
            return
        }
        val gap = 2 * density
        val titleHeight = text.descent() - text.ascent()
        text.textSize = size * 0.76f
        val statusHeight = text.descent() - text.ascent()
        text.textSize = size
        val top = cy - (titleHeight + gap + statusHeight) / 2f
        canvas.drawText(shownTitle, paddingLeft.toFloat(), top - text.ascent(), text)
        text.textSize = size * 0.76f
        // As in Winhanced, a switched-on or chosen value is in the accent; a row that opens a page names its state plainly.
        text.color = if (switch == false || opens) GlowStyle.ink(if (opens) 185 else 170) else GlowStyle.accentInk()
        val shownStatus = android.text.TextUtils.ellipsize(status, text, room, android.text.TextUtils.TruncateAt.END).toString()
        canvas.drawText(shownStatus, paddingLeft.toFloat(), top + titleHeight + gap - text.ascent(), text)
        text.textSize = size
        text.color = currentTextColor
    }
}

/** The console look's black bar of button hints, for screens that are not drawn by hand. */
internal class DeckFooterView(context: Context, private val hints: List<DeckStyle.Hint>) : android.view.View(context) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val text = TextPaint(Paint.ANTI_ALIAS_FLAG)
    override fun onDraw(canvas: Canvas) {
        // The bar is drawn as the bottom of a whole screen this tall, so it matches the drawn screens exactly.
        val full = height / DeckStyle.FOOTER
        canvas.save()
        canvas.translate(0f, height - full)
        DeckStyle.drawFooter(canvas, width.toFloat(), full, paint, text, hints)
        canvas.restore()
    }
}

/** The small white icons the console look puts beside menu and settings sections. */
internal object DeckIcons {
    private val paths = mapOf(
        "Library" to "M4,8h4L8,4L4,4v4zM10,20h4v-4h-4v4zM4,20h4v-4L4,16v4zM4,14h4v-4L4,10v4zM10,14h4v-4h-4v4zM16,4v4h4L20,4h-4zM10,8h4L14,4h-4v4zM16,14h4v-4h-4v4zM16,20h4v-4h-4v4z",
        "Emulators" to "M21,6L3,6c-1.1,0 -2,0.9 -2,2v8c0,1.1 0.9,2 2,2h18c1.1,0 2,-0.9 2,-2L23,8c0,-1.1 -0.9,-2 -2,-2zM11,13L8,13v3L6,16v-3L3,13v-2h3L6,8h2v3h3v2zM15.5,15c-0.83,0 -1.5,-0.67 -1.5,-1.5s0.67,-1.5 1.5,-1.5 1.5,0.67 1.5,1.5 -0.67,1.5 -1.5,1.5zM19.5,12c-0.83,0 -1.5,-0.67 -1.5,-1.5S18.67,9 19.5,9s1.5,0.67 1.5,1.5 -0.67,1.5 -1.5,1.5z",
        "Appearance" to "M3,17v2h6v-2L3,17zM3,5v2h10L13,5L3,5zM13,21v-2h8v-2h-8v-2h-2v6h2zM7,9v2L3,11v2h4v2h2L9,9L7,9zM21,13v-2L11,11v2h10zM15,9h2L17,7h4L21,5h-4L17,3h-2v6z",
        "Artwork & media" to "M21,19V5c0,-1.1 -0.9,-2 -2,-2H5c-1.1,0 -2,0.9 -2,2v14c0,1.1 0.9,2 2,2h14c1.1,0 2,-0.9 2,-2zM8.5,13.5l2.5,3.01L14.5,12l4.5,6H5l3.5,-4.5z",
        "Scraping" to "M19,9h-4V3H9v6H5l7,7 7,-7zM5,18v2h14v-2H5z",
        "RetroAchievements" to "M19,5h-2V3H7v2H5c-1.1,0 -2,0.9 -2,2v1c0,2.55 1.92,4.63 4.39,4.94 0.63,1.5 1.98,2.63 3.61,2.96V19H7v2h10v-2h-4v-3.1c1.63,-0.33 2.98,-1.46 3.61,-2.96C19.08,12.63 21,10.55 21,8V7c0,-1.1 -0.9,-2 -2,-2zM5,8V7h2v3.82C5.84,10.4 5,9.3 5,8zM19,8c0,1.3 -0.84,2.4 -2,2.82V7h2v1z",
        "System" to "M19.14,12.94c0.04,-0.3 0.06,-0.61 0.06,-0.94c0,-0.32 -0.02,-0.64 -0.07,-0.94l2.03,-1.58c0.18,-0.14 0.23,-0.41 0.12,-0.61l-1.92,-3.32c-0.12,-0.22 -0.37,-0.29 -0.59,-0.22l-2.39,0.96c-0.5,-0.38 -1.03,-0.7 -1.62,-0.94L14.4,2.81c-0.04,-0.24 -0.24,-0.41 -0.48,-0.41h-3.84c-0.24,0 -0.43,0.17 -0.47,0.41L9.25,5.35C8.66,5.59 8.12,5.92 7.63,6.29L5.24,5.33c-0.22,-0.08 -0.47,0 -0.59,0.22L2.74,8.87C2.62,9.08 2.66,9.34 2.86,9.48l2.03,1.58C4.84,11.36 4.8,11.69 4.8,12s0.02,0.64 0.07,0.94l-2.03,1.58c-0.18,0.14 -0.23,0.41 -0.12,0.61l1.92,3.32c0.12,0.22 0.37,0.29 0.59,0.22l2.39,-0.96c0.5,0.38 1.03,0.7 1.62,0.94l0.36,2.54c0.05,0.24 0.24,0.41 0.48,0.41h3.84c0.24,0 0.44,-0.17 0.47,-0.41l0.36,-2.54c0.59,-0.24 1.13,-0.56 1.62,-0.94l2.39,0.96c0.22,0.08 0.47,0 0.59,-0.22l1.92,-3.32c0.12,-0.22 0.07,-0.47 -0.12,-0.61L19.14,12.94zM12,15.6c-1.98,0 -3.6,-1.62 -3.6,-3.6s1.62,-3.6 3.6,-3.6s3.6,1.62 3.6,3.6S13.98,15.6 12,15.6z"
    )

    /** The icon for a section, sized [size] pixels, or null when the section has none. */
    fun forLabel(label: String, size: Int): android.graphics.drawable.Drawable? {
        val path = runCatching { androidx.core.graphics.PathParser.createPathFromPathData(paths[label] ?: return null) }.getOrNull() ?: return null
        return object : android.graphics.drawable.Drawable() {
            private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE }
            override fun draw(canvas: Canvas) {
                canvas.save()
                canvas.translate(bounds.left.toFloat(), bounds.top.toFloat())
                canvas.scale(bounds.width() / 24f, bounds.height() / 24f)
                canvas.drawPath(path, paint)
                canvas.restore()
            }
            override fun setAlpha(alpha: Int) { paint.alpha = alpha }
            override fun setColorFilter(filter: android.graphics.ColorFilter?) { paint.colorFilter = filter }
            @Deprecated("Deprecated in Java") override fun getOpacity() = android.graphics.PixelFormat.TRANSLUCENT
            override fun getIntrinsicWidth() = size
            override fun getIntrinsicHeight() = size
        }.apply { setBounds(0, 0, size, size) }
    }
}
