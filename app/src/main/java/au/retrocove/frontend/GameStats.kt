package au.retrocove.frontend

import android.content.Context
import org.json.JSONObject
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import java.util.Locale

/**
 * Time played per game, and each game's RetroAchievements progress, for the game list and the Home view.
 *
 * A play session starts when Orbit launches a game and ends when Orbit is back in front. A session that is
 * still open when Orbit starts (Orbit was closed while the game ran) ends then, capped at [MAX_SESSION_MS].
 */
internal object GameStats {
    private const val SECTION = "library"
    private const val PLAY_KEY = "playTime"
    private const val SESSION_KEY = "playSession"
    /** Orbit can come back to the front for a moment while an emulator starts; that is not a return. */
    private const val MIN_SESSION_MS = 15_000L
    private const val MAX_SESSION_MS = 8 * 60 * 60 * 1000L
    private const val PROGRESS_PREFERENCES = "retroachievements_progress"
    private const val PROGRESS_MAX_AGE_MS = 6 * 60 * 60 * 1000L

    data class Play(val seconds: Long, val lastPlayed: Long)
    data class Progress(val earned: Int, val total: Int)

    fun key(system: SystemSpec, game: Game) = GameCustomArtwork.group(system, game)

    private fun all(): JSONObject =
        runCatching { JSONObject(UserDataStore.cachedString(SECTION, PLAY_KEY) ?: "{}") }.getOrDefault(JSONObject())

    fun play(system: SystemSpec, game: Game): Play? =
        all().optJSONObject(key(system, game))?.let { Play(it.optLong("seconds"), it.optLong("last")) }

    /** Called when a game launches: marks it played now and opens its session. */
    fun startSession(context: Context, system: SystemSpec, game: Game, now: Long = System.currentTimeMillis()) {
        val key = key(system, game)
        val data = all()
        data.put(key, (data.optJSONObject(key) ?: JSONObject()).put("last", now))
        UserDataStore.put(context, SECTION, PLAY_KEY, data.toString())
        // Replaces any earlier open session without counting it; only a return to Orbit ends one.
        UserDataStore.put(context, SECTION, SESSION_KEY, JSONObject().put("game", key).put("start", now).toString())
    }

    /** Whether a game Orbit launched is being played: its session is open until Orbit is back in front. */
    fun playing(context: Context) = UserDataStore.string(context, SECTION, SESSION_KEY) != null

    /**
     * Ends the open session and adds its time. Returns the game's key when time was added. [left] is set when the
     * player chose to leave the game (Select + Y), so even a session shorter than [MIN_SESSION_MS] ends.
     */
    fun endSession(context: Context, now: Long = System.currentTimeMillis(), left: Boolean = false): String? {
        val saved = UserDataStore.cachedString(SECTION, SESSION_KEY) ?: return null
        val session = runCatching { JSONObject(saved) }.getOrNull()
        val key = session?.optString("game")?.takeIf(String::isNotBlank)
        val elapsed = now - (session?.optLong("start") ?: now)
        // Too soon after launching: the game is still starting, so the session stays open.
        if (!left && key != null && elapsed in 0 until MIN_SESSION_MS) return null
        UserDataStore.put(context, SECTION, SESSION_KEY, null)
        if (key == null || elapsed < 0) return null
        val data = all()
        val row = data.optJSONObject(key) ?: JSONObject()
        row.put("seconds", row.optLong("seconds") + minOf(elapsed, MAX_SESSION_MS) / 1000)
        data.put(key, row)
        UserDataStore.put(context, SECTION, PLAY_KEY, data.toString())
        return key
    }

    /** "Played 3 h 20 min · Last played yesterday", or null for a game never played through Orbit. */
    fun playSummary(play: Play?, now: Long = System.currentTimeMillis(), zone: ZoneId = ZoneId.systemDefault()): String? {
        play ?: return null
        val parts = mutableListOf<String>()
        if (play.seconds >= 60) parts += "Played ${duration(play.seconds)}"
        if (play.lastPlayed > 0) parts += "Last played ${lastPlayed(play.lastPlayed, now, zone)}"
        return parts.joinToString(" · ").ifEmpty { null }
    }

    internal fun duration(seconds: Long): String {
        val minutes = seconds / 60
        if (minutes < 60) return "$minutes min"
        val hours = minutes / 60
        val rest = minutes % 60
        return if (hours >= 10 || rest == 0L) "$hours h" else "$hours h $rest min"
    }

    internal fun lastPlayed(time: Long, now: Long, zone: ZoneId): String {
        val day = Instant.ofEpochMilli(time).atZone(zone).toLocalDate()
        val today = Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
        val days = ChronoUnit.DAYS.between(day, today)
        return when {
            days <= 0 -> "today"
            days == 1L -> "yesterday"
            days < 7 -> "$days days ago"
            day.year == today.year -> day.format(DateTimeFormatter.ofPattern("d MMM", Locale.getDefault()))
            else -> day.format(DateTimeFormatter.ofPattern("d MMM yyyy", Locale.getDefault()))
        }
    }

    private fun progressPreferences(context: Context) = context.getSharedPreferences(PROGRESS_PREFERENCES, Context.MODE_PRIVATE)

    /** Saved as "earned/total/time", or "none/time" for a game with no achievement set. */
    private fun savedProgress(context: Context, key: String): Pair<Progress?, Long>? {
        val parts = progressPreferences(context).getString(key, null)?.split('/') ?: return null
        return when (parts.size) {
            3 -> Progress(parts[0].toIntOrNull() ?: return null, parts[1].toIntOrNull() ?: return null) to (parts[2].toLongOrNull() ?: 0L)
            2 -> null to (parts[1].toLongOrNull() ?: 0L)
            else -> null
        }
    }

    /** The last achievement progress fetched for the game, if any. */
    fun progress(context: Context, system: SystemSpec, game: Game): Progress? = savedProgress(context, key(system, game))?.first

    fun progressStale(context: Context, system: SystemSpec, game: Game, now: Long = System.currentTimeMillis()): Boolean {
        val saved = savedProgress(context, key(system, game)) ?: return true
        return now - saved.second !in 0..PROGRESS_MAX_AGE_MS
    }

    /** A finished session can have earned achievements; the next look fetches them again. */
    fun forgetProgress(context: Context, key: String) = progressPreferences(context).edit().remove(key).apply()

    /** Fetches progress from RetroAchievements (network). Throws when the request fails. */
    fun fetchProgress(context: Context, account: RetroAchievements.Account, system: SystemSpec, game: Game): Progress? {
        val key = key(system, game)
        val set = RetroAchievements.linkedSet(context, key)
            ?: RetroAchievements.match(context, account, system, game).singleOrNull()?.id
        val progress = set?.let { id ->
            val badges = RetroAchievements.gameBadges(account, id).second
            if (badges.isEmpty()) null else Progress(badges.count { it.earned }, badges.size)
        }
        val now = System.currentTimeMillis()
        progressPreferences(context).edit()
            .putString(key, if (progress == null) "none/$now" else "${progress.earned}/${progress.total}/$now").apply()
        return progress
    }

    fun progressText(progress: Progress) = "Achievements ${progress.earned} / ${progress.total}"
}
