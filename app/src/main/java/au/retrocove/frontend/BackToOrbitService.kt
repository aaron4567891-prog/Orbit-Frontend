package au.retrocove.frontend

import android.accessibilityservice.AccessibilityService
import android.content.Context
import android.view.KeyEvent
import android.view.accessibility.AccessibilityEvent

/**
 * Orbit's controller shortcuts in other apps: Select + Y and Select + X while a game Orbit launched is in front
 * ([SelectShortcuts]), and an optional physical Back shortcut, scoped to an external app on the bottom display.
 */
class BackToOrbitService:AccessibilityService() {
    private val captured=mutableSetOf<Int>()
    /** Whether Select is held. It still reaches the game; only the button pressed with it is kept from the game. */
    private var selectHeld=false
    /** After Select + Y, Orbit is in front when Select is let go, and Select alone opens its system settings. */
    private var keepSelectRelease=false
    override fun onAccessibilityEvent(event:AccessibilityEvent?) {
        if(event?.eventType==AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED && event.packageName=="android" &&
            event.className?.contains("Resolver")==true)homeChooser.check()
    }
    override fun onServiceConnected() {
        super.onServiceConnected()
        // After a restart the chooser can be up before this service starts.
        homeChooser.check()
    }
    override fun onInterrupt() { captured.clear(); selectHeld=false; keepSelectRelease=false }
    private val homeChooser=HomeChooserAnswer(this)
    override fun onKeyEvent(event:KeyEvent):Boolean {
        if(selectShortcut(event))return true
        if(event.keyCode !in listOf(KeyEvent.KEYCODE_BACK,KeyEvent.KEYCODE_BUTTON_B))return false
        val key=event.keyCode
        if(event.action==KeyEvent.ACTION_UP && captured.remove(key)) {
            if(!event.isCanceled)DualScreenCoordinator.returnBottomToFrontend()
            return true
        }
        if(event.action!=KeyEvent.ACTION_DOWN)return false
        if(key in captured)return true
        if(!enabled(this) || android.os.Build.VERSION.SDK_INT<30)return false
        val display=DualScreenCoordinator.bottomDisplay() ?: return false
        // Android tells us the active input window; do not infer focus from a visible app.
        val root=rootInActiveWindow ?: return false
        val windowId=root.windowId
        val owner=root.packageName?.toString()
        @Suppress("DEPRECATION")
        root.recycle()
        if(owner==null || owner==packageName || owner=="com.android.systemui")return false
        val byDisplay=windowsOnAllDisplays
        var activeDisplay:Int?=null
        for(i in 0 until byDisplay.size()) {
            if(byDisplay.valueAt(i).any { it.id==windowId && it.isFocused && it.type==android.view.accessibility.AccessibilityWindowInfo.TYPE_APPLICATION }) {
                activeDisplay=byDisplay.keyAt(i);break
            }
        }
        if(activeDisplay!=display)return false
        captured.add(key)
        return true
    }
    private fun selectShortcut(event:KeyEvent):Boolean {
        val key=event.keyCode
        if(key==KeyEvent.KEYCODE_BUTTON_SELECT) {
            selectHeld=event.action==KeyEvent.ACTION_DOWN
            if(event.action==KeyEvent.ACTION_UP && keepSelectRelease) { keepSelectRelease=false; return true }
            return false
        }
        if(key!=KeyEvent.KEYCODE_BUTTON_Y && key!=KeyEvent.KEYCODE_BUTTON_X)return false
        // The release of a shortcut's button is kept from the game too, as its press was.
        if(event.action==KeyEvent.ACTION_UP)return captured.remove(key)
        if(event.action!=KeyEvent.ACTION_DOWN)return false
        if(key in captured)return true
        if(!selectHeld)return false
        if(!SelectShortcuts.enabled(this) || !GameStats.playing(this))return false
        val root=gameWindow() ?: return false
        val owner=root.packageName.toString()
        captured.add(key)
        if(key==KeyEvent.KEYCODE_BUTTON_Y) { keepSelectRelease=true; SelectShortcuts.endGame(this,owner) } else SelectShortcuts.showKeyboard(this,root)
        return true
    }
    /**
     * The game's window. With two screens the active window can be Orbit's companion screen rather than the game, so
     * this looks for the app window in front on each screen that is not Orbit's own, preferring the active one.
     */
    private fun gameWindow():android.view.accessibility.AccessibilityNodeInfo? {
        fun game(root:android.view.accessibility.AccessibilityNodeInfo?)=root?.takeIf {
            val owner=it.packageName?.toString()
            owner!=null && owner!=packageName && owner!="com.android.systemui"
        }
        game(rootInActiveWindow)?.let { return it }
        if(android.os.Build.VERSION.SDK_INT<30)return null
        val byDisplay=windowsOnAllDisplays
        val windows=(0 until byDisplay.size()).flatMap { byDisplay.valueAt(it) }
            .filter { it.type==android.view.accessibility.AccessibilityWindowInfo.TYPE_APPLICATION }
        return windows.sortedByDescending { (if(it.isActive)2 else 0)+(if(it.isFocused)1 else 0) }
            .firstNotNullOfOrNull { window -> game(window.root)?.takeIf { window.isFocused || window.isActive } }
    }
    companion object {
        fun enabled(context:Context)=context.getSharedPreferences("back_to_orbit",0).getBoolean("enabled",true)
    }
}
