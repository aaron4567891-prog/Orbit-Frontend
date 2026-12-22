package au.retrocove.frontend

import android.view.KeyEvent

/**
 * Pressing in the right thumbstick does nothing in Retro Cove. Left unhandled, Android turns it into a press of the
 * selected item, so a thumb resting on the stick kept opening the settings.
 */
internal object StickPress {
    fun ignored(event: KeyEvent) = ignored(event.keyCode)
    fun ignored(keyCode: Int) = keyCode == KeyEvent.KEYCODE_BUTTON_THUMBR
}
