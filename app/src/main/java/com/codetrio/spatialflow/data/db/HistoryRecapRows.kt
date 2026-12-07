package com.codetrio.spatialflow.data.db

data class HistoryTotals(val playCount: Int, val durationMs: Long)
data class HistorySongCount(
    val songId: String, val title: String, val artist: String, val thumbnailUrl: String?, val count: Int
)
data class HistoryArtistCount(val artist: String, val count: Int, val thumbnailUrl: String?)

/** Shared by the Room migration and the JVM migration contract test. */
internal object PlaybackDatabaseIndexes {
    val statements = listOf(
        "CREATE INDEX IF NOT EXISTS index_playlist_songs_playlistId_position_addedAt ON playlist_songs (playlistId, position, addedAt)",
        "CREATE INDEX IF NOT EXISTS index_playlist_songs_songId ON playlist_songs (songId)",
        "CREATE INDEX IF NOT EXISTS index_history_events_timestamp ON history_events (timestamp)",
        "CREATE INDEX IF NOT EXISTS index_history_events_songId ON history_events (songId)",
        "CREATE INDEX IF NOT EXISTS index_history_events_artist ON history_events (artist)"
    )
}
