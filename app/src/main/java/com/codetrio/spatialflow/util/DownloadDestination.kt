package com.codetrio.spatialflow.util

import android.content.ContentResolver
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.DocumentsContract.Document
import java.io.File
import java.io.IOException

internal object DownloadDestination {
    fun publish(resolver: ContentResolver, tree: Uri, playlistFolder: String?, audio: File): Uri {
        val root = DocumentsContract.getTreeDocumentId(tree)
        val directory = if (playlistFolder == null) DocumentsContract.buildDocumentUriUsingTree(tree, root) else synchronized(this) {
            val playlists = directory(resolver, tree, root, "Playlists")
            directory(resolver, tree, DocumentsContract.getDocumentId(playlists), playlistFolder)
        }
        val mime = when (audio.extension.lowercase()) {
            "flac" -> "audio/flac"
            "mp3" -> "audio/mpeg"
            "ogg", "opus" -> "audio/ogg"
            "aac" -> "audio/aac"
            else -> "audio/mp4"
        }
        val target = DocumentsContract.createDocument(resolver, directory, mime, audio.name) ?: throw IOException("Couldn't create downloaded track")
        try {
            val output = resolver.openOutputStream(target, "w") ?: throw IOException("Couldn't open downloaded track")
            output.use { sink -> audio.inputStream().use { input -> input.copyTo(sink, 128 * 1024) } }
            return target
        } catch (error: Exception) {
            runCatching { DocumentsContract.deleteDocument(resolver, target) }
            throw error
        }
    }

    private fun directory(resolver: ContentResolver, tree: Uri, parent: String, name: String): Uri {
        val children = DocumentsContract.buildChildDocumentsUriUsingTree(tree, parent)
        resolver.query(children, arrayOf(Document.COLUMN_DOCUMENT_ID, Document.COLUMN_DISPLAY_NAME, Document.COLUMN_MIME_TYPE), null, null, null)?.use { cursor ->
            while (cursor.moveToNext()) if (cursor.getString(1) == name && cursor.getString(2) == Document.MIME_TYPE_DIR)
                return DocumentsContract.buildDocumentUriUsingTree(tree, cursor.getString(0))
        }
        return DocumentsContract.createDocument(resolver, DocumentsContract.buildDocumentUriUsingTree(tree, parent), Document.MIME_TYPE_DIR, name)
            ?: throw IOException("Couldn't create playlist directory")
    }
}
