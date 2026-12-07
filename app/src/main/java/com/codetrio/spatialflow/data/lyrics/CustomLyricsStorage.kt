package com.codetrio.spatialflow.data.lyrics

import android.content.Context
import java.io.File

class CustomLyricsStorage(file: File) : AutoCloseable {
    private val store = LyricsSnapshotStore(file, { value: String -> value }, { it.takeIf { text -> text.length <= MAX_LYRICS_LENGTH } })
    fun saveCustomLyrics(trackKey: String, lyrics: String) {
        require(lyrics.isNotBlank() && lyrics.length <= MAX_LYRICS_LENGTH)
        store.put(trackKey, lyrics)
    }
    fun loadCustomLyrics(trackKey: String): String? = store.values[trackKey]
    fun deleteCustomLyrics(trackKey: String) = store.put(trackKey, null)
    internal fun awaitLoaded() = store.awaitLoaded()
    internal fun awaitWrites() = store.awaitWrites()
    override fun close() = store.close()

    companion object {
        private const val MAX_LYRICS_LENGTH = 524_288
        @Volatile private var instance: CustomLyricsStorage? = null
        @JvmStatic fun getInstance(context: Context): CustomLyricsStorage = instance ?: synchronized(this) {
            instance ?: CustomLyricsStorage(File(context.applicationContext.filesDir, "custom_lyrics.json")).also { instance = it }
        }
    }
}

