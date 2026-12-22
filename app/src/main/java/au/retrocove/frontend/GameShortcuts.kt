package au.retrocove.frontend

import android.content.Context
import org.json.JSONArray

/**
 * Recently played games and favourites. Each shows as a tile at the front of the Systems screen once it has
 * a game in it, and opens a list of those games.
 */
internal object GameShortcuts {
    private const val SECTION = "library"
    private const val RECENT_KEY = "recentGames"
    private const val FAVOURITES_KEY = "favouriteGames"
    private const val RECENT_ID = "orbit-tile-recent"
    private const val FAVOURITES_ID = "orbit-tile-favourites"
    private const val MAX_RECENT = 20

    private fun read(key: String): List<CustomCollections.Entry> {
        val saved = UserDataStore.cachedString(SECTION, key) ?: return emptyList()
        // Stored as one collection, so a damaged entry is skipped rather than losing the list.
        return runCatching { CustomCollections.decode(JSONArray(saved)).firstOrNull()?.games }.getOrNull().orEmpty()
    }

    private fun write(context: Context, key: String, games: List<CustomCollections.Entry>) {
        val data = CustomCollections.encode(listOf(CustomCollections.Collection(key, key, games)))
        UserDataStore.put(context, SECTION, key, if (games.isEmpty()) null else data.toString())
        CustomCollections.version++
    }

    fun recent() = read(RECENT_KEY)
    fun favourites() = read(FAVOURITES_KEY)

    /** Puts the game at the front of Recently played. */
    fun recordPlayed(context: Context, system: SystemSpec, game: Game) {
        val entry = CustomCollections.Entry(system, game)
        val previous = recent()
        if (previous.firstOrNull()?.matches(entry) == true) return
        write(context, RECENT_KEY, (listOf(entry) + previous.filterNot(entry::matches)).take(MAX_RECENT))
    }

    fun isFavourite(system: SystemSpec, game: Game) = CustomCollections.Entry(system, game).let { entry -> favourites().any(entry::matches) }

    fun setFavourite(context: Context, system: SystemSpec, game: Game, favourite: Boolean) {
        val entry = CustomCollections.Entry(system, game)
        val others = favourites().filterNot(entry::matches)
        write(context, FAVOURITES_KEY, if (favourite) others + entry else others)
    }

    private fun tile(id: String, title: String, count: Int) =
        SystemSpec(id, title, "", if (count == 1) "1 game" else "$count games", emptySet())

    /** The tiles to show before the systems; a list with no games has no tile. */
    fun tiles(): List<SystemSpec> = listOfNotNull(
        recent().takeIf { it.isNotEmpty() }?.let { tile(RECENT_ID, "Recently played", it.size) },
        favourites().takeIf { it.isNotEmpty() }?.let { tile(FAVOURITES_ID, "Favourites", it.size) }
    )

    fun isShortcutTile(spec: SystemSpec?) = spec?.id == RECENT_ID || spec?.id == FAVOURITES_ID

    fun games(spec: SystemSpec) = if (spec.id == RECENT_ID) recent() else favourites()
}
