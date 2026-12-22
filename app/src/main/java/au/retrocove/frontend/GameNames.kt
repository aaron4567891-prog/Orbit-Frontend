package au.retrocove.frontend

import android.content.Context
import org.json.JSONObject
import java.util.Locale

/**
 * Names the player gave games in Retro Cove. Only what the frontend shows changes: the ROM file, its folder and
 * how the game launches stay as they are. Kept with the user data, by system and game, like favourites.
 */
internal object GameNames {
    private const val SECTION = "library"
    private const val KEY = "gameNames"

    private fun read(): Map<String, String> {
        val saved = UserDataStore.cachedString(SECTION, KEY) ?: return emptyMap()
        return runCatching { JSONObject(saved).let { json -> json.keys().asSequence().associateWith(json::getString) } }
            .getOrDefault(emptyMap())
    }

    private fun key(systemId: String, uri: String) = "$systemId/${ScraperClient.gameKey(uri)}"

    /** The name the player gave [game], if any. */
    fun custom(system: SystemSpec, game: Game): String? = read()[key(system.id, game.uri.toString())]

    /** Names [game] [name] in Retro Cove, or with a blank [name] goes back to the name its file gives it. */
    fun set(context: Context, system: SystemSpec, game: Game, name: String) {
        val names = read().toMutableMap()
        val key = key(system.id, game.uri.toString())
        if (name.isBlank()) names.remove(key) else names[key] = name.trim()
        UserDataStore.put(context, SECTION, KEY, if (names.isEmpty()) null else JSONObject(names as Map<*, *>).toString())
    }

    /** [report] with the player's names in place, in name order as the library is. */
    fun apply(system: SystemSpec, report: RomScanResult): RomScanResult {
        val names = read()
        if (names.isEmpty()) return report
        var renamed = false
        val games = report.games.map { record ->
            names[key(system.id, record.uri)]?.let { renamed = true; record.copy(title = it) } ?: record
        }
        if (!renamed) return report
        return report.copy(games = games.sortedWith(compareBy<RomRecord> { it.title.lowercase(Locale.ROOT) }.thenBy { it.uri }))
    }
}
