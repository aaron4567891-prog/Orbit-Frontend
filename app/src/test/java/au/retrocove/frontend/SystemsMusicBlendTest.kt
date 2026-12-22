package au.retrocove.frontend

import org.junit.Assert.assertEquals
import org.junit.Test

class SystemsMusicBlendTest {
    @Test fun theNextRoundOpensJustBeforeTheBlendIsDue() {
        assertEquals(533_412L, SystemsMusic.blendWait(540_912))
        assertEquals(0L, SystemsMusic.blendWait(3_000))
    }

    @Test fun theBlendEndsBeforeTheTrackDoes() {
        assertEquals(6_000L, SystemsMusic.blendLength(7_400))
        assertEquals(2_800L, SystemsMusic.blendLength(3_000))
        assertEquals(260L, SystemsMusic.blendLength(100))
    }
}
