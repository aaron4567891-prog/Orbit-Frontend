package au.orbit.frontend

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.view.View
import android.view.animation.LinearInterpolator

/** Orbit's mark for the loading screen: a planet with a moon circling it on a tilted ring. */
internal class OrbitLogoView(context: Context, private val accent: Int) : View(context) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val ring = RectF()
    private var angle = 0f
    private var spin: ValueAnimator? = null

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        spin = ValueAnimator.ofFloat(0f, 360f).apply {
            duration = 2600L
            repeatCount = ValueAnimator.INFINITE
            interpolator = LinearInterpolator()
            addUpdateListener { angle = it.animatedValue as Float; invalidate() }
            start()
        }
    }

    override fun onDetachedFromWindow() {
        spin?.cancel(); spin = null
        super.onDetachedFromWindow()
    }

    override fun onDraw(canvas: Canvas) {
        val size = minOf(width, height).toFloat()
        val cx = width / 2f; val cy = height / 2f
        val radiusX = size * 0.46f; val radiusY = size * 0.17f
        val radians = Math.toRadians(angle.toDouble())
        val moonX = (radiusX * Math.cos(radians)).toFloat(); val moonY = (radiusY * Math.sin(radians)).toFloat()
        val saved = canvas.save()
        canvas.rotate(-24f, cx, cy)
        ring.set(cx - radiusX, cy - radiusY, cx + radiusX, cy + radiusY)
        fun drawRing(start: Float) {
            paint.style = Paint.Style.STROKE; paint.strokeWidth = size * 0.022f
            paint.color = accent; paint.alpha = 120
            canvas.drawArc(ring, start, 180f, false, paint)
        }
        fun drawMoon() {
            paint.style = Paint.Style.FILL; paint.color = Color.WHITE; paint.alpha = 255
            canvas.drawCircle(cx + moonX, cy + moonY, size * 0.045f, paint)
        }
        // The far half of the ring, and the moon while it is behind the planet, are drawn first.
        drawRing(180f)
        if (moonY < 0f) drawMoon()
        paint.style = Paint.Style.FILL; paint.color = accent; paint.alpha = 255
        canvas.drawCircle(cx, cy, size * 0.2f, paint)
        drawRing(0f)
        if (moonY >= 0f) drawMoon()
        canvas.restoreToCount(saved)
    }
}

/** A slim progress line: a filled share of the track, or a sweeping segment while the total is unknown. */
internal class ProgressLine(context: Context, private val accent: Int) : View(context) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val bar = RectF()
    private var sweep = 0f
    private var sweeper: ValueAnimator? = null
    var max = 1
    var progress = 0
        set(value) { field = value; invalidate() }
    var isIndeterminate = true
        set(value) { field = value; invalidate() }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        sweeper = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 1300L
            repeatCount = ValueAnimator.INFINITE
            interpolator = LinearInterpolator()
            addUpdateListener { sweep = it.animatedValue as Float; if (isIndeterminate) invalidate() }
            start()
        }
    }

    override fun onDetachedFromWindow() {
        sweeper?.cancel(); sweeper = null
        super.onDetachedFromWindow()
    }

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat(); val h = height.toFloat(); val radius = h / 2f
        paint.color = Color.WHITE; paint.alpha = 38
        bar.set(0f, 0f, w, h)
        canvas.drawRoundRect(bar, radius, radius, paint)
        paint.color = accent; paint.alpha = 255
        if (isIndeterminate) {
            val segment = w * 0.3f
            val left = -segment + (w + segment) * sweep
            bar.set(left.coerceAtLeast(0f), 0f, (left + segment).coerceAtMost(w), h)
        } else bar.set(0f, 0f, w * (progress.toFloat() / max.coerceAtLeast(1)).coerceIn(0f, 1f), h)
        if (bar.width() > 0f) canvas.drawRoundRect(bar, radius, radius, paint)
    }
}
