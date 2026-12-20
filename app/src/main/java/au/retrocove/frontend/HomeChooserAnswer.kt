package au.retrocove.frontend

import android.accessibilityservice.AccessibilityService
import android.os.Handler
import android.os.Looper
import android.view.accessibility.AccessibilityNodeInfo

/**
 * Answers Android's "Select a home app" box for the player when Orbit is already their chosen home app.
 *
 * Some handhelds (the AYN Thor among them) forget which app the Home button opens each time they restart, while
 * Orbit stays the home app the player chose. Android then asks again on every Home press. When that happens, this
 * picks Orbit and Always in the box, as the player would, so the choice sticks until the next restart. It acts only
 * while Orbit holds the home role, so a player who has picked another home app is never overruled.
 */
internal class HomeChooserAnswer(private val service: AccessibilityService) {
    private val handler = Handler(Looper.getMainLooper())
    private var attempts = 0
    private var pending = false

    fun check() {
        if (pending) return
        if (!HomeRole.holdsRole(service) || HomeRole.homeOpensOrbit(service)) return
        pending = true
        attempts = 0
        handler.postDelayed(::answer, 250)
    }

    private fun answer() {
        val chooser = chooserWindow()
        if (chooser == null || !HomeRole.holdsRole(service) || HomeRole.homeOpensOrbit(service)) {
            // Not up yet after a restart: look again a few times, then leave it.
            if (chooser == null && ++attempts < 12 && !HomeRole.homeOpensOrbit(service)) handler.postDelayed(::answer, 500)
            else pending = false
            return
        }
        val always = chooser.find("android:id/button_always") ?: chooser.findText("Always")
        if (always != null && always.isEnabled) {
            always.performAction(AccessibilityNodeInfo.ACTION_CLICK)
            pending = false
            return
        }
        // Orbit is chosen first; Always becomes available once it is.
        val label = service.applicationInfo.loadLabel(service.packageManager).toString()
        val orbit = chooser.findText(label)?.let(::clickable)
        if (orbit == null || ++attempts > 12) { pending = false; return }
        orbit.performAction(AccessibilityNodeInfo.ACTION_CLICK)
        handler.postDelayed(::answer, 300)
    }

    /** The resolver box Android shows for the Home button, on whichever screen it is. */
    private fun chooserWindow(): AccessibilityNodeInfo? {
        val roots = buildList {
            service.rootInActiveWindow?.let(::add)
            if (android.os.Build.VERSION.SDK_INT >= 30) {
                val byDisplay = service.windowsOnAllDisplays
                for (i in 0 until byDisplay.size()) byDisplay.valueAt(i).mapNotNullTo(this) { it.root }
            } else service.windows.mapNotNullTo(this) { it.root }
        }
        return roots.firstOrNull { it.packageName == "android" && (it.find("android:id/resolver_list") != null ||
            it.find("android:id/button_always") != null) }
    }

    private fun AccessibilityNodeInfo.find(id: String) = findAccessibilityNodeInfosByViewId(id).firstOrNull()
    private fun AccessibilityNodeInfo.findText(text: String) =
        findAccessibilityNodeInfosByText(text).firstOrNull { it.text?.toString().equals(text, ignoreCase = true) }

    private fun clickable(node: AccessibilityNodeInfo): AccessibilityNodeInfo? {
        var at: AccessibilityNodeInfo? = node
        while (at != null && !at.isClickable) at = at.parent
        return at
    }
}
