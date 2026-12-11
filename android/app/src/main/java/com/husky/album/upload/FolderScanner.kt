package com.husky.album.upload

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract

/** One file found by [FolderScanner.scan]. */
data class ScannedFile(
    val uri: Uri,
    val name: String,
    val size: Long,
    /** Capture-ish time in ms (SAF last-modified, normalized to ms). */
    val mtimeMs: Long,
    /** Sub-directory inside the picked folder, "" at its root. */
    val relDir: String,
)

/** A scanned SAF tree: the picked folder's name plus every file under it. */
data class ScanResult(
    /** Display name of the picked folder; "" for a volume root. */
    val folderName: String,
    val files: List<ScannedFile>,
)

/**
 * Recursive enumeration of a SAF tree URI.
 *
 * The tree picker hands back read access to a whole directory; children come
 * from one DocumentsContract cursor per level (name/size/mtime included), so
 * the walk needs no per-file query and no storage permission. Run it on IO.
 */
object FolderScanner {

    private const val DIR_MIME = "vnd.android.document/directory"
    private const val MAX_DEPTH = 24

    fun scan(context: Context, treeUri: Uri): ScanResult {
        val out = ArrayList<ScannedFile>()
        val rootId = DocumentsContract.getTreeDocumentId(treeUri)
            ?: return ScanResult("", out)
        walk(context, treeUri, rootId, "", out, 0)
        return ScanResult(folderName(context, treeUri, rootId), out)
    }

    /** Display name of the tree root, via the provider; "" when unavailable. */
    private fun folderName(context: Context, treeUri: Uri, rootId: String): String {
        val docUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, rootId)
        val queried = runCatching {
            context.contentResolver.query(
                docUri, arrayOf(DocumentsContract.Document.COLUMN_DISPLAY_NAME),
                null, null, null
            )?.use { c -> if (c.moveToFirst()) c.getString(0) ?: "" else "" }
        }.getOrNull()
        return queried ?: rootId.substringAfterLast('/').takeIf { it.isNotEmpty() }.orEmpty()
    }

    private fun walk(
        context: Context,
        treeUri: Uri,
        docId: String,
        relDir: String,
        out: MutableList<ScannedFile>,
        depth: Int,
    ) {
        if (depth > MAX_DEPTH) return
        val childrenUri =
            DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, docId)
        runCatching {
            context.contentResolver.query(
                childrenUri,
                arrayOf(
                    DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                    DocumentsContract.Document.COLUMN_DISPLAY_NAME,
                    DocumentsContract.Document.COLUMN_MIME_TYPE,
                    DocumentsContract.Document.COLUMN_SIZE,
                    DocumentsContract.Document.COLUMN_LAST_MODIFIED,
                ),
                null, null, null
            )?.use { c ->
                val idCol =
                    c.getColumnIndexOrThrow(DocumentsContract.Document.COLUMN_DOCUMENT_ID)
                val nameCol =
                    c.getColumnIndexOrThrow(DocumentsContract.Document.COLUMN_DISPLAY_NAME)
                val mimeCol =
                    c.getColumnIndexOrThrow(DocumentsContract.Document.COLUMN_MIME_TYPE)
                val sizeCol =
                    c.getColumnIndexOrThrow(DocumentsContract.Document.COLUMN_SIZE)
                val mtimeCol =
                    c.getColumnIndexOrThrow(DocumentsContract.Document.COLUMN_LAST_MODIFIED)
                while (c.moveToNext()) {
                    val id = c.getString(idCol) ?: continue
                    val name = c.getString(nameCol) ?: continue
                    val mime = c.getString(mimeCol)
                    if (mime == DIR_MIME) {
                        walk(
                            context, treeUri, id,
                            if (relDir.isEmpty()) name else "$relDir/$name",
                            out, depth + 1
                        )
                    } else {
                        val size = if (c.isNull(sizeCol)) -1L else c.getLong(sizeCol)
                        val modified =
                            if (c.isNull(mtimeCol)) 0L else c.getLong(mtimeCol)
                        // Providers differ on seconds vs millis; anything below
                        // 1e11 is unambiguously seconds.
                        val mtimeMs =
                            if (modified in 1..99_999_999_999L) modified * 1000 else modified
                        out += ScannedFile(
                            uri = DocumentsContract.buildDocumentUriUsingTree(treeUri, id),
                            name = name,
                            size = size,
                            mtimeMs = mtimeMs,
                            relDir = relDir,
                        )
                    }
                }
            }
        }
    }
}