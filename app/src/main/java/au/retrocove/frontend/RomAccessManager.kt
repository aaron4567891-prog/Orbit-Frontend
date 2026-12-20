package au.retrocove.frontend

import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract

/** Shares the selected collection tree as well as its ROM, so sibling saves/patches can be opened. */
object RomAccessManager {
    /**
     * [uri] reached through a folder Retro Cove can open. A library brought over from Orbit (or another install) can
     * keep games under a folder only that app was allowed to open, such as ROMs/psx, while Retro Cove was allowed the
     * folder around it, ROMs. Android checks access by the folder in the address, so the game is then addressed
     * through the outer folder instead. Anything already reachable, or not reachable either way, is returned as it is.
     */
    fun accessible(context: Context, uri: Uri): Uri {
        if (uri.scheme != "content" || !DocumentsContract.isTreeUri(uri)) return uri
        val authority = uri.authority ?: return uri
        val treeId = runCatching { DocumentsContract.getTreeDocumentId(uri) }.getOrNull() ?: return uri
        val grants = context.contentResolver.persistedUriPermissions
            .filter { it.isReadPermission && it.uri.authority == authority }
            .mapNotNull { grant -> runCatching { grant.uri to DocumentsContract.getTreeDocumentId(grant.uri) }.getOrNull() }
        if (grants.any { it.second == treeId }) return uri
        val documentId = runCatching { DocumentsContract.getDocumentId(uri) }.getOrDefault(treeId)
        val outer = grants.filter { (_, id) ->
            documentId == id || documentId.startsWith(id.trimEnd('/') + "/") || (id.endsWith(":") && documentId.startsWith(id))
        }.maxByOrNull { it.second.length } ?: return uri
        return DocumentsContract.buildDocumentUriUsingTree(outer.first, documentId)
    }

    fun persistFolderAccess(context: Context, result: Intent, uri: Uri) {
        val modes = result.flags and (Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
        require(modes and Intent.FLAG_GRANT_READ_URI_PERMISSION != 0) { "Folder did not grant read access" }
        if (modes and Intent.FLAG_GRANT_WRITE_URI_PERMISSION != 0) {
            context.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
        } else context.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }

    fun prepare(context: Context, game: Game, intent: Intent) {
        val clip = ClipData.newRawUri("ROM", game.uri)
        var modes = Intent.FLAG_GRANT_READ_URI_PERMISSION
        if(game.uri.authority==context.packageName+".xbox-disc")modes=modes or Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION
        if (game.uri.scheme == "content" && DocumentsContract.isTreeUri(game.uri)) {
            val authority = game.uri.authority ?: error("ROM URI has no provider")
            val tree = DocumentsContract.buildTreeDocumentUri(authority, DocumentsContract.getTreeDocumentId(game.uri))
            // Older Orbit versions persisted only READ even when the picker had already offered WRITE.
            // This succeeds only for rights the user previously granted; it cannot manufacture access.
            runCatching {
                context.contentResolver.takePersistableUriPermission(tree,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
            }
            val grant = context.contentResolver.persistedUriPermissions.firstOrNull { it.uri == tree }
            if (grant?.isReadPermission == true) {
                clip.addItem(ClipData.Item(tree))
                modes = modes or Intent.FLAG_GRANT_PREFIX_URI_PERMISSION
                // Launchers such as hakuX persist the disc URI before opening their emulator process.
                modes = modes or Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION
                if (grant.isWritePermission) modes = modes or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
            }
        }
        intent.clipData = clip
        intent.addFlags(modes)
    }
}
