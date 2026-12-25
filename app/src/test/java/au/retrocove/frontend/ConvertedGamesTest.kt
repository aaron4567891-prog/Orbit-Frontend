package au.retrocove.frontend

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ConvertedGamesTest {
    private val base = "content://docs/tree/primary%3AROMs%2Fpsx/document/primary%3AROMs%2Fpsx%2F"
    private fun game(name: String) = RomRecord(name.substringBeforeLast('.'), base + name, name)
    private fun key(name: String) = ScraperClient.gameKey(base + name)

    @Test fun findsTheOldFileOfAConvertedGame() {
        val games = listOf(game("chrono.pbp"), game("spyro.chd"), game("new.pbp"))
        val found = ConvertedGames.find(games, setOf(key("chrono.m3u"), key("spyro.chd"), key("other.m3u")), listOf("m3u", "chd", "pbp"))
        assertEquals(mapOf(base + "chrono.m3u" to base + "chrono.pbp"), found)
    }

    @Test fun leavesGamesStillThereOrWithArtworkOfTheirOwn() {
        val extensions = listOf("m3u", "chd", "pbp")
        assertTrue(ConvertedGames.find(listOf(game("a.pbp"), game("a.chd")), setOf(key("a.chd")), extensions).isEmpty())
        assertTrue(ConvertedGames.find(listOf(game("a.pbp")), setOf(key("a.chd"), key("a.pbp")), extensions).isEmpty())
    }

    @Test fun settingsFollowTheGame() {
        val old = base + "chrono.m3u"; val new = base + "chrono.pbp"
        val entries = CustomCollections.encode(listOf(CustomCollections.Collection("recentGames", "recentGames",
            listOf(CustomCollections.Entry("psx", new, "Chrono"), CustomCollections.Entry("psx", old, "Chrono"), CustomCollections.Entry("psx", base + "b.chd", "B")))))
        val settings = JSONObject().put("gameArtwork", JSONObject().put("psx/${key("chrono.m3u")}/top/covers", "artwork/x.jpg"))
            .put("library", JSONObject().put("recentGames", entries.toString())
                .put("playTime", JSONObject().put("psx/${key("chrono.m3u")}", JSONObject().put("seconds", 103)).toString()))
        val moved = UserDataStore.movedSettings(settings, mapOf(old to new))!!
        assertEquals("artwork/x.jpg", moved.getJSONObject("gameArtwork").getString("psx/${key("chrono.pbp")}/top/covers"))
        val library = moved.getJSONObject("library")
        assertEquals(103, JSONObject(library.getString("playTime")).getJSONObject("psx/${key("chrono.pbp")}").getInt("seconds"))
        assertEquals(listOf(new, base + "b.chd"),
            CustomCollections.decode(org.json.JSONArray(library.getString("recentGames"))).single().games.map { it.uri })
        assertNull(UserDataStore.movedSettings(settings, mapOf(base + "z.m3u" to base + "z.pbp")))
    }
}
