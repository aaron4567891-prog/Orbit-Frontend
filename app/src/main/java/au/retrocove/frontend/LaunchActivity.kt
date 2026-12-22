package au.retrocove.frontend

import android.app.Activity
import android.os.Bundle

/**
 * The app icon. While Retro Cove is the Home app it goes to the one Home copy, as NeoStation's does, rather than
 * starting a second copy beside it; otherwise it opens Retro Cove as an ordinary app.
 */
class LaunchActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val home = HomeRole.homeOpensOrbit(this)
        runCatching {
            startActivity(HomeRole.mainIntent(this).apply { intent.extras?.let(::putExtras) })
            overridePendingTransition(0, 0)
        }
        // Retro Cove opened as an ordinary app shares this task, so only the Home case takes the task with it.
        if (home) finishAndRemoveTask() else finish()
    }
}
