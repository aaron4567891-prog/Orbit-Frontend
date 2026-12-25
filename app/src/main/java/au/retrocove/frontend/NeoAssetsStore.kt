package au.retrocove.frontend

import android.content.ComponentCallbacks2
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.ConnectivityManager
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.LruCache
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger

/**
 * NeoAssets' catalogue of packs and their pictures, kept on the device and, once read, in memory, so the gallery opens
 * with everything in it. Settings makes them ready as it opens. Used from the main thread.
 */
internal object NeoAssetsStore {
    /** A pack as the gallery lists it. */
    data class Pack(val folder: String, val name: String, val author: String, val description: String,
        val previews: List<String>, val version: String = "")

    /** How long the saved catalogue is used before it is checked again. */
    private const val CATALOGUE_AGE = 6 * 60 * 60 * 1000L
    private const val RETRY_AFTER = 20_000L
    private const val COVER_SIDE = 640
    private const val PICTURE_SIDE = 1024

    private val handler = Handler(Looper.getMainLooper())
    private val numbers = AtomicInteger()
    private fun pool(threads: Int) = Executors.newFixedThreadPool(threads) { work ->
        Thread(work, "neoassets-${numbers.incrementAndGet()}").apply { isDaemon = true }
    }
    private val readers = pool(4)
    /** Saves the pictures nobody has asked for yet, out of the way of those on screen. */
    private val saver = pool(1)

    private fun memory(megabytes: Int) = object : LruCache<String, Bitmap>(megabytes * 1024 * 1024) {
        override fun sizeOf(key: String, value: Bitmap) = value.allocationByteCount
    }
    private val covers = memory(32)
    private val pictures = memory(24)
    private val waiting = mutableMapOf<String, MutableList<(Bitmap?) -> Unit>>()
    private val failed = mutableMapOf<String, Long>()

    /** The packs, once known. The same list until NeoAssets changes it. */
    var packs: List<Pack>? = null
        private set
    private var catalogue = ""
    private var loading = false
    private var checkedAt = 0L
    private val packsWaiting = mutableListOf<(Result<List<Pack>>) -> Unit>()
    private var savedFor: List<Pack>? = null

    fun parse(catalogue: List<JSONObject>): List<Pack> = catalogue.mapNotNull { item ->
        val folder = item.optString("folder")
        if (!folder.matches(Regex("[a-zA-Z0-9_-]+"))) return@mapNotNull null
        val previews = item.optJSONArray("backgrounds")?.let { list -> List(list.length()) { list.optString(it) } }.orEmpty()
            .filter { it.startsWith("packs/$folder/backgrounds/") }.distinct()
        Pack(folder, item.optString("name", folder), item.optString("author"), item.optString("description"), previews,
            item.optString("version"))
    }

    /** The name a picture is saved under: a pack's new version has new pictures under the same addresses. */
    fun fileName(pack: Pack, path: String) =
        "${path.removePrefix("packs/")}-${pack.version}".replace(Regex("[^a-zA-Z0-9._-]"), "_")

    private fun folder(context: Context) = File(context.cacheDir, "neoassets-packs")
    private fun client(context: Context) = ScraperClient(context.applicationContext, "NeoAssets")

    /** Reads the catalogue and every pack's cover ahead of the gallery. */
    fun warm(context: Context) {
        val app = context.applicationContext
        load(app) { result -> result.onSuccess { warmCovers(app, it) } }
    }

    private fun warmCovers(app: Context, packs: List<Pack>) =
        packs.forEach { pack -> pack.previews.firstOrNull()?.let { picture(app, pack, it, cover = true) {} } }

    /** Gives [done] the packs: at once if known, else from the device, else from NeoAssets. */
    fun load(context: Context, done: (Result<List<Pack>>) -> Unit) {
        val app = context.applicationContext
        val known = packs
        if (known != null) done(Result.success(known)) else packsWaiting += done
        if (loading || (known != null && SystemClock.elapsedRealtime() - checkedAt < CATALOGUE_AGE)) return
        loading = true
        readers.execute {
            val file = File(folder(app), "packs.json")
            var fresh = false
            if (known == null) {
                val saved = runCatching { file.readText() }.getOrNull()
                val list = saved?.let { text -> runCatching { JSONArray(text).let { a -> List(a.length(), a::getJSONObject) } }.getOrNull() }
                if (!list.isNullOrEmpty()) {
                    fresh = System.currentTimeMillis() - file.lastModified() in 0 until CATALOGUE_AGE
                    val parsed = parse(list)
                    handler.post { catalogue = saved; deliver(Result.success(parsed)) }
                }
            }
            val latest = if (fresh) null else runCatching {
                val list = client(app).packs()
                check(list.isNotEmpty()) { "No packs were listed." }
                val text = JSONArray(list).toString()
                runCatching { write(file, text.toByteArray()) }
                text to parse(list)
            }
            handler.post {
                loading = false
                // Not reached, it is asked again the next time settings opens.
                if (latest == null || latest.isSuccess) checkedAt = SystemClock.elapsedRealtime()
                latest?.onSuccess { (text, list) ->
                    val changed = text != catalogue
                    catalogue = text
                    if (packs == null || changed) deliver(Result.success(list))
                    if (changed) warmCovers(app, list)
                }?.onFailure { if (packs == null) deliver(Result.failure(it)) }
            }
        }
    }

    private fun deliver(result: Result<List<Pack>>) {
        result.onSuccess { packs = it }
        val calls = packsWaiting.toList()
        packsWaiting.clear()
        calls.forEach { it(result) }
    }

    /** Saves every pack's other pictures too, unless the connection is paid for by the megabyte. */
    fun saveAll(context: Context) {
        val app = context.applicationContext
        val list = packs ?: return
        if (savedFor === list) return
        savedFor = list
        saver.execute {
            val wanted = list.flatMap { pack -> pack.previews.map { Triple(pack, it, fileName(pack, it)) } }
            val names = wanted.mapTo(hashSetOf("packs.json")) { it.third }
            // Pictures of packs that have since changed or gone. A file still being written is left alone.
            folder(app).listFiles()?.forEach { if (it.name !in names && !it.name.endsWith(".part")) it.delete() }
            val metered = runCatching { app.getSystemService(ConnectivityManager::class.java).isActiveNetworkMetered }.getOrDefault(true)
            val complete = !metered && wanted.all { (pack, path) -> runCatching { save(app, pack, path) }.isSuccess }
            if (!complete) handler.post { if (savedFor === list) savedFor = null }
        }
    }

    /** The picture if it is in memory. */
    fun ready(pack: Pack, path: String, cover: Boolean): Bitmap? = (if (cover) covers else pictures).get(fileName(pack, path))

    /** Gives [done] the picture, or null if it could not be had. [cover] is the smaller one the grid shows. */
    fun picture(context: Context, pack: Pack, path: String, cover: Boolean, done: (Bitmap?) -> Unit) {
        ready(pack, path, cover)?.let { done(it); return }
        val name = fileName(pack, path)
        val key = if (cover) "cover:$name" else name
        if (failed[key]?.let { SystemClock.elapsedRealtime() - it < RETRY_AFTER } == true) { done(null); return }
        waiting[key]?.let { it += done; return }
        waiting[key] = mutableListOf(done)
        val app = context.applicationContext
        readers.execute {
            val side = if (cover) COVER_SIDE else PICTURE_SIDE
            val bitmap = runCatching {
                val file = save(app, pack, path)
                // A damaged file is fetched once more.
                decode(file, side) ?: run { file.delete(); decode(save(app, pack, path), side) }
            }.getOrNull()
            handler.post {
                if (bitmap == null) failed[key] = SystemClock.elapsedRealtime()
                else { failed.remove(key); (if (cover) covers else pictures).put(name, bitmap) }
                waiting.remove(key).orEmpty().forEach { it(bitmap) }
            }
        }
    }

    /** The picture's file, fetched if it is not on the device yet. */
    private fun save(app: Context, pack: Pack, path: String): File {
        val file = File(folder(app), fileName(pack, path))
        if (file.length() == 0L) write(file, client(app).packPreview(path))
        return file
    }

    private fun write(file: File, bytes: ByteArray) {
        file.parentFile?.mkdirs()
        val part = File.createTempFile("neo", ".part", file.parentFile)
        try {
            part.writeBytes(bytes)
            check(part.renameTo(file)) { "Could not save ${file.name}." }
        } finally { part.delete() }
    }

    private fun decode(file: File, side: Int): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.path, bounds)
        if (bounds.outWidth <= 0) return null
        var sample = 1
        while (maxOf(bounds.outWidth, bounds.outHeight) / sample > side) sample *= 2
        // Uploaded ahead too, so the first frame that shows it is not held up.
        return BitmapFactory.decodeFile(file.path, BitmapFactory.Options().apply { inSampleSize = sample })?.apply { prepareToDraw() }
    }

    /** Gives the memory back when Android is short of it; the pictures stay on the device. */
    fun trim(level: Int) {
        if (level < ComponentCallbacks2.TRIM_MEMORY_MODERATE) return
        covers.evictAll()
        pictures.evictAll()
    }
}
