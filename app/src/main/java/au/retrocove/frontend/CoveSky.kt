package au.retrocove.frontend

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.Shader
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.view.View
import kotlin.math.sin

/**
 * Retro Cove's night sky, behind the opening logo and setup: stars over a sunset glow, and the still, dark water of
 * the cove below the horizon with the glow's soft reflection on it. It is still, except for [moveFor] milliseconds
 * after it appears (the opening logo's switch-on), when the stars twinkle, slowing to a stop on exactly the still
 * picture, so the sky behind setup takes over from it without a jump.
 */
internal class CoveSkyView(context: Context, private val moveFor: Long = 0L) : View(context) {
    private class Star(val x: Float, val y: Float, val radius: Float, val offset: Float, val speed: Float)

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private var stars = emptyList<Star>()
    private var sky: Shader? = null
    private var glow: Shader? = null
    private var sea: Shader? = null
    private var line: Shader? = null
    private var reflection: Shader? = null
    private var seconds = 0f
    private var clock: ValueAnimator? = null
    /**
     * The sky is drawn against the whole screen and this view shows its own part of it, so every sky on a screen
     * (the opening logo's, setup's) lines up exactly whatever window or margins it is in.
     */
    private var screenWidth = 0f
    private var screenHeight = 0f
    private var offsetX = 0f
    private var offsetY = 0f
    private val location = IntArray(2)

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        if (moveFor <= 0L || clock != null) return
        val span = moveFor / 1000f
        seconds = -span
        clock = ValueAnimator.ofFloat(-span, 0f).apply {
            duration = moveFor
            interpolator = android.view.animation.DecelerateInterpolator(1.6f)
            addUpdateListener { seconds = it.animatedValue as Float; invalidate() }
            start()
        }
    }

    override fun onDetachedFromWindow() {
        clock?.cancel(); clock = null
        super.onDetachedFromWindow()
    }

    override fun onLayout(changed: Boolean, left: Int, top: Int, right: Int, bottom: Int) {
        super.onLayout(changed, left, top, right, bottom)
        getLocationOnScreen(location)
        val real = android.graphics.Point()
        @Suppress("DEPRECATION") display?.getRealSize(real)
        val w = if (real.x > 0) real.x else width
        val h = if (real.y > 0) real.y else height
        offsetX = location[0].toFloat(); offsetY = location[1].toFloat()
        if (w.toFloat() != screenWidth || h.toFloat() != screenHeight) {
            screenWidth = w.toFloat(); screenHeight = h.toFloat()
            build(w, h)
        }
    }

    private fun build(w: Int, h: Int) {
        val horizon = h * HORIZON
        sky = LinearGradient(0f, 0f, 0f, horizon,
            intArrayOf(Color.rgb(18, 10, 46), Color.rgb(42, 18, 80), Color.rgb(90, 26, 106), Color.rgb(138, 42, 114)),
            floatArrayOf(0f, 0.55f, 0.86f, 1f), Shader.TileMode.CLAMP)
        glow = RadialGradient(w / 2f, horizon, w * 0.42f,
            intArrayOf(Color.argb(140, 255, 120, 130), Color.argb(56, 255, 72, 138), Color.argb(0, 255, 72, 138)),
            floatArrayOf(0f, 0.35f, 1f), Shader.TileMode.CLAMP)
        sea = LinearGradient(0f, horizon, 0f, h.toFloat(), Color.rgb(34, 16, 64), Color.rgb(9, 10, 32), Shader.TileMode.CLAMP)
        reflection = RadialGradient(w / 2f, horizon, w * 0.30f,
            intArrayOf(Color.argb(90, 255, 110, 140), Color.argb(30, 255, 72, 138), Color.argb(0, 255, 72, 138)),
            floatArrayOf(0f, 0.4f, 1f), Shader.TileMode.CLAMP)
        line = LinearGradient(0f, 0f, w.toFloat(), 0f,
            intArrayOf(Color.argb(0, 255, 120, 170), Color.argb(230, 255, 170, 190), Color.argb(0, 255, 120, 170)),
            null, Shader.TileMode.CLAMP)
        // The same stars every time, so the sky is a place rather than noise.
        val random = java.util.Random(7)
        val unit = w / 1920f
        stars = List(90) {
            Star(random.nextFloat() * w, random.nextFloat() * h * 0.62f, (random.nextFloat() * 1.4f + 0.6f) * unit * 1.6f,
                random.nextFloat() * 6.28f, 0.6f + random.nextFloat() * 1.4f)
        }
    }

    override fun onDraw(canvas: Canvas) {
        if (screenWidth == 0f) return
        val w = screenWidth; val h = screenHeight
        canvas.translate(-offsetX, -offsetY)
        val horizon = h * HORIZON
        val unit = w / 1920f
        // Opaque white under each gradient: a colour left from the grid would make the sky see-through.
        paint.style = Paint.Style.FILL; paint.color = Color.WHITE
        paint.shader = sky; canvas.drawRect(0f, 0f, w, horizon, paint); paint.shader = null
        for (star in stars) {
            val twinkle = 0.5f + 0.5f * sin(seconds * star.speed + star.offset)
            val alpha = (0.35f + 0.45f * twinkle) * (1f - star.y / (h * 0.62f))
            paint.color = Color.argb((alpha * 255).toInt().coerceIn(0, 255), 255, 255, 255)
            canvas.drawCircle(star.x, star.y, star.radius, paint)
        }
        paint.color = Color.WHITE
        paint.shader = glow; canvas.drawRect(0f, 0f, w, horizon, paint)
        paint.shader = sea; canvas.drawRect(0f, horizon, w, h, paint); paint.shader = null

        // The sunset's soft reflection on the still water.
        paint.color = Color.WHITE
        paint.shader = reflection; canvas.drawRect(0f, horizon, w, h, paint); paint.shader = null

        paint.style = Paint.Style.FILL; paint.color = Color.WHITE
        paint.shader = line; canvas.drawRect(0f, horizon - 1.5f * unit, w, horizon + 1.5f * unit, paint); paint.shader = null
    }

    companion object {
        /** Where the horizon sits, as a share of the height. */
        private const val HORIZON = 0.70f
    }
}

/** The short chime as Retro Cove opens, with the logo switching on. Turned off in Settings → Appearance. */
internal object StartupChime {
    private const val PREFS = "startup"
    private const val KEY = "chime"

    /** Kept on the device rather than in the data folder, so it is known before the data folder is opened. */
    fun enabled(context: Context) = context.getSharedPreferences(PREFS, 0).getBoolean(KEY, true)
    fun setEnabled(context: Context, on: Boolean) { context.getSharedPreferences(PREFS, 0).edit().putBoolean(KEY, on).apply() }

    fun play(context: Context) {
        if (!enabled(context)) return
        runCatching {
            MediaPlayer.create(context.applicationContext, R.raw.startup_chime,
                AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_GAME).setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build(),
                context.getSystemService(android.media.AudioManager::class.java).generateAudioSessionId())?.apply {
                setOnCompletionListener { it.release() }
                setOnErrorListener { player, _, _ -> player.release(); true }
                start()
            }
        }
    }
}
