package au.retrocove.frontend

import android.app.Activity
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.drawable.Drawable
import android.view.Choreographer
import android.view.View
import android.view.ViewGroup
import java.lang.ref.WeakReference
import java.util.Calendar
import kotlin.math.sin
import kotlin.random.Random

/**
 * Ember's holiday snow: from December 5 to January 5, snow falls over Orbit's screen. It is drawn over the whole
 * window (or the full-screen page in front of it), stops while a game is being played (when Orbit is no longer in
 * front), and can be turned off in General settings.
 */
internal object HolidaySnow {
    const val KEY = "holidaySnow"
    const val TITLE = "Holiday snow"
    const val ABOUT = "Snow falls over Retro Cove from December 5 through January 5. It stops while you play."

    fun enabled(activity: Activity) = UserDataStore.int(activity, KEY, 1) != 0

    /** Whether today falls in the snowy season, December 5 to January 5. */
    fun inSeason(now: Calendar = Calendar.getInstance()): Boolean {
        val month = now.get(Calendar.MONTH); val day = now.get(Calendar.DAY_OF_MONTH)
        return month == Calendar.DECEMBER && day >= 5 || month == Calendar.JANUARY && day <= 5
    }

    private var snow: Snow? = null

    /** Full-screen windows open over Orbit's own, newest last; the snow falls in front of the top one. */
    private val covers = ArrayList<WeakReference<ViewGroup>>()
    private val watched = java.util.WeakHashMap<View, Boolean>()

    /**
     * Lets the snow fall over [window] while it is open, as it is a full-screen page (settings or search) drawn over
     * Orbit's own window, which would otherwise hide the snow.
     */
    fun cover(window: android.view.Window?) {
        val decor = window?.decorView as? ViewGroup ?: return
        if (watched.put(decor, true) != null) return
        decor.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(view: View) {
                covers.removeAll { it.get().let { held -> held == null || held === view } }
                covers += WeakReference(decor)
                snow?.let(::place)
            }
            override fun onViewDetachedFromWindow(view: View) {
                covers.removeAll { it.get().let { held -> held == null || held === view } }
                snow?.let(::place)
            }
        })
    }

    private fun place(snow: Snow) = snow.moveTo(covers.lastOrNull { it.get()?.isAttachedToWindow == true }?.get() ?: snow.base)

    /**
     * Starts or stops the snow on [activity]'s window to suit the look, the setting, the date and whether Orbit is
     * in front ([resumed]).
     */
    fun update(activity: Activity, resumed: Boolean) {
        val host = activity.window?.decorView as? ViewGroup ?: return
        val wanted = resumed && OrbitPalette.glass && enabled(activity) && inSeason()
        val current = snow?.takeIf { it.base === host }
        if (!wanted) { current?.stop(); return }
        (current ?: Snow(host).also { made -> snow?.remove(); snow = made; place(made) }).start()
    }

    /** Takes the snow off [activity]'s window altogether, as when the activity goes. */
    fun remove(activity: Activity) {
        val host = activity.window?.decorView ?: return
        snow?.takeIf { it.base === host }?.let { it.remove(); snow = null }
    }

    private class Flake(var x: Float, var y: Float, var radius: Float, var speed: Float, var phase: Float, var sway: Float, var alpha: Int)

    /** Snow over Orbit's window ([base]), drawn in front of whichever window ([host]) is on top. */
    private class Snow(val base: ViewGroup) : Drawable(), Choreographer.FrameCallback {
        var host: ViewGroup = base
            private set
        private val density = base.resources.displayMetrics.density
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE }
        private val flakes = ArrayList<Flake>()
        private var running = false
        private var last = 0L
        private var added = false
        private val sizer = View.OnLayoutChangeListener { _, l, t, r, b, _, _, _, _ -> setBounds(0, 0, r - l, b - t) }

        fun start() {
            if (!added) {
                setBounds(0, 0, host.width, host.height)
                host.overlay.add(this)
                host.addOnLayoutChangeListener(sizer)
                added = true
            }
            if (running) return
            running = true
            last = 0L
            Choreographer.getInstance().postFrameCallback(this)
        }

        /** Carries the snow, flakes and all, to the front of [window]. */
        fun moveTo(window: ViewGroup) {
            if (window === host) return
            val shown = added
            if (shown) { host.overlay.remove(this); host.removeOnLayoutChangeListener(sizer); added = false }
            host = window
            if (shown) {
                setBounds(0, 0, host.width, host.height)
                host.overlay.add(this)
                host.addOnLayoutChangeListener(sizer)
                added = true
            }
        }

        fun stop() {
            if (!running) return
            running = false
            Choreographer.getInstance().removeFrameCallback(this)
            // The flakes stay where they hung, so the snow picks up again where it left off.
        }

        fun remove() {
            stop()
            if (added) { host.overlay.remove(this); host.removeOnLayoutChangeListener(sizer); added = false }
        }

        private fun newFlake(width: Float, height: Float, anywhere: Boolean): Flake {
            val radius = (0.9f + Random.nextFloat() * Random.nextFloat() * 2.6f) * density
            return Flake(
                x = Random.nextFloat() * width,
                y = if (anywhere) Random.nextFloat() * height else -radius - Random.nextFloat() * height * 0.1f,
                radius = radius,
                // Larger flakes are nearer, so they fall a little faster.
                speed = (22f + radius / density * 12f + Random.nextFloat() * 18f) * density,
                phase = Random.nextFloat() * 6.283f,
                sway = (6f + Random.nextFloat() * 14f) * density,
                alpha = 150 + Random.nextInt(105))
        }

        override fun doFrame(frameTimeNanos: Long) {
            if (!running) return
            Choreographer.getInstance().postFrameCallback(this)
            val w = bounds.width().toFloat(); val h = bounds.height().toFloat()
            if (w <= 0f || h <= 0f) return
            val dt = if (last == 0L) 0f else ((frameTimeNanos - last) / 1e9f).coerceIn(0f, 0.05f)
            last = frameTimeNanos
            // About one flake for every 110 by 110 dp of screen.
            val wanted = ((w / density) * (h / density) / 12000f).toInt().coerceIn(40, 140)
            while (flakes.size < wanted) flakes += newFlake(w, h, anywhere = true)
            for (flake in flakes) {
                flake.y += flake.speed * dt
                flake.phase += dt * 1.3f
                flake.x += sin(flake.phase) * flake.sway * dt
                if (flake.y - flake.radius > h || flake.x < -20f * density || flake.x > w + 20f * density) respawn(flake, w, h)
            }
            invalidateSelf()
        }

        private fun respawn(flake: Flake, w: Float, h: Float) {
            val fresh = newFlake(w, h, anywhere = false)
            flake.x = fresh.x; flake.y = fresh.y; flake.radius = fresh.radius; flake.speed = fresh.speed
            flake.phase = fresh.phase; flake.sway = fresh.sway; flake.alpha = fresh.alpha
        }

        override fun draw(canvas: Canvas) {
            for (flake in flakes) {
                paint.alpha = flake.alpha
                canvas.drawCircle(flake.x, flake.y, flake.radius, paint)
            }
            paint.alpha = 255
        }

        override fun setAlpha(alpha: Int) = Unit
        override fun setColorFilter(colorFilter: ColorFilter?) = Unit
        @Deprecated("Deprecated in Java") override fun getOpacity() = PixelFormat.TRANSLUCENT
    }
}
