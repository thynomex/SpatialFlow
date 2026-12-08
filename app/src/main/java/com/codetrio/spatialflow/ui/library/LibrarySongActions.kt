package com.codetrio.spatialflow.ui.library

import androidx.compose.runtime.Stable
import com.codetrio.spatialflow.model.SongItem

/** One shared handler for library rows; implementations gate actions against the current request. */
@Stable
internal interface LibrarySongActions {
    fun onClick(rowIndex: Int)
    fun onLongClick(rowIndex: Int)
    fun onCollectionLongClick(songs: List<SongItem>, index: Int) {}
    fun onQueueNext(song: SongItem)
    fun onQueue(song: SongItem)
}
