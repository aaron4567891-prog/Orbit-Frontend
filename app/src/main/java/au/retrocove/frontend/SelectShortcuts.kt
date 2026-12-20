package au.retrocove.frontend

import android.app.ActivityManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.Toast

/**
 * Winhanced's Select button shortcuts, in the Controller tab: while a game Orbit launched is in front, Select + Y
 * leaves it for Orbit, and Select + X brings up the keyboard. Android only passes the buttons pressed in
 * another app to an accessibility service, so they work once Orbit's is turned on in Android's settings.
 */
internal object SelectShortcuts {
    const val KEY = "selectShortcuts"
    const val TITLE = "Select button shortcuts"
    const val ABOUT = "Select + Y leaves the game that is running and takes you back to Retro Cove, and Select + X brings up " +
        "the keyboard. Turn this off to leave both to the game."
    const val NEEDS_SERVICE = "Android needs Retro Cove's accessibility service turned on for these: switching this on opens " +
        "that page, where you choose \"Retro Cove controller shortcuts\"."
    /** How long Orbit waits after coming back before closing the game, so it can save as it goes into the background. */
    private const val CLOSE_AFTER_MS = 2500L

    fun enabled(context: Context) = UserDataStore.int(context, KEY, 1) != 0

    /** Whether Android has Orbit's accessibility service turned on, which the shortcuts need. */
    fun serviceOn(context: Context): Boolean {
        val services = Settings.Secure.getString(context.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES) ?: return false
        val ours = ComponentName(context, BackToOrbitService::class.java)
        return services.split(':').any { ComponentName.unflattenFromString(it) == ours }
    }

    /**
     * Brings Orbit back over [game], then asks Android to close the game once it is in the background. Newer Android
     * versions (the Thor's among them) only let an app close its own processes, so there the game stays paused
     * behind Orbit, as when Home is pressed.
     */
    fun endGame(context: Context, game: String) {
        val orbit = context.packageManager.getLaunchIntentForPackage(context.packageName)
            ?.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED)
            ?.putExtra(QUIET_RETURN, true) ?: return
        runCatching { context.startActivity(orbit) }.onFailure { return }
        // The game was left on purpose, however soon, so the session ends here rather than staying open for Orbit's
        // own time to count as play.
        runCatching { GameStats.endSession(context, left = true)?.let { GameStats.forgetProgress(context, it) } }
        Handler(Looper.getMainLooper()).postDelayed({
            runCatching { (context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager).killBackgroundProcesses(game) }
        }, CLOSE_AFTER_MS)
    }

    /** Opens the keyboard on the game's text box: the one being typed in, or else the first on screen. */
    fun showKeyboard(context: Context, root: AccessibilityNodeInfo) {
        val box = root.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)?.takeIf { it.isEditable } ?: firstEditable(root)
        if (box == null) {
            notice(context, "There is nothing to type in here")
            return
        }
        box.performAction(AccessibilityNodeInfo.ACTION_FOCUS)
        box.performAction(AccessibilityNodeInfo.ACTION_CLICK)
    }

    /**
     * A short message over the game. A toast would do, but Android drops an app's toasts when its notifications are
     * turned off, so the accessibility service draws its own.
     */
    private fun notice(context: Context, message: String) {
        val windows = context.getSystemService(Context.WINDOW_SERVICE) as android.view.WindowManager
        val density = context.resources.displayMetrics.density
        val pill = android.widget.TextView(context).apply {
            text = message; textSize = 15f; setTextColor(android.graphics.Color.WHITE)
            setPadding((18 * density).toInt(), (10 * density).toInt(), (18 * density).toInt(), (10 * density).toInt())
            background = android.graphics.drawable.GradientDrawable().apply {
                setColor(android.graphics.Color.argb(225, 32, 32, 36)); cornerRadius = 22 * density
            }
        }
        val params = android.view.WindowManager.LayoutParams(-2, -2,
            android.view.WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            android.view.WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or android.view.WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE,
            android.graphics.PixelFormat.TRANSLUCENT).apply {
            gravity = android.view.Gravity.BOTTOM or android.view.Gravity.CENTER_HORIZONTAL
            y = (48 * density).toInt()
        }
        if (runCatching { windows.addView(pill, params) }.isFailure) {
            Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
            return
        }
        Handler(Looper.getMainLooper()).postDelayed({ runCatching { windows.removeView(pill) } }, 2200L)
    }

    private fun firstEditable(node: AccessibilityNodeInfo, depth: Int = 0): AccessibilityNodeInfo? {
        if (node.isEditable && node.isVisibleToUser) return node
        if (depth > 30) return null
        for (i in 0 until node.childCount) node.getChild(i)?.let { child -> firstEditable(child, depth + 1)?.let { return it } }
        return null
    }
}
