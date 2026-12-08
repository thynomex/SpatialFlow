package com.codetrio.spatialflow.viewmodel

import com.codetrio.spatialflow.model.SongItem
import java.util.Random

internal fun nextQueueIndex(
    size: Int,
    currentIndex: Int,
    repeatMode: Int,
    shuffle: Boolean,
    random: Random,
    pendingIndex: Int? = null,
    preparedIndex: Int? = null
): Int {
    if (size == 0) return -1
    val fromIndex = pendingIndex ?: currentIndex
    if (repeatMode == PlayerSharedViewModel.REPEAT_ONE) return fromIndex.coerceAtLeast(0)
    if (shuffle && size > 1) {
        if (pendingIndex == null && preparedIndex != null && preparedIndex in 0 until size && preparedIndex != fromIndex) {
            return preparedIndex
        }
        var next = fromIndex
        while (next == fromIndex) next = random.nextInt(size)
        return next
    }
    return when {
        fromIndex + 1 < size -> fromIndex + 1
        repeatMode == PlayerSharedViewModel.REPEAT_ALL -> 0
        else -> -1
    }
}

internal fun previousQueueIndex(
    size: Int,
    currentIndex: Int,
    pendingIndex: Int?,
    positionMs: Int,
    repeatMode: Int,
    shuffle: Boolean,
    random: Random
): Int? {
    if (size == 0 || (pendingIndex == null && positionMs > 3_000)) return null
    val fromIndex = pendingIndex ?: currentIndex
    return when {
        shuffle && size > 1 -> nextQueueIndex(size, fromIndex, PlayerSharedViewModel.REPEAT_OFF, true, random)
        fromIndex > 0 -> fromIndex - 1
        repeatMode == PlayerSharedViewModel.REPEAT_ALL -> size - 1
        else -> pendingIndex
    }
}

internal fun List<SongItem>.indexOfQueueEntry(songId: Long?, preferredIndex: Int?): Int {
    if (songId == null) return -1
    if (preferredIndex != null && getOrNull(preferredIndex)?.id == songId) return preferredIndex
    return indexOfFirst { it.id == songId }
}
