package com.codetrio.spatialflow.viewmodel

import com.codetrio.spatialflow.model.SongItem
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class LibrarySourceSnapshotTest {
    @Test fun sameIdsWithEditedMetadataPublishANewSnapshot() = runTest {
        val original = listOf(song(1, "Old", 10), song(2, "Other", 20))
        val edited = listOf(song(1, "New", 30), original[1])
        assertEquals(original, edited)
        val state = MutableStateFlow(LibrarySourceSnapshot(original))
        val collected = mutableListOf<LibrarySourceSnapshot>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { state.collect { collected.add(it) } }

        state.value = LibrarySourceSnapshot(edited)

        assertEquals(2, collected.size)
        assertSame(edited, state.value.songs)
        assertSame(edited[0], collected.last().songs[0])
        assertEquals("New", collected.last().songs[0].title)
        assertEquals(30L, collected.last().songs[0].albumId)
    }

    @Test fun replacementSnapshotsRemainDistinctEvenWhenListsCompareEqual() {
        val original = listOf(song(1, "Old", 10))
        val edited = listOf(song(1, "New", 20))
        val first = LibrarySourceSnapshot(original)
        val second = LibrarySourceSnapshot(edited)
        val distinct = setOf(first, second)
        assertEquals(2, distinct.size)
        assertSame(original, first.songs)
        assertSame(edited, second.songs)
    }

    private fun song(id: Long, title: String, album: Long) =
        SongItem(id, title, "Artist", album, "/music/$id.mp3", 180_000, 0, "/music/$id.mp3")
}
