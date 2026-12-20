package au.retrocove.frontend

import android.app.Activity
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Display

/**
 * Keeps Orbit's music on Thor's normal media volume.
 *
 * Thor gives apps with a window on the bottom screen a separate bottom-screen volume, which the volume buttons do
 * not change. Its GameAssistant makes an exception for the app holding audio focus, if Thor recorded that request
 * against the top screen. Thor records whichever screen most recently changed its focused app, and Orbit always
 * has a window on the bottom screen: after waking, starting, or closing an app on the bottom screen, that window is
 * the latest, so the music's request is recorded against the bottom screen and the volume buttons stop working.
 *
 * When that may have happened, a window that closes at once is opened on the top screen, so the top screen becomes
 * the latest, and the music asks for audio focus again.
 */
internal object ThorAudioFocus {
    private val isThor = Build.MANUFACTURER.equals("AYN", ignoreCase = true) &&
        Build.MODEL.contains("Thor", ignoreCase = true)
    private val handler = Handler(Looper.getMainLooper())
    /** Orbit's bottom-screen window may be the latest focus Thor reported to its audio service. */
    private var bottomReportedLast = false
    /** A bounce has run; ask for audio focus again once the top screen has focus. */
    private var refocusPending = false
    private val bounce = Runnable { bounceNow() }

    /** An Orbit window on the bottom screen resumed. */
    fun bottomScreenResumed() {
        if (!isThor) return
        bottomReportedLast = true
        if (SystemsMusic.anyHoldsFocus()) schedule()
    }

    /** The Systems music has just been given audio focus. */
    fun musicGainedFocus() {
        if (isThor && bottomReportedLast) schedule()
    }

    /** An Orbit window on the top screen gained focus. */
    fun topScreenFocused() {
        if (!refocusPending) return
        refocusPending = false
        SystemsMusic.refocusAll()
    }

    private fun schedule() {
        handler.removeCallbacks(bounce)
        // Let both screens finish resuming first, so the bounce is the last change Thor sees.
        handler.postDelayed(bounce, 500L)
    }

    private fun bounceNow() {
        if (!SystemsMusic.anyHoldsFocus()) return
        val top = DualScreenCoordinator.frontendOn(Display.DEFAULT_DISPLAY) ?: return
        bottomReportedLast = false
        refocusPending = true
        runCatching {
            top.startActivity(Intent(top, FocusBounceActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NO_ANIMATION))
            top.overridePendingTransition(0, 0)
        }.onFailure { refocusPending = false }
    }
}

/** Opens and closes at once on the top screen; see [ThorAudioFocus]. */
class FocusBounceActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        overridePendingTransition(0, 0)
    }

    override fun onResume() {
        super.onResume()
        // It must become the focused app for a moment, so it closes once resumed rather than in onCreate.
        finish()
        overridePendingTransition(0, 0)
    }
}
