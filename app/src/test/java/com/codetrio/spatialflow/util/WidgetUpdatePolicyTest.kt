package com.codetrio.spatialflow.util

import org.junit.Assert.*
import org.junit.Test

class WidgetUpdatePolicyTest {
    @Test fun zeroWidgetsPerformOneLazyLookupAndNoProgressOrLyricWork() {
        val presence = WidgetPresenceCache()
        val progress = WidgetProgressGate()
        var lookups = 0
        repeat(1000) { tick ->
            val ids = presence.get { lookups++; arrayOf(intArrayOf(), intArrayOf(), intArrayOf()) }
            assertFalse(progress.shouldCheck(ids.any { it.isNotEmpty() }, tick * 250L))
        }
        assertEquals(1, lookups)
    }

    @Test fun lifecycleInvalidationFindsNewWidgetsAndRetainsOtherProviderSizes() {
        val presence = WidgetPresenceCache()
        assertTrue(presence.get { arrayOf(intArrayOf(), intArrayOf(), intArrayOf()) }.all { it.isEmpty() })
        presence.invalidate()
        assertEquals(7, presence.get { arrayOf(intArrayOf(7), intArrayOf(9), intArrayOf()) }[0][0])
        presence.invalidate()
        val afterMediumRemoval = presence.get { arrayOf(intArrayOf(7), intArrayOf(), intArrayOf()) }
        assertTrue(afterMediumRemoval.any { it.isNotEmpty() })
    }

    @Test fun progressChecksAreLimitedToOnePerSecond() {
        val progress = WidgetProgressGate()
        val checks = (0..20).count { progress.shouldCheck(true, it * 250L) }
        assertEquals(6, checks)
    }

    @Test fun binderUpdatesRequireAChangedPercentageOrLyricIndex() {
        val progress = WidgetProgressGate()
        assertTrue(progress.contentChanged(0L, 200_000L, 0))
        assertFalse(progress.contentChanged(500L, 200_000L, 0))
        assertTrue(progress.contentChanged(500L, 200_000L, 1))
        assertTrue(progress.contentChanged(2000L, 200_000L, 1))
        assertFalse(progress.contentChanged(2500L, 200_000L, 1))
        progress.reset()
        assertTrue(progress.contentChanged(2500L, 200_000L, 1))
    }

    @Test fun lyricLookupHandlesEmptyLeadingDuplicateAndSeekPositions() {
        val starts = listOf(100L, 1000L, 1000L, 5000L)
        assertEquals(-1, currentLyricIndex(0, 0L) { error("No lookup without lyrics") })
        assertEquals(0, currentLyricIndex(starts.size, 0L, starts::get))
        assertEquals(2, currentLyricIndex(starts.size, 1000L, starts::get))
        assertEquals(3, currentLyricIndex(starts.size, 60_000L, starts::get))
        assertEquals(0, currentLyricIndex(starts.size, 500L, starts::get))
    }

    @Test fun longLyricsUseLogarithmicLookup() {
        var visits = 0
        assertEquals(12_345, currentLyricIndex(100_000, 12_345_000L) { visits++; it * 1000L })
        assertTrue(visits <= 17)
    }
}
