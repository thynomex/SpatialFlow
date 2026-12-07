package com.codetrio.spatialflow.viewmodel

import com.codetrio.spatialflow.model.SongItem
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class MetadataStateTest {
    @Test
    fun sameIdSongReplacementUpdatesTheValueAndBothCollectorsWithoutClearingSelection() = runTest {
        val original = song(1, "Old title", "Old artist")
        val edited = song(1, "Edited title", "Edited artist")
        assertEquals(original, edited)
        val state = MetadataState<SongItem?>(original)
        val values = state.asStateFlow()
        val collected = mutableListOf<SongItem?>()
        val snapshots = mutableListOf<MetadataSnapshot<SongItem?>>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { values.collect { collected.add(it) } }
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { state.snapshots.collect { snapshots.add(it) } }

        state.value = edited

        assertEquals(2, collected.size)
        assertSame(original, collected[0])
        assertSame(edited, collected[1])
        assertSame(edited, values.value)
        assertSame(edited, values.replayCache.single())
        assertSame(edited, state.snapshots.value.value)
        assertNotSame(snapshots[0], snapshots[1])
        assertFalse("An edit must not insert a null selection", collected.any { it == null })
        assertEquals("Edited title", collected.last()!!.title)
        assertEquals("Edited artist", collected.last()!!.artist)
        // Reusing the exact object is still conflated, including its identity holder.
        val publishedSnapshot = state.snapshots.value
        state.value = edited
        assertSame(publishedSnapshot, state.snapshots.value)
        assertEquals(2, collected.size)
        assertEquals(2, snapshots.size)
    }

    @Test
    fun equalIdQueuesPublishReplacementObjectsWithoutReorderingOrLosingOtherSongs() = runTest {
        val first = song(1, "First", "Artist")
        val duplicate = song(1, "Different file", "Other artist")
        val unchanged = song(2, "Unchanged", "Artist")
        val original = listOf(first, duplicate, unchanged, first)
        val edited = song(1, "Edited first", "Edited artist")
        val replacement = listOf(edited, duplicate, unchanged, edited)
        assertEquals(original, replacement)
        val state = MetadataState(original)
        val collected = mutableListOf<List<SongItem>>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            state.asStateFlow().collect { collected.add(it) }
        }

        state.value = replacement

        assertEquals(2, collected.size)
        assertSame(replacement, state.asStateFlow().value)
        assertSame(replacement, state.snapshots.value.value)
        assertSame(edited, collected.last()[0])
        assertSame(duplicate, collected.last()[1])
        assertSame(unchanged, collected.last()[2])
        assertSame(edited, collected.last()[3])
        val sameMetadataNewList = replacement.toList()
        state.value = sameMetadataNewList
        assertEquals(3, collected.size)
        assertSame(sameMetadataNewList, collected.last())
    }

    @Test
    fun replayAndLateCollectorsSeeTheLatestIdentityWithoutAnActiveCollector() = runTest {
        val original = song(1, "Old", "Artist")
        val intermediate = song(1, "Intermediate", "Artist")
        val latest = song(1, "Latest", "Artist")
        val state = MetadataState<SongItem?>(original)
        state.value = intermediate
        state.value = latest
        assertSame(latest, state.value)
        assertSame(latest, state.asStateFlow().replayCache.single())
        val collected = mutableListOf<SongItem?>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            state.asStateFlow().collect { collected.add(it) }
        }
        assertEquals(1, collected.size)
        assertSame(latest, collected.single())
    }

    @Test
    fun nullTransitionsAreExplicitAndRepeatedNullAssignmentsAreConflated() = runTest {
        val state = MetadataState<SongItem?>(null)
        val selected = song(1, "Selected", "Artist")
        val collected = mutableListOf<SongItem?>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            state.asStateFlow().collect { collected.add(it) }
        }
        val empty = state.snapshots.value
        state.value = null
        assertSame(empty, state.snapshots.value)
        state.value = selected
        state.value = null
        val cleared = state.snapshots.value
        state.value = null
        assertSame(cleared, state.snapshots.value)
        assertEquals(3, collected.size)
        assertNull(collected[0])
        assertSame(selected, collected[1])
        assertNull(collected[2])
        assertNull(state.asStateFlow().value)
    }

    @Test
    fun metadataReplacementCancelsPreviousCollectLatestWorkForTheSameId() = runTest {
        val original = song(1, "Old", "Artist")
        val edited = song(1, "Edited", "Artist")
        val state = MetadataState<SongItem?>(original)
        val started = mutableListOf<SongItem?>()
        val originalCancelled = CompletableDeferred<Unit>()
        val collection = backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            state.asStateFlow().collectLatest { selected ->
                started.add(selected)
                try {
                    awaitCancellation()
                } finally {
                    if (selected === original) originalCancelled.complete(Unit)
                }
            }
        }
        runCurrent()
        assertSame(original, started.single())

        state.value = edited
        runCurrent()

        assertTrue(originalCancelled.isCompleted)
        assertEquals(2, started.size)
        assertSame(edited, started.last())
        assertSame(edited, state.value)
        collection.cancel()
    }

    private fun song(id: Long, title: String, artist: String) =
        SongItem(id, title, artist, 10L, "/music/$id.mp3", 180_000L, 0L, "/music/$id.mp3")
}
