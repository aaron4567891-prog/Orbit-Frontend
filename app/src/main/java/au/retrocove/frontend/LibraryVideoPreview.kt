package au.retrocove.frontend

import android.content.Context
import android.net.Uri
import android.view.animation.DecelerateInterpolator
import android.widget.FrameLayout

/**
 * Holds game videos on both screens while a game list opens, so a clip never starts before the
 * game artwork is showing. Everything runs on the UI thread, including the companion display.
 */
internal object GameVideoGate {
    private val handler = android.os.Handler(android.os.Looper.getMainLooper())
    private val waiting = linkedSetOf<() -> Unit>()
    private val timeout = Runnable { release() }
    var held = false
        private set

    /** Holds videos until [release], or until [limitMs] passes so a clip is never lost. */
    fun hold(limitMs: Long = 2000L) {
        held = true
        handler.removeCallbacks(timeout)
        handler.postDelayed(timeout, limitMs)
    }

    fun release() {
        handler.removeCallbacks(timeout)
        if (!held) return
        held = false
        val ready = waiting.toList()
        waiting.clear()
        ready.forEach { it() }
    }

    fun whenReleased(action: () -> Unit) {
        if (held) waiting += action else action()
    }
}

/** Blend to the next clip on the bottom screen once its first frame is ready. */
internal class LibraryVideoPreview(
    context: Context,
    private val cropToFill: Boolean = false,
    private val audioPriority: Int = 1,
    /** Hold a clip back while it opens on black, so it does not darken the still underneath. */
    private val skipDarkOpening: Boolean = false
) : FrameLayout(context) {
    private val keepFrame = OrbitThemeArtwork.screen(context) == "bottom"
    private var active: GameVideoPreview? = null
    private var held: GameVideoPreview? = null
    private val blendEase = DecelerateInterpolator()
    private var navigationPaused = false
    private var waitingToResume = false
    private var pendingClip: Pair<Uri, Long>? = null
    private var gatedClip: Pair<Uri, Long>? = null
    private val gateReleased: () -> Unit = {
        gatedClip?.let { (uri, delay) ->
            gatedClip = null
            show(uri, delay)
        }
    }
    private val resumePreview = Runnable {
        waitingToResume = false
        if (!navigationPaused) {
            val next = pendingClip
            pendingClip = null
            if (next != null) show(next.first, next.second)
            else active?.setNavigationPaused(false)
        }
    }
    var frameReadyChanged: ((Boolean) -> Unit)? = null

    fun setWheelScrolling(scrolling: Boolean) {
        if (!keepFrame || navigationPaused == scrolling) return
        navigationPaused = scrolling
        removeCallbacks(resumePreview)
        waitingToResume = !scrolling
        if (scrolling) active?.setNavigationPaused(true)
        else postDelayed(resumePreview, 100L)
    }

    fun show(uri: Uri?, delay: Long) {
        if (uri == null) {
            stop()
            return
        }
        if (GameVideoGate.held) {
            gatedClip = uri to delay
            GameVideoGate.whenReleased(gateReleased)
            return
        }
        gatedClip = null
        if (navigationPaused || waitingToResume) {
            pendingClip = uri to delay
            return
        }
        pendingClip = null
        removeCallbacks(resumePreview)
        val current = active
        if (!keepFrame && current != null) {
            current.show(uri, delay)
            return
        }
        active = null
        current?.animate()?.cancel()
        val keepCurrent = current?.hasVisibleFrame == true &&
            (held?.hasVisibleFrame != true || current.alpha >= 0.5f)
        if (keepFrame && keepCurrent && current != null) {
            removeHeld()
            held = current
            current.alpha = 1f
            current.freezeFrame()
        } else if (current != null) {
            removeView(current)
        }

        val next = GameVideoPreview(context, cropToFill, audioPriority, waitForTextureFrame = keepFrame)
        next.skipDarkOpening = skipDarkOpening
        active = next
        next.frameReadyChanged = { ready ->
            if (active === next) {
                if (ready) blendTo(next)
                updateFrameVisibility()
            } else if (held === next) {
                updateFrameVisibility()
            }
        }
        next.playbackFailed = {
            if (active === next) {
                removeHeld()
                updateFrameVisibility()
            }
        }
        next.playbackInterrupted = next.playbackFailed
        addView(next, LayoutParams(-1, -1))
        next.show(uri, delay)
    }

    private fun blendTo(next: GameVideoPreview) {
        if (!keepFrame) {
            removeHeld()
            return
        }
        val previous = held
        if (previous?.hasVisibleFrame != true) {
            removeHeld()
        }
        // Fade in over the held video frame or the existing artwork when there is no clip.
        next.alpha = 0f
        next.animate().alpha(1f).setDuration(140L).setInterpolator(blendEase).withEndAction {
            if (active === next && held === previous) removeHeld()
        }.start()
    }

    private fun updateFrameVisibility() {
        frameReadyChanged?.invoke(active?.hasVisibleFrame == true || held?.hasVisibleFrame == true)
    }

    private fun removeHeld() {
        val previous = held ?: return
        held = null
        previous.animate().cancel()
        removeView(previous)
    }

    fun fadeOut() {
        pendingClip = null
        gatedClip = null
        removeCallbacks(resumePreview)
        val current = active
        val outgoing = current?.takeIf { it.hasVisibleFrame && (held?.hasVisibleFrame != true || it.alpha >= 0.5f) }
            ?: held?.takeIf { it.hasVisibleFrame }
        if (outgoing == null) {
            stop()
            return
        }
        active = null
        if (held !== outgoing) removeHeld()
        held = outgoing
        if (current != null && current !== outgoing) removeView(current)
        outgoing.animate().cancel()
        outgoing.freezeFrame()
        outgoing.animate().alpha(0f).setDuration(140L).setInterpolator(blendEase).withEndAction {
            if (active == null && held === outgoing) {
                removeHeld()
                updateFrameVisibility()
            }
        }.start()
    }

    fun stop() {
        pendingClip = null
        gatedClip = null
        removeCallbacks(resumePreview)
        waitingToResume = false
        val current = active
        active = null
        current?.animate()?.cancel()
        if (current != null) removeView(current)
        removeHeld()
        updateFrameVisibility()
    }

    override fun onDetachedFromWindow() {
        stop()
        super.onDetachedFromWindow()
    }
}
