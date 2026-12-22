package au.retrocove.frontend

import org.junit.Assert.assertEquals
import org.junit.Test

class HomeOrderTest {
    @Test fun movedTilesKeepTheirPlaceAndNewOnesFollowTheirNeighbour() {
        assertEquals(listOf("a", "b", "c"), GlowHomeView.arrange(emptyList(), listOf("a", "b", "c")))
        // Moved by the player, with one that has gone and one that is new.
        assertEquals(listOf("c", "d", "a", "b"), GlowHomeView.arrange(listOf("c", "gone", "a", "b"), listOf("a", "b", "c", "d")))
    }
}
