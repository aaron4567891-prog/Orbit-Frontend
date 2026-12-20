package au.retrocove.frontend

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.text.TextPaint
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.widget.ScrollView

/**
 * Winhanced's Theme panel for Ember: a button back to the theme's own colours, then the backgrounds and the accent
 * colours as rows of swatches. The chosen ones are ringed in the accent; the D-pad moves between them and A picks one.
 * [chosen] is called with the background and accent to use (null for the theme's own), and [leave] when Left is
 * pressed at the left edge.
 */
internal class GlowColourPicker(context: Context, initial: Int, private val chosen: (Int?, Int?) -> Unit,
    private val leave: () -> Unit) {
    private val grid = Grid(context)
    val view: View = ScrollView(context).apply {
        isVerticalScrollBarEnabled = false
        defaultFocusHighlightEnabled = false
        isFocusable = false
        addView(grid, android.widget.FrameLayout.LayoutParams(-1, -2))
    }
    val focusView: View get() = grid
    /** Which item the cursor is on: 0 the button, then the backgrounds, then the accents. */
    val cursor get() = grid.cursor

    init { grid.cursor = initial.coerceIn(0, COUNT - 1) }

    fun handle(event: KeyEvent): Boolean = grid.handle(event)

    private companion object {
        const val COLUMNS = 8
        val BACKGROUNDS = GlowColours.backgrounds.size
        val COUNT = 1 + BACKGROUNDS + GlowColours.accents.size
    }

    private inner class Grid(context: Context) : View(context) {
        var cursor = 0
        private val density = resources.displayMetrics.density
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val text = TextPaint(Paint.ANTI_ALIAS_FLAG)
        private val box = RectF()

        init {
            isFocusable = true; isFocusableInTouchMode = true
            defaultFocusHighlightEnabled = false
            setOnFocusChangeListener { _, _ -> invalidate() }
            // Opened again on a swatch further down, the panel scrolls to it.
            addOnLayoutChangeListener(object : OnLayoutChangeListener {
                override fun onLayoutChange(v: View, l: Int, t: Int, r: Int, b: Int, ol: Int, ot: Int, orr: Int, ob: Int) {
                    if (r - l <= 0) return
                    removeOnLayoutChangeListener(this)
                    if (cursor > 0) post { reveal() }
                }
            })
        }

        private fun reveal() {
            bounds(cursor, box)
            val pad = labelHeight.toInt()
            requestRectangleOnScreen(Rect(box.left.toInt(), box.top.toInt() - pad, box.right.toInt(), box.bottom.toInt() + pad / 2), true)
        }

        private val buttonHeight get() = 40 * density
        private val labelHeight get() = 40 * density
        private val gap get() = (width * 0.032f).coerceAtMost(14 * density)
        private val side get() = ((width - gap * (COLUMNS - 1)) / COLUMNS).coerceAtMost(54 * density)
        /** The grid is centred in the panel's width. */
        private val gridLeft get() = (width - side * COLUMNS - gap * (COLUMNS - 1)) / 2f
        private val backgroundsTop get() = buttonHeight + labelHeight
        private val accentsTop get() = backgroundsTop + rows(BACKGROUNDS) * (side + gap) + labelHeight

        private fun rows(count: Int) = (count + COLUMNS - 1) / COLUMNS

        override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
            val w = MeasureSpec.getSize(widthMeasureSpec)
            val gap = (w * 0.032f).coerceAtMost(14 * density)
            val side = ((w - gap * (COLUMNS - 1)) / COLUMNS).coerceAtMost(54 * density)
            val tall = buttonHeight + labelHeight * 2 + (rows(BACKGROUNDS) + rows(GlowColours.accents.size)) * (side + gap) + 8 * density
            setMeasuredDimension(w, tall.toInt())
        }

        /** Where item [index] stands. */
        private fun bounds(index: Int, out: RectF) {
            if (index == 0) { out.set(2 * density, 2 * density, width - 2 * density, buttonHeight - 2 * density); return }
            val (top, place) = if (index <= BACKGROUNDS) backgroundsTop to index - 1 else accentsTop to index - 1 - BACKGROUNDS
            val left = gridLeft + (place % COLUMNS) * (side + gap)
            val y = top + (place / COLUMNS) * (side + gap)
            out.set(left, y, left + side, y + side)
        }

        override fun onDraw(canvas: Canvas) {
            val background = runCatching { UserDataStore.int(context, GlowColours.BACKGROUND_KEY, -1) }.getOrDefault(-1)
            val accent = runCatching { UserDataStore.int(context, GlowColours.ACCENT_KEY, -1) }.getOrDefault(-1)
            val defaults = background < 0 && accent < 0
            val ring = DeckStyle.ACCENT
            val focused = hasFocus()
            // The button back to the theme's own colours.
            bounds(0, box)
            paint.style = Paint.Style.FILL
            paint.color = Color.argb(if (focused && cursor == 0) 70 else 34, 255, 255, 255)
            canvas.drawRoundRect(box, 8 * density, 8 * density, paint)
            paint.style = Paint.Style.STROKE
            paint.strokeWidth = (if (focused && cursor == 0) 2f else 1f) * density
            paint.color = if (focused && cursor == 0) ring else GlowStyle.ink(110)
            canvas.drawRoundRect(box, 8 * density, 8 * density, paint)
            text.typeface = Typeface.DEFAULT
            text.textSize = 14 * density
            text.color = GlowStyle.ink()
            text.textAlign = Paint.Align.CENTER
            canvas.drawText(if (defaults) "✓ Using theme defaults" else "Use theme defaults", box.centerX(),
                box.centerY() - (text.ascent() + text.descent()) / 2f, text)
            // The two headings.
            text.textAlign = Paint.Align.LEFT
            text.typeface = Typeface.DEFAULT_BOLD
            text.textSize = 15 * density
            canvas.drawText("Theme:", 0f, backgroundsTop - 14 * density, text)
            canvas.drawText("Accent colour:", 0f, accentsTop - 14 * density, text)
            val radius = side * 0.16f
            for (index in 1 until COUNT) {
                bounds(index, box)
                paint.style = Paint.Style.FILL
                if (index <= BACKGROUNDS) {
                    val swatch = GlowColours.backgrounds[index - 1]
                    paint.shader = if (swatch.blended) LinearGradient(box.left, box.top, box.right, box.bottom,
                        swatch.first, swatch.second, Shader.TileMode.CLAMP) else null
                    paint.color = swatch.first
                } else paint.color = GlowColours.accents[index - 1 - BACKGROUNDS].second
                canvas.drawRoundRect(box, radius, radius, paint)
                paint.shader = null
                paint.style = Paint.Style.STROKE
                paint.strokeWidth = density
                paint.color = Color.argb(60, 255, 255, 255)
                canvas.drawRoundRect(box, radius, radius, paint)
                val picked = if (index <= BACKGROUNDS) index - 1 == background else index - 1 - BACKGROUNDS == accent
                if (picked) {
                    paint.strokeWidth = 2.5f * density
                    paint.color = ring
                    box.inset(-3.5f * density, -3.5f * density)
                    canvas.drawRoundRect(box, radius + 3.5f * density, radius + 3.5f * density, paint)
                    box.inset(3.5f * density, 3.5f * density)
                }
                if (focused && index == cursor) {
                    paint.strokeWidth = 2.5f * density
                    paint.color = GlowStyle.ink()
                    val out = if (picked) 7.5f else 3.5f
                    box.inset(-out * density, -out * density)
                    canvas.drawRoundRect(box, radius + out * density, radius + out * density, paint)
                }
            }
            paint.style = Paint.Style.FILL
        }

        private fun move(next: Int) {
            if (next == cursor || next !in 0 until COUNT) return
            cursor = next
            invalidate()
            reveal()
        }

        /** The item a step up or down from the cursor lands on, keeping to its column where it can. */
        private fun vertical(step: Int): Int {
            if (cursor == 0) return if (step > 0) 1 else 0
            val inBackgrounds = cursor <= BACKGROUNDS
            val place = if (inBackgrounds) cursor - 1 else cursor - 1 - BACKGROUNDS
            val column = place % COLUMNS
            val count = if (inBackgrounds) BACKGROUNDS else GlowColours.accents.size
            val next = place + step * COLUMNS
            return when {
                next in 0 until count -> cursor + step * COLUMNS
                step < 0 && inBackgrounds -> 0
                step < 0 -> 1 + (rows(BACKGROUNDS) - 1) * COLUMNS + column
                inBackgrounds -> 1 + BACKGROUNDS + column
                else -> cursor
            }.coerceIn(0, COUNT - 1)
        }

        private fun choose(index: Int) {
            val background = UserDataStore.int(context, GlowColours.BACKGROUND_KEY, -1).takeIf { it >= 0 }
            val accent = UserDataStore.int(context, GlowColours.ACCENT_KEY, -1).takeIf { it >= 0 }
            when {
                index == 0 -> chosen(null, null)
                index <= BACKGROUNDS -> chosen(index - 1, accent)
                else -> chosen(background, index - 1 - BACKGROUNDS)
            }
        }

        fun handle(event: KeyEvent): Boolean {
            val down = event.action == KeyEvent.ACTION_DOWN
            when (event.keyCode) {
                KeyEvent.KEYCODE_DPAD_UP -> if (down) move(vertical(-1))
                KeyEvent.KEYCODE_DPAD_DOWN -> if (down) move(vertical(1))
                KeyEvent.KEYCODE_DPAD_LEFT -> if (down) {
                    val place = when { cursor == 0 -> 0; cursor <= BACKGROUNDS -> cursor - 1; else -> cursor - 1 - BACKGROUNDS }
                    if (cursor == 0 || place % COLUMNS == 0) { if (event.repeatCount == 0) leave() } else move(cursor - 1)
                }
                KeyEvent.KEYCODE_DPAD_RIGHT -> if (down && cursor != 0) {
                    val place = if (cursor <= BACKGROUNDS) cursor - 1 else cursor - 1 - BACKGROUNDS
                    val count = if (cursor <= BACKGROUNDS) BACKGROUNDS else GlowColours.accents.size
                    if (place % COLUMNS < COLUMNS - 1 && place + 1 < count) move(cursor + 1)
                }
                KeyEvent.KEYCODE_BUTTON_A, KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER ->
                    if (event.action == KeyEvent.ACTION_UP && !event.isCanceled) choose(cursor)
                else -> return false
            }
            return true
        }

        override fun onTouchEvent(event: MotionEvent): Boolean {
            if (event.actionMasked == MotionEvent.ACTION_UP) {
                val hit = (0 until COUNT).firstOrNull { bounds(it, box); box.contains(event.x, event.y) }
                if (hit != null) { cursor = hit; requestFocus(); invalidate(); choose(hit) }
            }
            return true
        }
    }
}
