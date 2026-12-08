package com.codetrio.spatialflow.util

import java.io.IOException
import java.util.concurrent.atomic.AtomicReference

internal data class LegacyDownload(val filename: String, val uri: String, val bytes: Long = 0L)

/** Playback reads one video ID. Discovery is a separate, persisted migration on an I/O worker. */
internal class DownloadedSongIndex(
    private val store: Store,
    private val exists: (String) -> Boolean
) {
    interface Store {
        fun read(videoId: String): String?
        fun write(videoId: String, uri: String?)
        fun migrationComplete(): Boolean
        fun legacyNames(): Map<String, String>
        /** Persist the marker and entries together, preserving any newer video-ID mapping. */
        fun saveMigration(videoUris: Map<String, String>, legacyNames: Map<String, String>): Boolean
    }

    private val legacy = AtomicReference(store.legacyNames())
    private val migrationLock = Any()

    fun lookup(videoId: String, legacyFileNames: () -> List<String> = { emptyList() }): String? {
        store.read(videoId)?.let { saved ->
            if (exists(saved)) return saved
            store.write(videoId, null)
            return null
        }
        val names = legacy.get()
        if (names.isEmpty()) return null
        for (name in legacyFileNames()) {
            val uri = names[name] ?: continue
            if (exists(uri)) {
                store.write(videoId, uri)
                return uri
            }
        }
        return null
    }

    fun migrateOnce(discover: () -> List<LegacyDownload>) = synchronized(migrationLock) {
        if (store.migrationComplete()) return@synchronized
        val videoUris = linkedMapOf<String, String>()
        val names = linkedMapOf<String, String>()
        discover().forEach { entry ->
            if (DownloadFileNames.isAudio(entry.filename)) {
                val videoId = DownloadFileNames.videoId(entry.filename)
                if (videoId != null) videoUris.putIfAbsent(videoId, entry.uri)
                else names.putIfAbsent(entry.filename, entry.uri)
            }
        }
        if (!store.saveMigration(videoUris, names)) throw IOException("Could not save the legacy download index")
        legacy.set(names)
    }
}
