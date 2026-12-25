package au.retrocove.frontend

import android.content.Context
import java.util.Collections

/**
 * Games whose file was replaced by one of another type under the same name, as by turning a CHD playlist into a PBP.
 * Artwork and everything else kept for a game goes by its file's address, so it is moved over to the new file.
 */
internal object ConvertedGames {
    private val moved: MutableSet<String> = Collections.synchronizedSet(mutableSetOf())

    /** Whether games of [system] have been given their old artwork since this was last asked. */
    fun takeMoved(system: String) = moved.remove(system)

    /**
     * The old address of each game in [games] that has nothing [recorded] (as [ScraperClient.gameKey]s) but had under
     * another of [extensions]. An address still in the library keeps what it has.
     */
    fun find(games: List<RomRecord>, recorded: Set<String>, extensions: Collection<String>): Map<String, String> {
        val keys = games.associate { it.uri to ScraperClient.gameKey(it.uri) }
        val left = recorded - keys.values.toSet()
        if (left.isEmpty()) return emptyMap()
        val found = linkedMapOf<String, String>()
        for (game in games) {
            val extension = game.fileName.substringAfterLast('.', "")
            if (game.directory || extension.isEmpty() || keys[game.uri] in recorded || !game.uri.endsWith(".$extension")) continue
            val stem = game.uri.dropLast(extension.length)
            val old = extensions.firstOrNull { it != extension && ScraperClient.gameKey(stem + it) in left } ?: continue
            found.putIfAbsent(stem + old, game.uri)
        }
        return found
    }

    /** Moves what was kept for [system]'s converted games to the files that replaced them. */
    fun update(context: Context, system: SystemSpec, games: List<RomRecord>, extensions: Set<String>) {
        val recorded = UserDataStore.recordedGroups(context, system.id).mapTo(hashSetOf()) { it.substringAfter('/') }
        val moves = find(games, recorded, listOf("m3u") + (extensions - "m3u").sorted())
        if (moves.isNotEmpty() && UserDataStore.moveGames(context, system.id, moves)) moved += system.id
    }
}
