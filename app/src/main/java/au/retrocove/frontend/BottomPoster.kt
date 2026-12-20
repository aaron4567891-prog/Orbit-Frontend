package au.retrocove.frontend

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import java.io.File

/**
 * The still of the game Ember's Home opens on, kept from last time, so the second screen shows it the moment Orbit
 * starts rather than its plain background while the library loads.
 */
internal object BottomPoster {
    private const val FILE = "bottom-poster.jpg"
    private const val PREFS = "bottomPoster"
    private const val GROUP = "group"
    private const val MAX_WIDTH = 1280
    private val writer = java.util.concurrent.Executors.newSingleThreadExecutor { task ->
        Thread(task, "OrbitBottomPoster").apply { isDaemon = true }
    }
    /** The game last kept this run, so the same still is not written again. */
    @Volatile private var kept: String? = null

    /** The kept still and which game it is, or null. */
    fun load(context: Context): Pair<String, Bitmap>? = runCatching {
        val group = context.getSharedPreferences(PREFS, 0).getString(GROUP, null) ?: return null
        val file = File(context.filesDir, FILE).takeIf { it.isFile } ?: return null
        BitmapFactory.decodeFile(file.path)?.let { group to it }
    }.getOrNull()

    /** Keeps [bitmap] as the still for [group], away from the screen's thread. */
    fun save(context: Context, group: String, bitmap: Bitmap) {
        if (kept == group) return
        kept = group
        val app = context.applicationContext
        writer.execute {
            runCatching {
                val scale = minOf(1f, MAX_WIDTH.toFloat() / bitmap.width)
                val small = if (scale < 1f) Bitmap.createScaledBitmap(bitmap, (bitmap.width * scale).toInt().coerceAtLeast(1),
                    (bitmap.height * scale).toInt().coerceAtLeast(1), true) else bitmap
                val file = File(app.filesDir, FILE)
                val part = File(app.filesDir, "$FILE.part")
                part.outputStream().use { small.compress(Bitmap.CompressFormat.JPEG, 88, it) }
                if (small !== bitmap) small.recycle()
                if (!part.renameTo(file)) { file.delete(); part.renameTo(file) }
                app.getSharedPreferences(PREFS, 0).edit().putString(GROUP, group).apply()
            }.onFailure { kept = null }
        }
    }
}
