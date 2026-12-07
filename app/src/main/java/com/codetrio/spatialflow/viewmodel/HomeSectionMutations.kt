package com.codetrio.spatialflow.viewmodel

import com.codetrio.spatialflow.data.innertube.HomeSection
import com.codetrio.spatialflow.data.innertube.OnlineSong
import com.codetrio.spatialflow.data.innertube.SearchItem

/** Apply local feedback to the current feed without fetching any replacement sections. */
internal fun updateHomeSections(
    sections: List<HomeSection>,
    pinnedSongs: List<OnlineSong>,
    notInterested: Set<String>,
    previousPinnedIds: Set<String> = emptySet()
): List<HomeSection> {
    val pinned = pinnedSongs.filterNot { it.videoId in notInterested }.map { SearchItem.Song(it) }
    var foundSpeedDial = false
    val updated = sections.mapNotNull { section ->
        val isSpeedDial = section.title.contains("speed dial", ignoreCase = true)
        val retained = section.items.filterNot { item ->
            item is SearchItem.Song && (item.song.videoId in notInterested ||
                isSpeedDial && item.song.videoId in previousPinnedIds)
        }
        val items = if (isSpeedDial && !foundSpeedDial) {
            foundSpeedDial = true
            (pinned + retained).distinctBy(::homeItemIdentity).take(9)
        } else retained
        when {
            items.isEmpty() -> null
            items == section.items -> section
            else -> section.copy(items = items)
        }
    }.toMutableList()
    if (!foundSpeedDial && pinned.isNotEmpty()) {
        val index = if (updated.firstOrNull()?.title?.contains("personalized mix", ignoreCase = true) == true) 1 else 0
        updated.add(index, HomeSection("Speed dial", pinned.distinctBy { it.song.videoId }.take(9)))
    }
    return updated
}

private fun homeItemIdentity(item: SearchItem): String = when (item) {
    is SearchItem.Song -> "song:${item.song.videoId}"
    is SearchItem.Album -> "album:${item.album.browseId}"
    is SearchItem.Artist -> "artist:${item.artist.browseId}"
    is SearchItem.Playlist -> "playlist:${item.playlist.playlistId}"
}
