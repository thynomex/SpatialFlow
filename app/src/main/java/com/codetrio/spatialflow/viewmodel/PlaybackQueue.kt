package com.codetrio.spatialflow.viewmodel

import com.codetrio.spatialflow.model.SongItem
import java.util.Random

internal fun nextQueueIndex(size: Int, currentIndex: Int, repeatMode: Int, shuffle: Boolean, random: Random): Int {
    if (size == 0) return -1
    if (repeatMode == PlayerSharedViewModel.REPEAT_ONE) return currentIndex.coerceAtLeast(0)
    if (shuffle && size > 1) {
        var next = currentIndex
        while (next == currentIndex) next = random.nextInt(size)
        return next
    }
    return when {
        currentIndex + 1 < size -> currentIndex + 1
        repeatMode == PlayerSharedViewModel.REPEAT_ALL -> 0
        else -> -1
    }
}

internal fun List<SongItem>.indexOfQueueEntry(songId: Long?, preferredIndex: Int?): Int {
    if (songId == null) return -1
    if (preferredIndex != null && getOrNull(preferredIndex)?.id == songId) return preferredIndex
    return indexOfFirst { it.id == songId }
}
