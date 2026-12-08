package com.codetrio.spatialflow.viewmodel

import com.codetrio.spatialflow.model.SongItem
import com.codetrio.spatialflow.viewmodel.PlayerSharedViewModel.Companion.REPEAT_ALL
import com.codetrio.spatialflow.viewmodel.PlayerSharedViewModel.Companion.REPEAT_OFF
import com.codetrio.spatialflow.viewmodel.PlayerSharedViewModel.Companion.REPEAT_ONE
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Random

class PlaybackQueueTest {
    @Test
    fun nextHonorsQueueBoundariesAndPlaybackModes() {
        val random = Random(2L)
        assertEquals(-1, nextQueueIndex(0, -1, REPEAT_ALL, true, random))
        assertEquals(0, nextQueueIndex(3, -1, REPEAT_OFF, false, random))
        assertEquals(-1, nextQueueIndex(3, 2, REPEAT_OFF, false, random))
        assertEquals(0, nextQueueIndex(3, 2, REPEAT_ALL, false, random))
        assertEquals(1, nextQueueIndex(3, 1, REPEAT_ONE, true, random))
        repeat(10) { assertTrue(nextQueueIndex(3, 1, REPEAT_OFF, true, random) in listOf(0, 2)) }
    }

    @Test
    fun nativeTransitionUsesThePreparedOccurrenceInsteadOfTheFirstMatchingId() {
        val first = SongItem(7, "First", "Artist", 0, null, 0, 0, null)
        val second = first.copy(title = "Second file")
        val last = first.copy(id = 8)
        val songs = listOf(first, second, first, last)
        assertEquals(1, songs.indexOfQueueEntry(7, 1))
        assertEquals(2, songs.indexOfQueueEntry(7, 2))
        assertEquals(3, songs.indexOfQueueEntry(8, 1))
        assertEquals(0, songs.indexOfQueueEntry(7, null))
        assertEquals(-1, songs.indexOfQueueEntry(9, 2))
    }
}
