package au.retrocove.frontend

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
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.StyleSpan
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView

/**
 * The Home layout setting's picture in Ember's settings panel, as the front end it follows shows one: Home in
 * each layout in turn, inside a handheld's frame on a band of the accent colour, with the layout named beneath.
 * [home] is a Home of its own, never shown on screen, that is drawn in each layout in turn. It starts on the
 * layout in use, and jumps to a newly chosen one.
 */
internal class HomeLayoutReel(context: Context, private val home: GlowHomeView) : LinearLayout(context) {
    private val density = resources.displayMetrics.density
    private val accent = OrbitThemes.current().accent
    private val caption = TextView(context).apply {
        textSize = 14f; setTextColor(GlowStyle.ink(220)); setLineSpacing(0f, 1.15f)
        minLines = 2
    }
    private val banner = Banner()

    /** The layouts in the order shown: the one in use, then the others in their usual order. */
    private var order = listOf<GlowHomeLayout>()
    private var slide = 0
    private var chosen: GlowHomeLayout? = null
    private var current: Bitmap? = null
    private var previous: Bitmap? = null
    private var shownAt = 0L

    init {
        orientation = VERTICAL
        addView(banner, LayoutParams(-1, -2))
        addView(caption, LayoutParams(-1, -2).apply { topMargin = (10 * density).toInt() })
        val metrics = resources.displayMetrics
        val w = maxOf(metrics.widthPixels, metrics.heightPixels)
        val h = minOf(metrics.widthPixels, metrics.heightPixels)
        home.measure(MeasureSpec.makeMeasureSpec(w, MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(h, MeasureSpec.EXACTLY))
        home.layout(0, 0, w, h)
        restart()
    }

    private fun restart() {
        val inUse = GlowHomeLayout.selected()
        chosen = inUse
        order = listOf(inUse) + GlowHomeLayout.entries.filter { it != inUse }
        slide = 0
        previous = null
        current = null
        show()
    }

    private fun show() {
        val layout = order[slide]
        shownAt = android.os.SystemClock.uptimeMillis()
        caption.text = SpannableStringBuilder().apply {
            append(layout.label, StyleSpan(Typeface.BOLD), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            if (layout == chosen) append(" (in use)")
            append(" — ").append(layout.summary)
        }
        draw(layout)
    }

    /** Draws Home in [layout] at about the size the frame shows it, so it stays sharp without costing much. */
    private fun draw(layout: GlowHomeLayout) {
        val screen = banner.screenWidth()
        if (screen <= 0f || home.width == 0) return
        val scale = (screen / home.width).coerceIn(0.2f, 1f)
        val bitmap = Bitmap.createBitmap((home.width * scale).toInt().coerceAtLeast(1), (home.height * scale).toInt().coerceAtLeast(1),
            Bitmap.Config.ARGB_8888)
        home.layout = layout
        runCatching { Canvas(bitmap).apply { scale(scale, scale); home.draw(this) } }
        current = bitmap
        banner.invalidate()
    }

    private val tick = object : Runnable {
        override fun run() {
            if (GlowHomeLayout.selected() != chosen) restart()
            else if (android.os.SystemClock.uptimeMillis() - shownAt >= SLIDE_MS) {
                previous = current
                slide = (slide + 1) % order.size
                show()
                banner.fading()
            } else draw(order[slide]) // Art arrives and fades in as Home reads it.
            postDelayed(this, REDRAW_MS)
        }
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        removeCallbacks(tick)
        postDelayed(tick, REDRAW_MS)
    }

    override fun onDetachedFromWindow() {
        removeCallbacks(tick)
        super.onDetachedFromWindow()
    }

    /** The accent band with the handheld in it. */
    private inner class Banner : View(context) {
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        private val band = RectF()
        private val frame = RectF()
        private val screen = RectF()
        private val clip = Path()
        private var fadeFrom = 0L

        fun screenWidth(): Float { place(); return screen.width() }

        fun fading() { fadeFrom = android.os.SystemClock.uptimeMillis(); postInvalidateOnAnimation() }

        override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
            val w = MeasureSpec.getSize(widthMeasureSpec)
            setMeasuredDimension(w, (w * 0.30f).toInt())
        }

        override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
            super.onSizeChanged(w, h, oldw, oldh)
            // The first picture waits for the frame's size.
            if (current == null) post { draw(order[slide]) }
        }

        private fun place() {
            val w = width.toFloat(); val h = height.toFloat()
            band.set(0f, 0f, w, h)
            val frameHeight = h * 0.84f
            val bezel = frameHeight * 0.035f
            val frameWidth = (frameHeight - bezel * 2) * 16f / 9f + bezel * 2
            frame.set((w - frameWidth) / 2, (h - frameHeight) / 2, (w + frameWidth) / 2, (h + frameHeight) / 2)
            screen.set(frame.left + bezel, frame.top + bezel, frame.right - bezel, frame.bottom - bezel)
        }

        override fun onDraw(canvas: Canvas) {
            place()
            val radius = 12 * density
            paint.shader = LinearGradient(0f, 0f, 0f, band.bottom, accent, androidx.core.graphics.ColorUtils.blendARGB(accent, Color.BLACK, 0.45f), Shader.TileMode.CLAMP)
            canvas.drawRoundRect(band, radius, radius, paint)
            paint.shader = null
            paint.color = Color.rgb(18, 18, 20)
            val frameRadius = frame.height() * 0.07f
            canvas.drawRoundRect(frame, frameRadius, frameRadius, paint)
            canvas.save()
            clip.reset()
            clip.addRoundRect(screen, frameRadius * 0.6f, frameRadius * 0.6f, Path.Direction.CW)
            canvas.clipPath(clip)
            paint.color = OrbitThemes.current().background
            canvas.drawRect(screen, paint)
            val fade = ((android.os.SystemClock.uptimeMillis() - fadeFrom) / FADE_MS.toFloat()).coerceIn(0f, 1f)
            previous?.takeIf { fade < 1f && !it.isRecycled }?.let { paint.alpha = 255; canvas.drawBitmap(it, null, screen, paint) }
            current?.takeIf { !it.isRecycled }?.let { paint.alpha = (255 * fade).toInt(); canvas.drawBitmap(it, null, screen, paint) }
            paint.alpha = 255
            canvas.restore()
            if (fade < 1f) postInvalidateOnAnimation() else previous = null
        }
    }

    private companion object {
        const val SLIDE_MS = 3200L
        const val REDRAW_MS = 400L
        const val FADE_MS = 450L
    }
}
