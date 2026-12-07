package com.codetrio.spatialflow.data.innertube

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class StreamCachePolicyTest {
    @Test
    fun signedExpiryKeepsOneMinuteOfSafety() {
        val now = 1_000_000L
        assertEquals(1_940_000L, StreamCachePolicy.expiresAt("https://audio.test/song?expire=2000&x=y", now))
        assertTrue(StreamCachePolicy.expiresAt("https://audio.test/song?expire=1000", now) <= now)
    }

    @Test
    fun unknownOrLongLivedUrlsHaveBoundedLifetime() {
        val now = 1_000_000L
        listOf("https://audio.test/a", "https://audio.test/a?expire=nope",
            "https://audio.test/a?expire=9999999999999999999",
            "https://audio.test/a?expire=10000000").forEach { url ->
            assertEquals(now + StreamCachePolicy.MAX_AGE_MS, StreamCachePolicy.expiresAt(url, now))
        }
    }

    @Test
    fun dataSaverOverridesHighAndSelectionSortsUnknownFormatsSafely() {
        assertEquals(StreamQuality.DATA_SAVER, StreamQuality.fromPreferences("High", true))
        assertEquals(StreamQuality.DATA_SAVER, StreamQuality.fromPreferences("Data Saver", false))
        val shuffled = listOf(256, 0, 48, -1, 128)
        assertEquals(48, StreamCachePolicy.select(shuffled, StreamQuality.DATA_SAVER) { it })
        assertEquals(128, StreamCachePolicy.select(shuffled, StreamQuality.NORMAL) { it })
        assertEquals(256, StreamCachePolicy.select(shuffled, StreamQuality.HIGH) { it })
    }
}
