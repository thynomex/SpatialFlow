package com.codetrio.spatialflow.data.innertube

import com.google.gson.JsonObject
import com.google.gson.JsonParser
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class PlayerWebMetadataCacheTest {
    private fun response(expiry: String = "") = JsonParser.parseString("""
        {"playbackTracking":{
          "videostatsPlaybackUrl":{"baseUrl":"https://music.youtube.com/playback$expiry"},
          "videostatsWatchtimeUrl":{"baseUrl":"https://music.youtube.com/watchtime$expiry"}},
         "playerConfig":{"audioConfig":{"loudnessDb":-4.5},"playbackStartConfig":{"startSeconds":17}}}
    """).asJsonObject

    @Test fun trackingLoudnessAndResumeCoalesceOneColdPost() = runTest {
        val pending = CompletableDeferred<JsonObject>()
        var calls = 0
        val cache = PlayerWebMetadataCache(backgroundScope, { calls++; pending.await() })
        val tracking = async { cache.get("video")!!.playbackUrl }
        val loudness = async { cache.get("video")!!.loudnessDb }
        val resume = async { cache.get("video")!!.startSeconds }
        runCurrent()
        assertEquals(1, calls)
        pending.complete(response())
        assertEquals("https://music.youtube.com/playback", tracking.await())
        assertEquals(-4.5f, loudness.await())
        assertEquals(17L, resume.await())
        assertNotNull(cache.get("video"))
        assertEquals(1, calls)
    }

    @Test fun absentOptionalFieldsAreCachedWithoutRepeatedPosts() = runTest {
        var calls = 0
        val cache = PlayerWebMetadataCache(backgroundScope, { calls++; JsonObject() })
        val empty = cache.get("video")!!
        assertNull(empty.playbackUrl)
        assertNull(empty.watchtimeUrl)
        assertNull(empty.loudnessDb)
        assertEquals(0L, empty.startSeconds)
        assertEquals(empty, cache.get("video"))
        assertEquals(1, calls)
    }

    @Test fun explicitNullMetadataFieldsAreTreatedAsAbsent() = runTest {
        val cache = PlayerWebMetadataCache(backgroundScope, { JsonParser.parseString("""
            {"playbackTracking":{"videostatsPlaybackUrl":{"baseUrl":null}},
             "playerConfig":{"audioConfig":{"loudnessDb":null},"playbackStartConfig":{"startSeconds":null}}}
        """).asJsonObject })
        val result = cache.get("video")!!
        assertNull(result.playbackUrl)
        assertNull(result.loudnessDb)
        assertEquals(0L, result.startSeconds)
    }

    @Test fun fiveMinuteExpiryAndSignedUrlDeadlineAreBothHonored() = runTest {
        var timestamp = 1_000_000L
        var calls = 0
        val cache = PlayerWebMetadataCache(backgroundScope, { calls++; response("?expire=1120") }, now = { timestamp })
        cache.get("video")
        timestamp += 59_999L
        cache.get("video")
        assertEquals(1, calls)
        timestamp++
        cache.get("video")
        assertEquals(2, calls)

        val plain = PlayerWebMetadataCache(backgroundScope, { calls++; response() }, now = { timestamp })
        plain.get("other")
        timestamp += 299_999L
        plain.get("other")
        assertEquals(3, calls)
        timestamp++
        plain.get("other")
        assertEquals(4, calls)
    }

    @Test fun perVideoInvalidationAndLogoutClearForceFreshMetadata() = runTest {
        val calls = mutableMapOf<String, Int>()
        val cache = PlayerWebMetadataCache(backgroundScope, { id ->
            calls[id] = (calls[id] ?: 0) + 1
            response()
        })
        cache.get("a"); cache.get("b")
        cache.invalidate("a")
        cache.get("a"); cache.get("b")
        assertEquals(mapOf("a" to 2, "b" to 1), calls)
        cache.clear()
        cache.get("a"); cache.get("b")
        assertEquals(mapOf("a" to 3, "b" to 2), calls)
    }

    @Test fun boundedCacheEvictsLeastRecentlyUsedVideo() = runTest {
        val calls = mutableMapOf<String, Int>()
        val cache = PlayerWebMetadataCache(backgroundScope, { id ->
            calls[id] = (calls[id] ?: 0) + 1; response()
        }, maxEntries = 2)
        cache.get("a"); cache.get("b"); cache.get("a"); cache.get("c"); cache.get("b")
        assertEquals(mapOf("a" to 1, "b" to 2, "c" to 1), calls)
    }

    @Test fun cancellingOneConsumerPreservesPostAndCancellingLastAbortsIt() = runTest {
        var cancelled = false
        val cache = PlayerWebMetadataCache(backgroundScope, {
            try { awaitCancellation() } finally { cancelled = true }
        })
        val tracking = async { cache.get("video") }
        val resume = async { cache.get("video") }
        runCurrent()
        tracking.cancel()
        runCurrent()
        assertFalse(cancelled)
        resume.cancel()
        runCurrent()
        assertTrue(cancelled)
    }

    @Test fun invalidationCancelsOldPostAndWaitersRejoinFreshGeneration() = runTest {
        var calls = 0
        var cancelled = false
        val cache = PlayerWebMetadataCache(backgroundScope, {
            calls++
            if (calls == 1) {
                try { awaitCancellation() } finally { cancelled = true }
            } else response()
        })
        val pending = async { cache.get("video") }
        runCurrent()
        cache.clear()
        assertEquals(17L, pending.await()!!.startSeconds)
        assertTrue(cancelled)
        assertEquals(2, calls)
    }

    @Test fun guestResumeAndTelemetryNeverStartAudioExtractionOrHttpCalls() = runTest {
        val previous = InnerTubeClient.cookie
        try {
            InnerTubeClient.cookie = null
            val telemetry = YouTubeTelemetryManager(SharedHttpClients.api) { InnerTubeClient }
            val before = SharedHttpClients.api.dispatcher.runningCallsCount()
            telemetry.onSongChanged("video", 120_000L)
            telemetry.onPlaybackStateChanged(true)
            telemetry.updateProgress(30_000L)
            assertEquals(0L, YouTubeMusic.getPlaybackPosition("video").getOrThrow())
            assertEquals(before, SharedHttpClients.api.dispatcher.runningCallsCount())
            telemetry.destroy()
            telemetry.destroy()
            InnerTubeClient.cookie = "SAPISID=test"
            telemetry.onSongChanged("another", 120_000L)
            assertEquals(before, SharedHttpClients.api.dispatcher.runningCallsCount())
        } finally {
            InnerTubeClient.cookie = previous
        }
    }
}
