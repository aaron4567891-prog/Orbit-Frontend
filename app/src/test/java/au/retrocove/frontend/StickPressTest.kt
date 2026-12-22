package au.retrocove.frontend

import android.view.KeyEvent
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class StickPressTest {
    @Test fun onlyTheRightStickIsIgnored() {
        assertTrue(StickPress.ignored(KeyEvent.KEYCODE_BUTTON_THUMBR))
        for (key in listOf(KeyEvent.KEYCODE_BUTTON_A, KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_BUTTON_THUMBL))
            assertFalse(StickPress.ignored(key))
    }
}
