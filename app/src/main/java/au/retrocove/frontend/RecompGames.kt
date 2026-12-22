package au.retrocove.frontend

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri

/**
 * Recomps: console games rebuilt as Android apps, which Recomp Launcher installs. Each is a game of the Recomps
 * system, found among the installed apps rather than in a ROM folder, and Play opens that game's own app.
 */
internal object RecompGames {
    const val SYSTEM_ID = "recomps"
    val system = SystemSpec(SYSTEM_ID, "Recomps", "RC", "GAMES REBUILT FOR ANDROID", emptySet())

    /** The app that installs recomps; every app it installed is one. */
    private const val INSTALLER = "com.recomplauncher.app"
    /** A recomp game's address is its app's package, as recomp:<package>. */
    private const val SCHEME = "recomp"

    /** The game a recomp rebuilds, and the console it first came out on, to look its artwork up under. */
    private class Original(val title: String, val systemId: String?)

    /**
     * The game each known recomp's app rebuilds, by its English title. Others keep their app's name and are looked
     * up on any console.
     */
    private val originals = mapOf(
        "com.nxnative.pokemonshield" to Original("Pokémon Shield", "switch"),
        // Switch 2, which ScreenScraper may file under its own console.
        "org.recompia.pkp" to Original("Pokémon Pokopia", null),
        "dev.ctrnf.testapp" to Original("Crash Team Racing Nitro-Fueled", "ps4"),
        "elipp.ctr_rs" to Original("Crash Team Racing", "psx"),
        "io.github.matteo842.crashlauncher.runtime" to Original("Crash Bandicoot", "psx"),
        "com.ethannicholas.mkdd" to Original("Mario Kart: Double Dash!!", "gc"),
        "dev.secondcoat.london" to Original("The Getaway", "ps2"),
        // Plays Black 2 or White 2; Black 2 is the one it looks for first.
        "com.bwport.app" to Original("Pokémon Black Version 2", "nds"),
        // Heart & Soul, a remake built on HeartGold.
        "com.heartsoul.recomp" to Original("Pokémon HeartGold", "nds"),
        "com.deivid22srk.dkc2recomp" to Original("Donkey Kong Country 2: Diddy's Kong Quest", "snes"),
    )

    /** Each recomp's app name, by package, shown where other games show their ROM file. */
    private val appNames = java.util.concurrent.ConcurrentHashMap<String, String>()

    /** What a game's page shows as its file: a recomp's app name, or the ROM file of any other game. */
    fun fileLine(game: Game): Pair<String, String> =
        if (isGame(game)) "APP" to (appNames[packageOf(game)] ?: packageOf(game)) else "FILE" to game.fileName

    /**
     * The console to look [game]'s artwork up under: the one its original came out on, or any (null) for a recomp
     * not known here. Other games keep [system].
     */
    fun scrapeSystem(system: SystemSpec, game: Game): SystemSpec? {
        if (!isRecomp(system) || !isGame(game)) return system
        val id = originals[packageOf(game)]?.systemId ?: return null
        return SystemSpec(id, id, "", "", emptySet())
    }

    fun isRecomp(system: SystemSpec) = system.id == SYSTEM_ID
    fun isGame(game: Game) = game.uri.scheme == SCHEME
    fun packageOf(game: Game): String = game.uri.schemeSpecificPart
    private fun uri(packageName: String) = "$SCHEME:$packageName"

    /** Media groups of the recomps listed, back to their packages, for the app icon shown when no cover was found. */
    private val packagesByGroup = java.util.concurrent.ConcurrentHashMap<String, String>()

    @Volatile private var lastScan: Pair<Long, RomScanResult>? = null

    /**
     * Every installed recomp with an app icon to open, by name. It is read again at most every few seconds, or
     * straight away when [fresh] (an app was just installed or removed).
     */
    fun scan(context: Context, fresh: Boolean = false): RomScanResult {
        if (!fresh) lastScan?.let { (at, result) -> if (android.os.SystemClock.elapsedRealtime() - at < 5_000) return result }
        return read(context).also { lastScan = android.os.SystemClock.elapsedRealtime() to it }
    }

    private fun read(context: Context): RomScanResult {
        val manager = context.packageManager
        val launchable = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val packages = runCatching { manager.queryIntentActivities(launchable, 0) }.getOrDefault(emptyList())
            .map { it.activityInfo.packageName }.distinct()
            .filter { it != context.packageName && installer(context, it) == INSTALLER }
        val games = packages.map { packageName ->
            val label = runCatching { manager.getApplicationLabel(manager.getApplicationInfo(packageName, 0)).toString() }
                .getOrDefault(packageName)
            appNames[packageName] = label
            val title = originals[packageName]?.title ?: label
            // Named by package, which stays the same and unique, for the artwork saved under it.
            RomRecord(title, uri(packageName), "$packageName.apk")
        }.sortedBy { it.title.lowercase() }
        games.forEach { record ->
            packagesByGroup["$SYSTEM_ID/${ScraperClient.gameKey(record.uri)}"] = Uri.parse(record.uri).schemeSpecificPart
        }
        return RomScanResult(games, emptyList())
    }

    private fun installer(context: Context, packageName: String): String? = runCatching {
        if (android.os.Build.VERSION.SDK_INT >= 30) context.packageManager.getInstallSourceInfo(packageName).installingPackageName
        else @Suppress("DEPRECATION") context.packageManager.getInstallerPackageName(packageName)
    }.getOrNull()

    /**
     * How Play opens [game]: its app's own way in, marked as Recomp Launcher marks it, so the game starts as it
     * does from there.
     */
    fun launchIntent(context: Context, game: Game): Intent {
        val intent = context.packageManager.getLaunchIntentForPackage(packageOf(game))
            ?: error("${game.title} is no longer installed.")
        return intent.putExtra("RECOMPLAUNCHER", "1").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }

    /** Recomps whose artwork has been looked for since Retro Cove started, so each is asked about once. */
    private val looked: MutableSet<String> = java.util.concurrent.ConcurrentHashMap.newKeySet()

    /**
     * Looks up ScreenScraper artwork for each of [games] that has none yet, one at a time on the calling thread,
     * and gives the media groups of those it saved artwork for. Without ScreenScraper or a user data location it
     * saves nothing.
     */
    fun fetchMissingArtwork(context: Context, spec: SystemSpec, games: List<Game>): Set<String> {
        val provider = "ScreenScraper"
        if (ScraperCredentials.value(context, provider, "developerId").isBlank()) return emptySet()
        val saved = mutableSetOf<String>()
        for (game in games) {
            if (!isGame(game) || Thread.currentThread().isInterrupted) continue
            val group = GameCustomArtwork.group(spec, game)
            if (!looked.add(group)) continue
            if (runCatching { UserDataStore.readScraped(context, group, "screenscraper.json") }.getOrNull() != null) continue
            runCatching {
                val plan = ScrapePolicy.mediaPlan(context, spec, game, provider)
                if (plan.skip || plan.folders.isEmpty()) return@runCatching
                val match = ScraperClient(context, provider).searchGame(spec, game) ?: return@runCatching
                GameScraper.scrape(context, provider, spec, game, match, plan = plan)
                saved.add(group)
            }
        }
        return saved
    }

    /** The app's icon as [group]'s cover, for a recomp with no artwork of its own. */
    fun icon(context: Context, group: String, size: Int): Bitmap? {
        val packageName = packagesByGroup[group] ?: return null
        val drawable = runCatching { context.packageManager.getApplicationIcon(packageName) }.getOrNull() ?: return null
        return Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888).also { bitmap ->
            val canvas = android.graphics.Canvas(bitmap)
            drawable.setBounds(0, 0, size, size)
            drawable.draw(canvas)
        }
    }
}
