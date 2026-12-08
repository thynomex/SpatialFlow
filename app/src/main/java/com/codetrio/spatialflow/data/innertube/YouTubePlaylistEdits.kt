package com.codetrio.spatialflow.data.innertube

import com.codetrio.spatialflow.model.SongItem
import com.google.gson.JsonObject
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** YouTube identifies each occurrence in a playlist by setVideoId, including repeated tracks. */
internal object YouTubePlaylistEdits {
    private val lock = Mutex()

    private suspend fun videoIds(songs: List<SongItem>): List<String> = songs.map { song ->
        song.videoId?.takeIf { it.isNotBlank() } ?: YouTubeMusic.search("${song.title} ${song.artist}", SearchFilter.SONGS)
            .getOrThrow().items.filterIsInstance<SearchItem.Song>().firstOrNull { candidate ->
                candidate.song.title.equals(song.title.trim(), ignoreCase = true) &&
                    candidate.song.artist.contains(song.artist.trim(), ignoreCase = true)
            }?.song?.videoId ?: error("No matching YouTube recording for ${song.title}")
    }

    suspend fun add(playlistId: String, songs: List<SongItem>) = lock.withLock {
        check(YouTubeMusic.addToPlaylist(playlistId.removePrefix("VL"), videoIds(songs)).getOrThrow()) {
            "YouTube didn't accept the playlist edit."
        }
    }

    suspend fun create(title: String, privacy: String, songs: List<SongItem>) = lock.withLock {
        YouTubeMusic.createPlaylist(title.trim(), privacyStatus = privacy, videoIds = videoIds(songs)).getOrThrow()
    }

    suspend fun delete(playlistId: String) = lock.withLock {
        check(YouTubeMusic.deletePlaylist(playlistId.removePrefix("VL")).getOrThrow()) { "YouTube didn't delete the playlist." }
    }

    suspend fun rename(playlistId: String, name: String) = edit(playlistId, "ACTION_SET_PLAYLIST_NAME") {
        addProperty("playlistName", name.trim())
    }

    suspend fun remove(playlistId: String, song: OnlineSong) = edit(playlistId, "ACTION_REMOVE_VIDEO") {
        addProperty("setVideoId", requireNotNull(song.setVideoId))
        addProperty("removedVideoId", song.videoId)
    }

    suspend fun move(playlistId: String, song: OnlineSong, before: OnlineSong?) = edit(playlistId, "ACTION_MOVE_VIDEO_BEFORE") {
        addProperty("setVideoId", requireNotNull(song.setVideoId))
        if (before != null) addProperty("movedSetVideoIdSuccessor", requireNotNull(before.setVideoId))
    }

    private suspend fun edit(playlistId: String, action: String, fields: JsonObject.() -> Unit) = lock.withLock {
        val payload = JsonObject().apply { addProperty("action", action); fields() }
        check(YouTubeMusic.playlistEditSucceeded(InnerTubeClient.editPlaylist(playlistId, payload))) { "YouTube didn't accept the playlist edit." }
    }
}
