package com.codetrio.spatialflow.ui.player

import com.codetrio.spatialflow.model.SongItem

/** IDs alone are ambiguous when a queue repeats a track or online IDs collide. */
internal class QueueSongKeys {
    private var source: List<SongItem>? = null
    private var keys: List<Any> = emptyList()

    fun forSongs(songs: List<SongItem>): List<Any> {
        if (source === songs) return keys
        val counts = songs.groupingBy { it.id }.eachCount()
        val occurrences = HashMap<String, Int>()
        keys = songs.map { song ->
            if (counts[song.id] == 1) song.id else {
                val location = song.videoId ?: song.path ?: song.data.orEmpty()
                val identity = "${song.id}:${location.length}:$location"
                val occurrence = occurrences[identity] ?: 0
                occurrences[identity] = occurrence + 1
                "$identity:$occurrence"
            }
        }
        source = songs
        return keys
    }
}
