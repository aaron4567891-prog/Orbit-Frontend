package au.retrocove.frontend

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PathMeasure
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.view.View
import android.view.animation.LinearInterpolator

/**
 * The "Retro Cove" title on the welcome: heavy, leaning forward, solid orange. [write] has it
 * write itself: neon pink outlines trace each letter from left to right, the orange fills in behind them, and a shine
 * sweeps across. Without [write] it simply shows.
 */
internal class CoveTitleView(context: Context, private val text: String, sizeSp: Float) : View(context) {
    private class Stroke(val path: Path, val measure: PathMeasure, val length: Float, val left: Float)

    private val density = resources.displayMetrics.density
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = Typeface.create("sans-serif-black", Typeface.BOLD)
        textSize = sizeSp * resources.displayMetrics.scaledDensity
        textSkewX = -0.14f
    }
    /** The solid orange fill, with a soft warm glow around the letters. */
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = ORANGE
        setShadowLayer(12f * resources.displayMetrics.density, 0f, 0f, Color.argb(110, 255, 110, 30))
    }
    // The neon pen: a bright core over a wide faint stroke for its glow. A real blurred glow would have to be worked
    // out again on every frame while the outlines grow, which makes the writing stutter.
    private val neon = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE; strokeJoin = Paint.Join.ROUND; strokeCap = Paint.Cap.ROUND
        color = NEON; strokeWidth = 1.6f * density
    }
    private val neonGlow = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE; strokeJoin = Paint.Join.ROUND; strokeCap = Paint.Cap.ROUND
        color = NEON; strokeWidth = 6f * density
    }
    private val shine = Paint(Paint.ANTI_ALIAS_FLAG)
    private val shineMatrix = android.graphics.Matrix()
    /** The filled title with its glow, drawn once; the writing reveals it rather than drawing the glow every frame. */
    private var filled: android.graphics.Bitmap? = null
    private val outline = Path()
    private val piece = Path()
    private var strokes = emptyList<Stroke>()
    private val bounds = RectF()
    private var progress = 1f
    private var writing: ValueAnimator? = null
    private val padding = 14f * density

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val metrics = textPaint.fontMetrics
        val w = textPaint.measureText(text) + textPaint.textSize * 0.2f + padding * 2
        val h = (metrics.descent - metrics.ascent) + padding * 2
        setMeasuredDimension(resolveSize(w.toInt(), widthMeasureSpec), resolveSize(h.toInt(), heightMeasureSpec))
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        val metrics = textPaint.fontMetrics
        val textWidth = textPaint.measureText(text)
        val x = (w - textWidth) / 2f
        val baseline = (h - (metrics.descent - metrics.ascent)) / 2f - metrics.ascent
        outline.reset()
        textPaint.getTextPath(text, 0, text.length, x, baseline, outline)
        outline.computeBounds(bounds, true)
        // Each letter's outlines, to trace one after another.
        val measure = PathMeasure(outline, false)
        val pieces = mutableListOf<Stroke>()
        do {
            val contour = Path()
            val length = measure.length
            if (length > 0f && measure.getSegment(0f, length, contour, true)) {
                val box = RectF(); contour.computeBounds(box, true)
                pieces.add(Stroke(contour, PathMeasure(contour, false), length, box.left))
            }
        } while (measure.nextContour())
        strokes = pieces
        filled?.recycle()
        filled = if (w > 0 && h > 0) android.graphics.Bitmap.createBitmap(w, h, android.graphics.Bitmap.Config.ARGB_8888).also {
            Canvas(it).drawPath(outline, fill)
        } else null
        val span = bounds.width().coerceAtLeast(1f)
        shine.shader = LinearGradient(-span * 0.12f, 0f, span * 0.12f, 0f,
            intArrayOf(Color.argb(0, 255, 255, 255), Color.argb(170, 255, 255, 255), Color.argb(0, 255, 255, 255)),
            null, Shader.TileMode.CLAMP)
    }

    /** Writes the title in over [duration] milliseconds, after [delay]. */
    fun write(duration: Long = 1500L, delay: Long = 0L) {
        writing?.cancel()
        progress = 0f; invalidate()
        writing = ValueAnimator.ofFloat(0f, 1f).apply {
            this.duration = duration; startDelay = delay
            interpolator = LinearInterpolator()
            addUpdateListener { progress = it.animatedValue as Float; invalidate() }
            start()
        }
    }

    override fun onDetachedFromWindow() {
        writing?.cancel(); writing = null; progress = 1f
        filled?.recycle(); filled = null
        super.onDetachedFromWindow()
    }

    private fun stage(from: Float, length: Float) = ((progress - from) / length).coerceIn(0f, 1f)

    override fun onDraw(canvas: Canvas) {
        if (strokes.isEmpty()) return
        val span = (bounds.width()).coerceAtLeast(1f)
        // The orange fill, wiped in from the left a little behind the tracing, under a soft glow.
        val wipe = stage(0.30f, 0.45f)
        if (wipe > 0f) {
            val saved = canvas.save()
            canvas.clipRect(0f, 0f, bounds.left + span * wipe * 1.08f, height.toFloat())
            filled?.let { canvas.drawBitmap(it, 0f, 0f, null) } ?: canvas.drawPath(outline, fill)
            canvas.restoreToCount(saved)
        }
        // The neon tracing, each letter starting as the pen reaches it, fading once the fill is in.
        val neonAlpha = 1f - stage(0.72f, 0.28f)
        if (neonAlpha > 0f) {
            neon.alpha = (neonAlpha * 255).toInt(); neonGlow.alpha = (neonAlpha * 60).toInt()
            for (stroke in strokes) {
                val start = (stroke.left - bounds.left) / span * 0.32f
                val drawn = ((progress - start) / 0.30f).coerceIn(0f, 1f)
                if (drawn <= 0f) continue
                val line = if (drawn >= 1f) stroke.path else {
                    piece.reset()
                    stroke.measure.getSegment(0f, stroke.length * drawn, piece, true)
                    piece
                }
                canvas.drawPath(line, neonGlow); canvas.drawPath(line, neon)
            }
        }
        // A shine sweeping across the finished letters.
        val sweep = stage(0.70f, 0.30f)
        if (sweep in 0.001f..0.999f) {
            // The letters themselves painted with a moving band of light, so no clipping to their shape is needed.
            shineMatrix.setTranslate(bounds.left - span * 0.3f + span * 1.6f * sweep, 0f)
            shine.shader?.setLocalMatrix(shineMatrix)
            canvas.drawPath(outline, shine)
        }
    }

    companion object {
        private val NEON = Color.rgb(255, 92, 170)
        private val ORANGE = Color.rgb(255, 140, 26)
    }
}
