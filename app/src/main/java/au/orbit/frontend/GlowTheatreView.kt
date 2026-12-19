package au.orbit.frontend

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.text.TextPaint
import android.text.TextUtils
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View

/**
 * The glow look's Theatre: film and television services as square glass tiles under the library's tab bar.
 * Each tile shows the app's own icon when it is installed, or the service's name drawn in its colour.
 */
internal class GlowTheatreView(
    context: Context,
    private val theme: OrbitThemes.Theme,
    private val apps: List<App>,
    /** The library's tabs, and which of them this is. */
    private val tabs: List<String>,
    private val currentTab: Int,
    private val close: () -> Unit,
    private val switchTab: (Int) -> Unit
) : View(context) {
    class App(val name: String, val icon: Drawable?, val color: Int, val open: () -> Unit)

    private var cursor = 0
    private val density = resources.displayMetrics.density
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val text = TextPaint(Paint.ANTI_ALIAS_FLAG)
    private val card = RectF()
    private val mark = Path()

    init {
        isFocusable = true
        isFocusableInTouchMode = true
        defaultFocusHighlightEnabled = false
    }

    // ---- Layout (shares of the screen, measured from the front end this look follows) ----

    private val columns get() = 6
    private val side get() = width * 0.125f
    private val gap get() = width * 0.0188f
    private val gridTop get() = height * 0.32f
    private fun rowSize(row: Int) = minOf(columns, apps.size - row * columns)
    /** A row with fewer tiles than fit sits in the middle of the screen. */
    private fun tileLeft(index: Int): Float {
        val count = rowSize(index / columns)
        val wide = count * side + (count - 1) * gap
        return (width - wide) / 2f + (index % columns) * (side + gap)
    }
    private fun tileTop(index: Int) = gridTop + (index / columns) * (side + gap)

    private fun move(dx: Int, dy: Int) {
        if (apps.isEmpty()) return
        val next = if (dy != 0) cursor + dy * columns else cursor + dx
        if (dx != 0 && next / columns != cursor / columns) return
        if (next !in apps.indices) return
        cursor = next
        invalidate()
    }

    fun handle(event: KeyEvent): Boolean {
        val down = event.action == KeyEvent.ACTION_DOWN
        val released = event.action == KeyEvent.ACTION_UP && !event.isCanceled
        when (event.keyCode) {
            KeyEvent.KEYCODE_DPAD_LEFT -> if (down) move(-1, 0)
            KeyEvent.KEYCODE_DPAD_RIGHT -> if (down) move(1, 0)
            KeyEvent.KEYCODE_DPAD_UP -> if (down) move(0, -1)
            KeyEvent.KEYCODE_DPAD_DOWN -> if (down) move(0, 1)
            KeyEvent.KEYCODE_BUTTON_L1 -> if (down && event.repeatCount == 0) switchTab(-1)
            KeyEvent.KEYCODE_BUTTON_R1 -> if (down && event.repeatCount == 0) switchTab(1)
            KeyEvent.KEYCODE_BUTTON_A, KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER -> if (released) apps.getOrNull(cursor)?.open?.invoke()
            KeyEvent.KEYCODE_BUTTON_B, KeyEvent.KEYCODE_BACK -> if (released) close()
            else -> return false
        }
        return true
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (event.actionMasked == MotionEvent.ACTION_UP) {
            val hit = apps.indices.firstOrNull { i ->
                event.x in tileLeft(i)..tileLeft(i) + side && event.y in tileTop(i)..tileTop(i) + side
            }
            if (hit == cursor) apps[hit].open() else if (hit != null) { cursor = hit; invalidate() }
        }
        return true
    }

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat(); val h = height.toFloat()
        if (w <= 0f || h <= 0f) return
        GlowStyle.drawBase(canvas, paint, theme, w, 0f, h)
        // The library's tab band across the top.
        val band = h * 0.132f
        paint.color = Color.argb(60, 0, 0, 0)
        canvas.drawRect(0f, 0f, w, band, paint)
        paint.color = Color.argb(40, 255, 255, 255)
        canvas.drawRect(0f, band - density, w, band, paint)
        val cy = h * 0.061f
        GlowStyle.drawShoulder(canvas, paint, text, "L1", w * 0.028f, cy, h)
        GlowStyle.drawShoulder(canvas, paint, text, "R1", w - w * 0.028f, cy, h)
        canvas.save()
        canvas.clipRect(w * 0.05f, 0f, w * 0.95f, band)
        GlowStyle.drawTabs(canvas, paint, text, tabs, currentTab, w * 0.06f, cy, h, theme.accent)
        canvas.restore()
        // Its name and how many it holds.
        text.typeface = GlowStyle.MEDIUM
        text.textSize = h * 0.034f
        text.letterSpacing = 0f
        text.color = Color.WHITE
        text.textAlign = Paint.Align.LEFT
        canvas.drawText("Theatre", w * 0.028f, h * 0.225f, text)
        val after = w * 0.028f + text.measureText("Theatre") + h * 0.03f
        text.typeface = Typeface.DEFAULT
        text.textSize = h * 0.022f
        text.color = Color.argb(190, 255, 255, 255)
        canvas.drawText(if (apps.size == 1) "(1 app)" else "(${apps.size} apps)", after, h * 0.225f, text)

        for (pass in 0..1) for (index in apps.indices) {
            val lit = index == cursor
            // The selected tile is drawn in the second pass, over its neighbours.
            if (lit != (pass == 1)) continue
            drawTile(canvas, index, lit, h)
        }
        GlowStyle.drawFooter(canvas, w, h, paint, text, listOf(DeckStyle.Hint("B", "Close"), DeckStyle.Hint("A", "Select")), density)
    }

    private fun drawTile(canvas: Canvas, index: Int, lit: Boolean, h: Float) {
        val app = apps[index]
        val left = tileLeft(index); val top = tileTop(index)
        card.set(left, top, left + side, top + side)
        canvas.save()
        if (lit) canvas.scale(1.07f, 1.07f, card.centerX(), card.centerY())
        // A grey pane of glass.
        paint.shader = null; paint.style = Paint.Style.FILL
        paint.color = Color.argb(if (lit) 120 else 92, 120, 124, 136)
        val radius = h * 0.016f
        canvas.drawRoundRect(card, radius, radius, paint)
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = (if (lit) 2f else 1f) * density
        paint.color = if (lit) theme.accent else Color.argb(60, 255, 255, 255)
        canvas.drawRoundRect(card, radius, radius, paint)
        paint.style = Paint.Style.FILL
        val cx = card.centerX(); val cy = card.top + side * 0.44f
        val icon = app.icon
        when {
            icon != null -> {
                val half = (side * 0.27f).toInt()
                icon.setBounds(cx.toInt() - half, cy.toInt() - half, cx.toInt() + half, cy.toInt() + half)
                icon.draw(canvas)
            }
            app.name == "YouTube" -> {
                // Its play button: a red rounded slab with a white triangle.
                val halfW = side * 0.3f; val halfH = side * 0.21f
                paint.color = app.color
                canvas.drawRoundRect(cx - halfW, cy - halfH, cx + halfW, cy + halfH, halfH * 0.5f, halfH * 0.5f, paint)
                paint.color = Color.WHITE
                mark.reset()
                mark.moveTo(cx - halfH * 0.42f, cy - halfH * 0.5f); mark.lineTo(cx + halfH * 0.6f, cy); mark.lineTo(cx - halfH * 0.42f, cy + halfH * 0.5f); mark.close()
                canvas.drawPath(mark, paint)
            }
            else -> {
                // The service's name, heavy and in its own colour.
                text.typeface = Typeface.create("sans-serif-black", Typeface.NORMAL)
                text.textSize = side * 0.24f
                text.letterSpacing = -0.03f
                text.color = app.color
                text.textAlign = Paint.Align.CENTER
                val word = app.name.lowercase()
                val room = side * 0.82f
                val wide = text.measureText(word)
                if (wide > room) text.textSize *= room / wide
                canvas.drawText(word, cx, cy - (text.ascent() + text.descent()) / 2f, text)
                text.letterSpacing = 0f
            }
        }
        text.typeface = if (lit) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
        text.textSize = h * 0.021f
        text.color = Color.WHITE
        text.textAlign = Paint.Align.CENTER
        val name = TextUtils.ellipsize(app.name, text, side * 0.9f, TextUtils.TruncateAt.END).toString()
        canvas.drawText(name, cx, card.top + side * 0.9f, text)
        text.textAlign = Paint.Align.LEFT
        canvas.restore()
    }
}
