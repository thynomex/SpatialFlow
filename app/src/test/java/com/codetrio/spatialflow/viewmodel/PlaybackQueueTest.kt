package com.codetrio.spatialflow.viewmodel

import com.codetrio.spatialflow.model.SongItem
import com.codetrio.spatialflow.viewmodel.PlayerSharedViewModel.Companion.REPEAT_ALL
import com.codetrio.spatialflow.viewmodel.PlayerSharedViewModel.Companion.REPEAT_OFF
import com.codetrio.spatialflow.viewmodel.PlayerSharedViewModel.Companion.REPEAT_ONE
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Random

class PlaybackQueueTest {
    @Test
    fun rapidNextAdvancesPastThePendingOccurrenceWhileAutomaticNextUsesTheAudibleOne() {
        val random = Random(4L)
        assertEquals(1, nextQueueIndex(4, 0, REPEAT_OFF, false, random))
        assertEquals(2, nextQueueIndex(4, 0, REPEAT_OFF, false, random, pendingIndex = 1))
        assertEquals(-1, nextQueueIndex(4, 0, REPEAT_OFF, false, random, pendingIndex = 3))
        assertEquals(0, nextQueueIndex(4, 0, REPEAT_ALL, false, random, pendingIndex = 3))
        assertEquals(2, nextQueueIndex(4, 0, REPEAT_ONE, false, random, pendingIndex = 2))
        repeat(10) { assertTrue(nextQueueIndex(4, 0, REPEAT_OFF, true, random, pendingIndex = 2) != 2) }
    }

    @Test
    fun previousUsesPendingSelectionEvenIfTheAudibleTrackHasPlayedForMinutes() {
        val random = Random(5L)
        assertNull(previousQueueIndex(4, 1, null, 3_001, REPEAT_OFF, false, random))
        assertEquals(0, previousQueueIndex(4, 1, null, 3_000, REPEAT_OFF, false, random))
        assertEquals(1, previousQueueIndex(4, 0, 2, 90_000, REPEAT_OFF, false, random))
        assertEquals(0, previousQueueIndex(4, 2, 0, 90_000, REPEAT_OFF, false, random))
        assertEquals(3, previousQueueIndex(4, 2, 0, 90_000, REPEAT_ALL, false, random))
        repeat(10) { assertTrue(previousQueueIndex(4, 0, 2, 90_000, REPEAT_OFF, true, random) != 2) }
    }

    @Test
    fun shuffleNextReusesThePreparedOccurrenceUnlessTheUserAlreadySkippedPastIt() {
        val random = Random(6L)
        assertEquals(3, nextQueueIndex(4, 0, REPEAT_ALL, true, random, preparedIndex = 3))
        assertEquals(0, nextQueueIndex(4, 0, REPEAT_ONE, true, random, preparedIndex = 3))
        assertEquals(1, nextQueueIndex(4, 0, REPEAT_OFF, false, random, preparedIndex = 3))
        repeat(10) {
            assertTrue(nextQueueIndex(4, 0, REPEAT_ALL, true, random, pendingIndex = 3, preparedIndex = 3) != 3)
        }
    }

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
