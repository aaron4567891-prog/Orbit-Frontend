package au.retrocove.frontend

import android.content.Context
import java.io.File
import java.security.MessageDigest

/**
 * Where the small, ready-to-show copies of game artwork are kept: Retro Cove's own storage, which Android does not
 * clear as it does a cache, one folder per game. Changing a game's artwork drops that game's copies and no others.
 */
internal object ArtworkCopies {
    private const val LIMIT = 700L * 1024 * 1024
    private val changes = ArrayList<String>()

    fun hash(value: String): String = MessageDigest.getInstance("SHA-1").digest(value.toByteArray()).joinToString("") { "%02x".format(it) }

    fun root(context: Context) = File(context.noBackupFilesDir, "artwork")
    fun folder(context: Context, location: String, group: String) = File(root(context), hash("$location|$group"))

    /** [group]'s artwork or its settings have changed: its copies go, and whatever holds its pictures is told. */
    fun changed(context: Context, group: String) {
        if (!MediaLayout.isRecordGroup(group)) return
        synchronized(changes) { changes += group }
        runCatching { folder(context, UserDataStore.location(context), group).deleteRecursively() }
    }

    /** How many changes there have been, and the games changed since [seen] of them. */
    fun since(seen: Int): Pair<Int, Set<String>> = synchronized(changes) { changes.size to changes.drop(seen).toSet() }

    /** Keeps the copies under the limit, the games longest without a new copy going first. */
    fun trim(context: Context) {
        // Where earlier versions kept them.
        for (old in listOf("artwork", "artwork-saved")) File(context.cacheDir, old).deleteRecursively()
        val folders = root(context).listFiles()?.sortedBy { it.lastModified() } ?: return
        trim(folders, LIMIT)
    }

    internal fun trim(oldestFirst: List<File>, limit: Long) {
        val sizes = oldestFirst.map { folder -> folder.listFiles().orEmpty().sumOf { it.length() } }
        var total = sizes.sum()
        for ((folder, size) in oldestFirst.zip(sizes)) {
            if (total <= limit) return
            folder.deleteRecursively()
            total -= size
        }
    }
}
