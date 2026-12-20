package au.retrocove.frontend

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import android.view.View
import android.view.animation.LinearInterpolator

/**
 * Retro Cove's mark: an old CRT television, rabbit ears up, showing a striped sun setting over the cove. It is the
 * app icon drawn live, in the icon's 72-unit design grid; the wave on the screen drifts while it shows, unless
 * [animate] is off. Its colours are the brand's own, the same in every theme.
 */
internal class CoveLogoView(context: Context, private val animate: Boolean = true) : View(context) {
    companion object {
        val SUN_TOP = Color.rgb(255, 214, 92)
        val SUN_BOTTOM = Color.rgb(255, 72, 138)
        val SEA = Color.rgb(64, 214, 224)
        private val CABINET = Color.rgb(236, 230, 247)
        private val ANTENNA = Color.rgb(207, 198, 226)
        private val TRIM = Color.rgb(189, 178, 214)
        private val BEZEL = Color.rgb(27, 16, 51)
        private val SKY = Color.rgb(43, 23, 82)
        private val WATER = Color.rgb(21, 49, 90)
    }
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val wave = Path()
    private val screen = Path()
    private val box = RectF()
    private var phase = 0f
    private var drift: ValueAnimator? = null
    private var scale = 1f; private var originX = 0f; private var originY = 0f
    /** How far the switch-on has got, 0 to 1; 1 is simply on. */
    private var power = 1f
    private var switchOn: ValueAnimator? = null

    /**
     * Switches the set on like an old CRT: the TV fades up, a bright line opens across the dark screen, the picture
     * opens out of it, and the glare fades. [ended] runs when it is done. [layer] draws it through a layer while it
     * fades; leave it off when something above scales the logo up, which would blur the layer.
     */
    fun powerOn(duration: Long = 1300L, layer: Boolean = true, ended: () -> Unit = {}) {
        switchOn?.cancel()
        power = 0f; alpha = 0f
        val animator = ValueAnimator.ofFloat(0f, 1f).apply {
            this.duration = duration
            interpolator = LinearInterpolator()
            addUpdateListener {
                power = it.animatedValue as Float
                // The set fades and grows into place as view properties, which cost nothing to redraw.
                val arrive = easeOut(stage(0f, 0.28f))
                alpha = arrive; scaleX = 0.86f + 0.14f * arrive; scaleY = scaleX
                invalidate()
            }
            addListener(object : android.animation.AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: android.animation.Animator) {
                    power = 1f; alpha = 1f; scaleX = 1f; scaleY = 1f
                    setLayerType(LAYER_TYPE_NONE, null); invalidate(); ended()
                }
            })
        }
        switchOn = animator
        if (layer) setLayerType(LAYER_TYPE_HARDWARE, null)
        // It starts on the first frame drawn, so a busy opening frame does not swallow the start of it.
        postOnAnimation { if (switchOn === animator) animator.start() }
    }

    private fun stage(from: Float, length: Float): Float = ((power - from) / length).coerceIn(0f, 1f)
    private fun easeOut(t: Float) = 1f - (1f - t) * (1f - t) * (1f - t)

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        if (!animate) return
        drift = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 2400L
            repeatCount = ValueAnimator.INFINITE
            interpolator = LinearInterpolator()
            // Read from the clock rather than the animation, so every logo's wave is at the same point and one logo
            // can take over from another without the wave jumping.
            addUpdateListener { phase = (android.os.SystemClock.uptimeMillis() % 2400L) / 2400f; invalidate() }
            start()
        }
    }

    override fun onDetachedFromWindow() {
        drift?.cancel(); drift = null
        switchOn?.cancel(); switchOn = null
        super.onDetachedFromWindow()
    }

    private fun x(u: Float) = originX + (u - 18f) * scale
    private fun y(v: Float) = originY + (v - 18f) * scale

    private fun rect(left: Float, top: Float, w: Float, h: Float, corner: Float, color: Int, canvas: Canvas) {
        box.set(x(left), y(top), x(left + w), y(top + h))
        paint.color = color
        canvas.drawRoundRect(box, corner * scale, corner * scale, paint)
    }

    private fun dot(cx: Float, cy: Float, r: Float, color: Int, canvas: Canvas) {
        paint.color = color
        canvas.drawCircle(x(cx), y(cy), r * scale, paint)
    }

    override fun onDraw(canvas: Canvas) {
        val size = minOf(width, height).toFloat()
        scale = size / 72f; originX = (width - size) / 2f; originY = (height - size) / 2f
        val whole = canvas.save()
        paint.style = Paint.Style.STROKE; paint.strokeCap = Paint.Cap.ROUND
        paint.strokeWidth = 1.8f * scale; paint.color = ANTENNA
        canvas.drawLine(x(47f), y(37f), x(40f), y(26f), paint)
        canvas.drawLine(x(61f), y(37f), x(68f), y(26f), paint)
        paint.style = Paint.Style.FILL
        dot(40f, 26f, 1.6f, SUN_TOP, canvas); dot(68f, 26f, 1.6f, SUN_TOP, canvas)
        rect(28f, 36f, 52f, 38f, 7f, CABINET, canvas)
        rect(33f, 40f, 34f, 28f, 7f, BEZEL, canvas)

        // The picture, clipped to the rounded screen: sky, a banded sun, the sea and a drifting wave, then scanlines.
        val saved = canvas.save()
        screen.reset()
        box.set(x(34f), y(41f), x(66f), y(67f))
        screen.addRoundRect(box, 6f * scale, 6f * scale, Path.Direction.CW)
        canvas.clipPath(screen)
        // Switching on, the picture opens from a line across the middle of the screen.
        val across = if (power < 1f) easeOut(stage(0.24f, 0.16f)) else 1f
        val down = if (power < 1f) easeOut(stage(0.40f, 0.20f)) else 1f
        if (across < 1f || down < 1f) {
            if (across == 0f) { canvas.restoreToCount(saved); drawControls(canvas); canvas.restoreToCount(whole); return }
            canvas.clipRect(x(50f - 16f * across), y(54f - maxOf(0.45f, 13f * down)), x(50f + 16f * across), y(54f + maxOf(0.45f, 13f * down)))
        }
        paint.color = SKY; canvas.drawRect(box, paint)
        val horizon = 58.68f; val radius = 8.84f
        paint.shader = LinearGradient(0f, y(41f), 0f, y(horizon), SUN_TOP, SUN_BOTTOM, Shader.TileMode.CLAMP)
        canvas.drawCircle(x(50f), y(horizon - radius * 0.25f), radius * scale, paint)
        paint.shader = null
        paint.color = SKY
        canvas.drawRect(x(34f), y(53.82f), x(66f), y(54.62f), paint)
        canvas.drawRect(x(34f), y(56.03f), x(66f), y(57.18f), paint)
        paint.color = WATER; canvas.drawRect(x(34f), y(horizon), x(66f), y(67f), paint)
        wave.reset()
        val steps = 48
        for (k in 0..steps) {
            val u = 36f + 30f * k / steps
            val angle = 2.0 * Math.PI * ((u - 36f) / 5f - phase)
            val v = 61.4f - 0.7f * Math.sin(angle).toFloat()
            if (k == 0) wave.moveTo(x(u), y(v)) else wave.lineTo(x(u), y(v))
        }
        paint.style = Paint.Style.STROKE; paint.strokeWidth = 1.3f * scale; paint.color = SEA
        canvas.drawPath(wave, paint)
        paint.style = Paint.Style.FILL; paint.color = Color.argb(46, 0, 0, 0)
        for (i in 0 until 13) canvas.drawRect(x(34f), y(41f + i * 2f), x(66f), y(41.8f + i * 2f), paint)
        // The glare of a tube just switched on, fading as the picture settles.
        val glare = if (power < 1f) 1f - stage(0.50f, 0.45f) else 0f
        if (glare > 0f) { paint.color = Color.argb((glare * 235).toInt(), 255, 250, 240); canvas.drawRect(box, paint) }
        canvas.restoreToCount(saved)
        drawControls(canvas)
        canvas.restoreToCount(whole)
    }

    /** The knobs, speaker slots and feet. */
    private fun drawControls(canvas: Canvas) {
        dot(73.5f, 47f, 2.6f, SUN_BOTTOM, canvas); dot(73.5f, 55f, 2.6f, TRIM, canvas)
        rect(70.5f, 61f, 6f, 1.4f, 0.7f, TRIM, canvas); rect(70.5f, 64f, 6f, 1.4f, 0.7f, TRIM, canvas)
        rect(36f, 74f, 6f, 5f, 0f, TRIM, canvas); rect(66f, 74f, 6f, 5f, 0f, TRIM, canvas)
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
