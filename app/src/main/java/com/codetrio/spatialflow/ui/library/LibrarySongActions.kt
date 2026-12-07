package com.codetrio.spatialflow.ui.library

import androidx.compose.runtime.Stable
import com.codetrio.spatialflow.model.SongItem

/** One shared handler for library rows; implementations gate actions against the current request. */
@Stable
internal interface LibrarySongActions {
    fun isReady(): Boolean
    fun onClick(song: SongItem)
    fun onLongClick(song: SongItem)
    fun onQueueNext(song: SongItem)
    fun onQueue(song: SongItem)
}
