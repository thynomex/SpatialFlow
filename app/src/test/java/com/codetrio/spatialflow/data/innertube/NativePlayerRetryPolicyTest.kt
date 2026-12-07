package com.codetrio.spatialflow.data.innertube

import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test

class NativePlayerRetryPolicyTest {
    @Test fun invalidatedTrackBypassesNativeUntilTheRetryDeadline() {
        var now = 0L
        val policy = NativePlayerRetryPolicy(now = { now })
        assertTrue(policy.shouldTryNative("video"))
        policy.invalidate("video")
        assertFalse(policy.shouldTryNative("video"))
        assertTrue(policy.shouldTryNative("another"))
        now = 59_999L
        assertFalse(policy.shouldTryNative("video"))
        now++
        assertTrue(policy.shouldTryNative("video"))
    }

    @Test fun logoutClearAndBoundedEvictionRestoreNativeEligibility() {
        val policy = NativePlayerRetryPolicy(now = { 0L }, maxEntries = 2)
        policy.invalidate("oldest"); policy.invalidate("b"); policy.invalidate("c")
        assertTrue(policy.shouldTryNative("oldest"))
        assertFalse(policy.shouldTryNative("b"))
        policy.clear()
        assertTrue(policy.shouldTryNative("b"))
        assertTrue(policy.shouldTryNative("c"))
    }

    @Test fun aRejectedCdnUrlRecoversThroughNewPipeWithoutAnotherNativeRequest() = runTest {
        val policy = NativePlayerRetryPolicy()
        policy.invalidate("video")
        val stream = StreamData("https://cdn.example/audio", "audio/mp4; codecs=\"mp4a.40.2\"", 128_000,
            1000L, null, itag = 140, codec = "mp4a.40.2", lastModified = 100L, isProgressive = true)
        val fallback = PlayerResult("video", "Title", "Artist", null, 1000L, listOf(stream))
        var nativeRequests = 0
        var newPipeRequests = 0
        val selected = PlayerStreamSelection.nativeFirst("video", StreamQuality.HIGH, {
            if (!policy.shouldTryNative("video")) null else { nativeRequests++; fallback }
        }, { newPipeRequests++; fallback })
        assertEquals(fallback, selected)
        assertEquals(0, nativeRequests)
        assertEquals(1, newPipeRequests)
    }
}
