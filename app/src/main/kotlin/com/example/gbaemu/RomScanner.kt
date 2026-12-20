package com.example.gbaemu

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract

data class RomEntry(val name: String, val uri: Uri, val size: Long) {
    /** Stable id used for .sav files, playtime and last-played. */
    val key: Int get() = uri.toString().hashCode()
}

/** Recursively finds .gba/.agb files under a Storage Access Framework tree URI. */
object RomScanner {
    private val extensions = setOf("gba", "agb")
    private const val MAX_DEPTH = 6
    private const val MAX_RESULTS = 5000

    fun scan(context: Context, tree: Uri): List<RomEntry> {
        val out = ArrayList<RomEntry>()
        walk(context, tree, DocumentsContract.getTreeDocumentId(tree), 0, out)
        return out.sortedBy { it.name.lowercase() }
    }

    private fun walk(ctx: Context, tree: Uri, docId: String, depth: Int, out: MutableList<RomEntry>) {
        if (depth > MAX_DEPTH || out.size >= MAX_RESULTS) return
        val children = DocumentsContract.buildChildDocumentsUriUsingTree(tree, docId)
        val columns = arrayOf(
            DocumentsContract.Document.COLUMN_DOCUMENT_ID,
            DocumentsContract.Document.COLUMN_DISPLAY_NAME,
            DocumentsContract.Document.COLUMN_MIME_TYPE,
            DocumentsContract.Document.COLUMN_SIZE,
        )
        val subdirs = ArrayList<String>()
        try {
            ctx.contentResolver.query(children, columns, null, null, null)?.use { c ->
                while (c.moveToNext()) {
                    val id = c.getString(0) ?: continue
                    val name = c.getString(1) ?: continue
                    val mime = c.getString(2)
                    if (mime == DocumentsContract.Document.MIME_TYPE_DIR) {
                        subdirs.add(id)
                    } else if (name.substringAfterLast('.', "").lowercase() in extensions) {
                        out.add(
                            RomEntry(
                                name = name.substringBeforeLast('.'),
                                uri = DocumentsContract.buildDocumentUriUsingTree(tree, id),
                                size = c.getLong(3),
                            )
                        )
                    }
                }
            }
        } catch (e: Exception) {
            // unreadable directory: skip it
        }
        for (d in subdirs) walk(ctx, tree, d, depth + 1, out)
    }
}
