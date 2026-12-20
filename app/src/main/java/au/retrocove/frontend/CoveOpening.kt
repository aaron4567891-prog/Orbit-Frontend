package au.retrocove.frontend

import android.content.Context
import android.graphics.Color
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.ViewTreeObserver
import android.view.animation.PathInterpolator
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView

/**
 * Retro Cove's full opening, as the welcome plays it on a first start: on the cove's night sky the TV switches on in
 * the middle of the screen, then rises into place as "Retro Cove" writes itself in under it and the tagline follows.
 * It covers the whole screen while it plays; [leave] fades it away to whatever is under it.
 */
internal class CoveOpening(context: Context) : FrameLayout(context) {
    companion object {
        /** How long the TV takes to switch on. */
        const val SWITCH_ON = 1300L
        /** From the start until everything has risen into place and rested a moment. */
        const val LENGTH = SWITCH_ON + 2200L
        private val MUTED = Color.rgb(184, 178, 208)
    }

    private val density = resources.displayMetrics.density
    private fun dp(value: Int) = (value * density).toInt()
    private val logo = CoveLogoView(context)
    /** The frame that moves the logo, so the logo's own switch-on can fade and grow it as well. */
    private val mark = FrameLayout(context).apply { addView(logo, LayoutParams(-1, -1)) }
    private val title = CoveTitleView(context, "Retro Cove", 40f)
    private val tagline = TextView(context).apply {
        text = "All your games, old and new, in one cosy place."
        textSize = 18f; setTextColor(MUTED); gravity = Gravity.CENTER
    }
    private var leaving = false
    /** True while it is still moving; after that it only waits to [leave]. */
    var playing = true
        private set

    init {
        // Nothing under it can be touched while it shows.
        isClickable = true
        addView(CoveSkyView(context, moveFor = SWITCH_ON), LayoutParams(-1, -1))
        val column = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL
            addView(mark, LinearLayout.LayoutParams(dp(104), dp(104)))
            addView(title, LinearLayout.LayoutParams(-2, -2))
            addView(tagline, LinearLayout.LayoutParams(-2, -2))
        }
        // Lifted a little, where the welcome's logo and title sit above its button.
        addView(column, LayoutParams(-2, -2, Gravity.CENTER).apply { bottomMargin = dp(56) })
        title.visibility = View.INVISIBLE
        tagline.alpha = 0f
    }

    /** Plays the opening once it is on screen; [ended] runs when everything has risen into place. */
    fun play(ended: () -> Unit = {}) {
        viewTreeObserver.addOnPreDrawListener(object : ViewTreeObserver.OnPreDrawListener {
            override fun onPreDraw(): Boolean {
                if (mark.width == 0) return true
                viewTreeObserver.removeOnPreDrawListener(this)
                // The TV starts in the middle of the screen, as large as the logo screen's.
                val at = IntArray(2); mark.getLocationOnScreen(at)
                val mine = IntArray(2); getLocationOnScreen(mine)
                mark.translationX = mine[0] + width / 2f - (at[0] + mark.width / 2f)
                mark.translationY = mine[1] + height / 2f - (at[1] + mark.height / 2f)
                mark.scaleX = dp(140).toFloat() / mark.width; mark.scaleY = mark.scaleX
                // The rise follows straight on from the switch-on, timed from it, so a slow first frame cannot overlap them.
                logo.powerOn(SWITCH_ON, layer = false) { if (isAttachedToWindow && !leaving) rise(ended) }
                return true
            }
        })
    }

    private fun rise(ended: () -> Unit) {
        val ease = PathInterpolator(0.33f, 0f, 0.15f, 1f)
        title.visibility = View.VISIBLE
        title.write(duration = 1500L, delay = 380L)
        mark.animate().translationX(0f).translationY(0f).scaleX(1f).scaleY(1f)
            .setStartDelay(120L).setDuration(950L).setInterpolator(ease).start()
        tagline.translationY = dp(14).toFloat()
        tagline.animate().alpha(1f).translationY(0f).setStartDelay(1150L).setDuration(480L).setInterpolator(ease).start()
        postDelayed({ playing = false; if (isAttachedToWindow && !leaving) ended() }, LENGTH - SWITCH_ON)
    }

    /** Fades away to whatever is under it, then takes itself off the screen; [gone] runs once it has. */
    fun leave(gone: () -> Unit = {}) {
        if (leaving) return
        leaving = true
        animate().alpha(0f).setStartDelay(0L).setDuration(400L).withEndAction {
            (parent as? ViewGroup)?.removeView(this)
            gone()
        }.start()
    }
}
