package com.codetrio.spatialflow.util

import android.content.SharedPreferences

internal class DownloadedSongPreferences(private val prefs: SharedPreferences) : DownloadedSongIndex.Store {
    override fun read(videoId: String): String? = prefs.getString(videoId, null)

    override fun write(videoId: String, uri: String?) {
        synchronized(writeLock) {
            prefs.edit().apply { if (uri == null) remove(videoId) else putString(videoId, uri) }.apply()
        }
    }

    override fun migrationComplete(): Boolean = prefs.getBoolean(MIGRATION_KEY, false)

    override fun legacyNames(): Map<String, String> = prefs.all.entries.mapNotNull { (key, value) ->
        if (key.startsWith(LEGACY_PREFIX) && value is String) key.removePrefix(LEGACY_PREFIX) to value else null
    }.toMap()

    override fun saveMigration(videoUris: Map<String, String>, legacyNames: Map<String, String>): Boolean =
        synchronized(writeLock) {
            prefs.edit().apply {
                videoUris.forEach { (id, uri) -> if (!prefs.contains(id)) putString(id, uri) }
                legacyNames.forEach { (name, uri) -> putString(LEGACY_PREFIX + name, uri) }
                putBoolean(MIGRATION_KEY, true)
            }.commit()
        }

    private companion object {
        val writeLock = Any()
        const val MIGRATION_KEY = "__legacy_media_index_v2"
        const val LEGACY_PREFIX = "__legacy_filename:"
    }
}
