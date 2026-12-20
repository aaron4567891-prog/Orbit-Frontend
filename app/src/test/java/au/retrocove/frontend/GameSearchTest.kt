package au.retrocove.frontend

import org.junit.Assert.assertEquals
import org.junit.Test

class GameSearchTest {
    private val titles = listOf("Super Mario World", "Mario Kart 64", "Dr. Mario", "Primarion", "Zelda")

    @Test fun titlesThatStartWithTheQueryComeFirstThenWordsThenTheRest() {
        assertEquals(listOf("Mario Kart 64", "Dr. Mario", "Super Mario World", "Primarion"),
            GameSearch.rank(titles, " mario ") { it })
    }

    @Test fun anEmptyQueryListsEverythingByName() {
        assertEquals(titles.sortedBy { it.lowercase() }, GameSearch.rank(titles, "") { it })
    }

    @Test fun nothingMatchesAQueryNoTitleContains() {
        assertEquals(emptyList<String>(), GameSearch.rank(titles, "metroid") { it })
    }
}
