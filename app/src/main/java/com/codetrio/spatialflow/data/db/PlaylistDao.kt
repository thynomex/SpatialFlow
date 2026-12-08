package com.codetrio.spatialflow.data.db

import androidx.room.*
import kotlinx.coroutines.flow.Flow

@Dao
interface PlaylistDao {

    @Query("SELECT * FROM playlists ORDER BY createdAt DESC")
    fun getAllPlaylists(): Flow<List<PlaylistEntity>>

    @Query("SELECT * FROM playlists WHERE id = :id LIMIT 1")
    suspend fun getPlaylistById(id: Long): PlaylistEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertPlaylist(playlist: PlaylistEntity): Long

    @Update
    suspend fun updatePlaylist(playlist: PlaylistEntity)

    @Delete
    suspend fun deletePlaylist(playlist: PlaylistEntity)

    @Query("SELECT * FROM playlist_songs WHERE playlistId = :playlistId ORDER BY position ASC, addedAt ASC")
    fun getSongsForPlaylist(playlistId: Long): Flow<List<PlaylistSongEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertPlaylistSong(song: PlaylistSongEntity): Long

    @Insert
    suspend fun insertPlaylistSongs(songs: List<PlaylistSongEntity>)

    @Transaction
    suspend fun createPlaylistWithSongs(playlist: PlaylistEntity, songs: List<PlaylistSongEntity>): Long {
        val id = insertPlaylist(playlist)
        insertPlaylistSongs(songs.mapIndexed { index, song -> song.copy(id = 0, playlistId = id, position = index) })
        return id
    }

    @Query("DELETE FROM playlist_songs WHERE playlistId = :playlistId AND songId = :songId")
    suspend fun deletePlaylistSong(playlistId: Long, songId: String)

    @Query("UPDATE playlist_songs SET lufs = :lufs WHERE songId = :songId")
    suspend fun updateSongLufs(songId: String, lufs: Float)

    @Query("DELETE FROM playlist_songs WHERE playlistId = :playlistId")
    suspend fun deleteAllSongsInPlaylist(playlistId: Long)

    @Query("SELECT COUNT(*) FROM playlist_songs WHERE playlistId = :playlistId")
    suspend fun getSongCountForPlaylistSync(playlistId: Long): Int

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertHistoryEvent(event: HistoryEventEntity): Long

    @Query("UPDATE history_events SET duration = :durationMs WHERE eventId = :eventId")
    suspend fun updateHistoryDuration(eventId: Long, durationMs: Long)

    @Query("SELECT COUNT(*) AS playCount, COALESCE(SUM(duration), 0) AS durationMs FROM history_events")
    fun getHistoryTotals(): Flow<HistoryTotals>

    @Query("SELECT songId, title, artist, thumbnailUrl, COUNT(*) AS count FROM history_events GROUP BY songId ORDER BY count DESC, MAX(timestamp) DESC LIMIT 10")
    fun getTopHistorySongs(): Flow<List<HistorySongCount>>

    @Query("SELECT artist, COUNT(*) AS count, MAX(NULLIF(thumbnailUrl, '')) AS thumbnailUrl FROM history_events GROUP BY artist ORDER BY count DESC, MAX(timestamp) DESC LIMIT 5")
    fun getTopHistoryArtists(): Flow<List<HistoryArtistCount>>

    @Query("SELECT hourOfDay FROM history_events GROUP BY hourOfDay ORDER BY COUNT(*) DESC, hourOfDay ASC LIMIT 1")
    fun getPeakListeningHour(): Flow<Int?>

    @Query("SELECT * FROM history_events ORDER BY timestamp DESC")
    fun getAllHistoryEventsFlow(): Flow<List<HistoryEventEntity>>

    @Query("DELETE FROM history_events")
    suspend fun clearAllHistory()
}
