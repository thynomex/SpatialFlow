package com.codetrio.spatialflow.data.innertube

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancel
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.coroutines.CoroutineContext

@OptIn(ExperimentalCoroutinesApi::class)
class StreamRequestCacheTest {
    @Test
    fun urlAndMetadataConsumersShareOneColdLoad() = runTest {
        val cache = StreamRequestCache<String, String>(backgroundScope, 10, { _, now -> now + 1000 })
        val response = CompletableDeferred<String>()
        var calls = 0
        val url = async { cache.get("song") { calls++; response.await() } }
        val metadata = async { cache.get("song") { calls++; "duplicate" } }
        runCurrent()
        assertEquals(1, calls)
        response.complete("resolved")
        assertEquals("resolved", url.await())
        assertEquals("resolved", metadata.await())
        assertEquals("resolved", cache.get("song") { calls++; "duplicate" })
        assertEquals(1, calls)
    }

    @Test
    fun cancellingOneConsumerPreservesWorkForTheOther() = runTest {
        val cache = StreamRequestCache<String, String>(backgroundScope, 10, { _, now -> now + 1000 })
        val response = CompletableDeferred<String>()
        var cancelled = false
        val first = async {
            cache.get("song") {
                try { response.await() } finally { cancelled = !response.isCompleted }
            }
        }
        val second = async { cache.get("song") { error("Duplicate extraction") } }
        runCurrent()
        first.cancel()
        runCurrent()
        assertFalse(cancelled)
        response.complete("audio")
        assertEquals("audio", second.await())
    }

    @Test
    fun cancellingLastConsumerCancelsObsoleteWork() = runTest {
        val cache = StreamRequestCache<String, String>(backgroundScope, 10, { _, now -> now + 1000 })
        var cancelled = false
        val waiter = async {
            cache.get("song") {
                try { awaitCancellation() } finally { cancelled = true }
            }
        }
        runCurrent()
        waiter.cancel()
        runCurrent()
        assertTrue(cancelled)
        assertEquals("fresh", cache.get("song") { "fresh" })
    }

    @Test
    fun invalidationCancelsOldLoadAndCannotRefillCache() = runTest {
        val cache = StreamRequestCache<String, String>(backgroundScope, 10, { _, now -> now + 1000 })
        val response = CompletableDeferred<String>()
        val old = async { cache.get("song") { response.await() } }
        runCurrent()
        cache.invalidateMatching { it == "song" }
        assertEquals("new", cache.get("song") { "new" })
        response.complete("expired")
        runCurrent()
        assertEquals("new", old.await())
        assertEquals("new", cache.get("song") { "new" })
        assertEquals("new", cache.get("song") { error("Lost fresh entry") })
    }

    @Test
    fun cacheExpiresAndEvictsLeastRecentlyUsedEntries() = runTest {
        var clock = 100L
        val cache = StreamRequestCache<String, String>(backgroundScope, 2, { _, now -> now + 10 }, { clock })
        assertEquals("a", cache.get("a") { "a" })
        assertEquals("b", cache.get("b") { "b" })
        cache.get("a") { error("Must hit cache") }
        cache.get("c") { "c" }
        assertEquals("reloaded b", cache.get("b") { "reloaded b" })
        clock = 110
        assertEquals("reloaded c", cache.get("c") { "reloaded c" })
    }

    @Test
    fun qualitySelectionsNeverShareTheChosenUrl() = runTest {
        val cache = StreamRequestCache<StreamSelectionKey, String>(backgroundScope, 10, { _, now -> now + 1000 })
        val high = StreamSelectionKey("song", StreamQuality.HIGH)
        val saver = StreamSelectionKey("song", StreamQuality.DATA_SAVER)
        assertEquals("256kbps", cache.get(high) { "256kbps" })
        assertEquals("48kbps", cache.get(saver) { "48kbps" })
        cache.invalidateMatching { it.videoId == "song" }
        assertEquals("fresh", cache.get(high) { "fresh" })
    }

    @Test
    fun simultaneousQualityRequestsKeepTheirOwnSelections() = runTest {
        val cache = StreamRequestCache<StreamSelectionKey, String>(backgroundScope, 10, { _, now -> now + 1000 })
        val highResponse = CompletableDeferred<String>()
        val saverResponse = CompletableDeferred<String>()
        val high = async { cache.get(StreamSelectionKey("song", StreamQuality.HIGH)) { highResponse.await() } }
        val saver = async { cache.get(StreamSelectionKey("song", StreamQuality.DATA_SAVER)) { saverResponse.await() } }
        runCurrent()
        saverResponse.complete("48kbps")
        highResponse.complete("256kbps")
        assertEquals("48kbps", saver.await())
        assertEquals("256kbps", high.await())
    }

    @Test
    fun invalidatedLoadIgnoringCancellationCannotReplaceFreshEntry() = runTest {
        val cache = StreamRequestCache<String, String>(backgroundScope, 10, { _, now -> now + 1000 })
        val obsoleteResponse = CompletableDeferred<String>()
        val obsolete = async {
            cache.get("song") { withContext(NonCancellable) { obsoleteResponse.await() } }
        }
        runCurrent()
        cache.invalidateMatching { it == "song" }
        assertEquals("fresh", cache.get("song") { "fresh" })
        obsoleteResponse.complete("stale")
        runCurrent()
        assertEquals("fresh", obsolete.await())
        assertEquals("fresh", cache.get("song") { error("Stale work evicted new result") })
    }

    @Test
    fun rawUrlCacheReloadsBeforeSignedUrlExpires() = runTest {
        var clock = 1_000_000L
        val cache = StreamRequestCache<String, String>(backgroundScope, 10, StreamCachePolicy::expiresAt, { clock })
        assertEquals("https://audio.test/a?expire=1100", cache.get("song") { "https://audio.test/a?expire=1100" })
        clock = 1_040_000L
        assertEquals("https://audio.test/b?expire=2000", cache.get("song") { "https://audio.test/b?expire=2000" })
    }

    @Test
    fun layeredInvalidationClearsRawBeforeFacadeWaitersRejoin() = runTest {
        val raw = StreamRequestCache<String, String>(backgroundScope, 10, { _, now -> now + 1000 })
        val facade = StreamRequestCache<String, String>(backgroundScope, 10, { _, now -> now + 1000 })
        val obsolete = CompletableDeferred<String>()
        val pending = async { facade.get("song") { raw.get("song") { obsolete.await() } } }
        runCurrent()
        raw.clear()
        facade.clear()
        assertEquals("fresh", facade.get("song") { raw.get("song") { "fresh" } })
        obsolete.complete("expired")
        runCurrent()
        assertEquals("fresh", pending.await())
        assertEquals("fresh", facade.get("song") { error("Stale lower cache refill") })
    }

    @Test
    fun invalidationAfterLoadCompletionBeforeConsumerResumesReturnsFreshResult() = runTest {
        val pendingTasks = ArrayDeque<Runnable>()
        val loaderDispatcher = object : CoroutineDispatcher() {
            override fun dispatch(context: CoroutineContext, block: Runnable) { pendingTasks.addLast(block) }
        }
        val loaderScope = CoroutineScope(SupervisorJob() + loaderDispatcher)
        try {
            val cache = StreamRequestCache<String, String>(loaderScope, 10, { _, now -> now + 1000 })
            val waiting = async { cache.get("song") { "stale" } }
            runCurrent()
            pendingTasks.removeFirst().run() // Loader completes; consumer remains queued.
            cache.clear()
            val fresh = async(start = CoroutineStart.UNDISPATCHED) { cache.get("song") { "fresh" } }
            pendingTasks.removeFirst().run()
            runCurrent()
            assertEquals("fresh", fresh.await())
            assertEquals("fresh", waiting.await())
        } finally {
            loaderScope.cancel()
        }
    }

    @Test
    fun failuresAreNotCached() = runTest {
        val cache = StreamRequestCache<String, String>(backgroundScope, 10, { _, now -> now + 1000 })
        assertNull(cache.get("song") { null })
        assertEquals("recovered", cache.get("song") { "recovered" })
    }
}
