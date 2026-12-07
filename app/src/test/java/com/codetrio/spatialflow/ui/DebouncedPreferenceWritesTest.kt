package com.codetrio.spatialflow.ui

import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
class DebouncedPreferenceWritesTest {
    @Test fun sliderFramesCommitOnlyFinalValuesAfterTheQuietPeriod() = runTest {
        val commits = mutableListOf<Map<String, Number>>()
        val writer = DebouncedPreferenceWrites(backgroundScope) { commits.add(it) }
        repeat(60) { frame ->
            writer.set("strength", frame.toFloat())
            advanceTimeBy(8)
        }
        writer.set("cache", 512)
        advanceTimeBy(249)
        assertTrue(commits.isEmpty())
        advanceTimeBy(1)
        runCurrent()
        assertEquals(listOf(mapOf("strength" to 59f, "cache" to 512)), commits)
    }

    @Test fun disposalFlushesPendingValuesAndImportCanDiscardThem() = runTest {
        val commits = mutableListOf<Map<String, Number>>()
        val writer = DebouncedPreferenceWrites(backgroundScope) { commits.add(it) }
        writer.set("duration", 4f)
        writer.flush()
        writer.set("duration", 9f)
        writer.discard()
        advanceTimeBy(500)
        runCurrent()
        assertEquals(listOf(mapOf("duration" to 4f)), commits)
    }
}
