package au.retrocove.frontend

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.LocalDateTime
import java.time.ZoneId
import java.util.Locale

class GameStatsTest {
    private val zone = ZoneId.of("Australia/Sydney")
    private fun at(year: Int, month: Int, day: Int, hour: Int = 12) =
        LocalDateTime.of(year, month, day, hour, 0).atZone(zone).toInstant().toEpochMilli()

    @Test
    fun durationsReadNaturally() {
        assertEquals("0 min", GameStats.duration(59))
        assertEquals("45 min", GameStats.duration(45 * 60))
        assertEquals("1 h", GameStats.duration(60 * 60))
        assertEquals("3 h 20 min", GameStats.duration(3 * 3600 + 20 * 60))
        // Long totals drop the minutes.
        assertEquals("14 h", GameStats.duration(14 * 3600 + 25 * 60))
    }

    @Test
    fun lastPlayedCountsCalendarDays() {
        val now = at(2026, 12, 18, 9)
        assertEquals("today", GameStats.lastPlayed(at(2026, 12, 18, 1), now, zone))
        // Late last night is yesterday, even though it was under a day ago.
        assertEquals("yesterday", GameStats.lastPlayed(at(2026, 12, 17, 23), now, zone))
        assertEquals("4 days ago", GameStats.lastPlayed(at(2026, 12, 14), now, zone))
        val previous = Locale.getDefault()
        Locale.setDefault(Locale.UK)
        try {
            assertEquals("2 Dec", GameStats.lastPlayed(at(2026, 12, 2), now, zone))
            assertEquals("2 Dec 2025", GameStats.lastPlayed(at(2025, 12, 2), now, zone))
        } finally {
            Locale.setDefault(previous)
        }
    }

    @Test
    fun summaryLeavesOutWhatIsUnknown() {
        val now = at(2026, 12, 18)
        assertNull(GameStats.playSummary(null, now, zone))
        assertEquals("Last played today", GameStats.playSummary(GameStats.Play(30, at(2026, 12, 18, 10)), now, zone))
        assertEquals("Played 2 h · Last played yesterday",
            GameStats.playSummary(GameStats.Play(2 * 3600, at(2026, 12, 17)), now, zone))
        assertNull(GameStats.playSummary(GameStats.Play(0, 0), now, zone))
    }
}
