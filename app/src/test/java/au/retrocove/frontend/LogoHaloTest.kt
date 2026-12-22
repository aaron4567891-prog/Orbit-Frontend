package au.retrocove.frontend

import org.junit.Assert.assertEquals
import org.junit.Test

class LogoHaloTest {
    @Test fun onlyGreyOrBlackLogosAreRecoloured() {
        assertEquals(true, LogoHalo.isDarkMonochrome(0.02f, 0.2f))   // black wordmark
        assertEquals(true, LogoHalo.isDarkMonochrome(0.02f, 0.65f))  // light grey wordmark (PSP)
        assertEquals(false, LogoHalo.isDarkMonochrome(0.02f, 0.9f))  // white wordmark
        assertEquals(false, LogoHalo.isDarkMonochrome(0.6f, 0.2f))   // dark red or blue logo
        assertEquals(false, LogoHalo.isDarkMonochrome(0.1f, 0.37f, 0.29f))  // black-and-white (Sega CD)
    }

    @Test fun aLogoWithNoVisiblePixelsHasNoSaturation() {
        assertEquals(0f, LogoHalo.saturation(IntArray(16)), 0f)
    }

    @Test fun onlyDarkSingleToneLogosAreLightened() {
        assertEquals(0f, LogoHalo.lift(0.5f, 0.05f), 0f)    // shows already
        assertEquals(0f, LogoHalo.lift(0.2f, 0.4f), 0f)     // has light parts of its own
        assertEquals(0.3125f, LogoHalo.lift(0.2f, 0.05f), 0.001f)  // Game Boy's navy
    }
}
