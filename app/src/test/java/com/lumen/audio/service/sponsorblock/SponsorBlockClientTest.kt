package com.lumen.audio.service.sponsorblock

import com.lumen.audio.data.innertube.SharedHttpClients
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import okhttp3.Call
import okhttp3.Callback
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.*
import org.junit.Test
import java.io.IOException

@OptIn(ExperimentalCoroutinesApi::class)
class SponsorBlockClientTest {
    private val intro = setOf("intro")
    private val body = """[{"videoID":"dQw4w9WgXcQ","segments":[
        {"segment":[0,18],"category":"intro","actionType":"skip","UUID":"first"}]}]"""

    private class Server : Call.Factory {
        val calls = mutableListOf<Call>()
        var status = 200
        var body = "[]"
        var failNetwork = false
        var hold = false
        private val pending = ArrayDeque<Pair<Call, Callback>>()

        override fun newCall(request: Request): Call = object : Call by SponsorBlockClient.httpClient.newCall(request) {
            override fun enqueue(responseCallback: Callback) {
                calls.add(this)
                pending.addLast(this to responseCallback)
                if (!hold) reply()
            }
        }

        fun reply() {
            val (call, callback) = pending.removeFirst()
            if (failNetwork) callback.onFailure(call, IOException("Connection lost"))
            else callback.onResponse(call, Response.Builder().request(call.request()).protocol(Protocol.HTTP_1_1)
                .code(status).message("test").body(body.toResponseBody()).build())
        }
    }

    private fun TestScope.client(server: Server, capacity: Int = 256) =
        SponsorBlockClient(this, server, { testScheduler.currentTime }, capacity, StandardTestDispatcher(testScheduler))

    @Test fun privateRequestUsesOnlyFourHexDigitsAndCanonicalSkipFilters() = runTest {
        assertEquals("ba78", SponsorBlockClient.hashPrefix("abc"))
        assertEquals("5f6b", SponsorBlockClient.hashPrefix("dQw4w9WgXcQ"))
        val server = Server().also { it.body = body }
        val client = client(server)
        val video = "dQw4w9WgXcQ"
        val data = client.segments(video, linkedSetOf("sponsor", "garbage", "intro"))
        assertEquals(listOf(SponsorSegment(0, 18_000, SponsorCategory.INTRO, "first")), data)
        val url = server.calls.single().request().url
        assertEquals("GET", server.calls.single().request().method)
        assertEquals("sponsor.ajay.app", url.host)
        assertEquals("/api/skipSegments/5f6b", url.encodedPath)
        assertEquals(setOf("categories", "actionTypes"), url.queryParameterNames)
        assertEquals("""["intro","sponsor"]""", url.queryParameter("categories"))
        assertEquals("""["skip"]""", url.queryParameter("actionTypes"))
        assertFalse(url.toString().contains(video))
        assertSame(data, client.segments(video, linkedSetOf("intro", "sponsor")))
        assertEquals(1, server.calls.size)
        client.segments(video, intro)
        assertEquals(2, server.calls.size)
        assertTrue(client.segments(video, emptySet()).isEmpty())
        assertTrue(client.segments("  ", intro).isEmpty())
        assertEquals(2, server.calls.size)
    }

    @Test fun parsesExactVideoAndNormalizesOnlyValidSelectedSkipIntervals() {
        val json = """[
          {"videoID":"Video","segments":[{"segment":[0,100],"category":"intro","actionType":"skip","UUID":"wrong-video"}]},
          {"videoID":"video","segments":[
            {"segment":[7.5,9.25],"category":"sponsor","actionType":"skip","UUID":"adjacent"},
            {"segment":[3,7],"category":"intro","actionType":"skip","UUID":"overlap"},
            {"segment":[0,3.5],"category":"intro","actionType":"skip","UUID":"first"},
            {"segment":[1,2],"category":"intro","actionType":"skip","UUID":"contained"},
            {"segment":[9.751,10.251],"category":"sponsor","actionType":"skip","UUID":"second"},
            {"segment":[9.25,9.749],"category":"intro","actionType":"skip","UUID":"too-short"},
            {"segment":[11,90],"category":"intro","actionType":"mute","UUID":"mute"},
            {"segment":[11,90],"category":"intro","UUID":"missing-action"},
            {"segment":[11,90],"category":"outro","actionType":"skip","UUID":"disabled"},
            {"segment":[11,90],"category":"unknown","actionType":"skip","UUID":"unknown"},
            {"segment":[11,90],"category":"intro","actionType":"skip","UUID":""},
            {"segment":[-1,100],"category":"intro","actionType":"skip","UUID":"negative"},
            {"segment":[100,20],"category":"intro","actionType":"skip","UUID":"reversed"},
            {"segment":[1,1e999],"category":"intro","actionType":"skip","UUID":"overflow"},
            {"segment":[0,null],"category":"intro","actionType":"skip","UUID":"invalid"},
            {"segment":[0],"category":"intro","actionType":"skip","UUID":"missing-end"}
          ]}]"""
        assertEquals(listOf(SponsorSegment(0, 9_250, SponsorCategory.INTRO, "first"),
            SponsorSegment(9_751, 10_251, SponsorCategory.SPONSOR, "second")),
            SponsorBlockClient.parseSegments(json, "video", setOf("intro", "sponsor")))
    }

    @Test fun dispatcherAndDeadlinesAreIndependentOfPlayback() {
        val http = SponsorBlockClient.httpClient
        for (other in listOf(SharedHttpClients.api, SharedHttpClients.images, SharedHttpClients.streaming)) {
            assertNotSame(other.dispatcher, http.dispatcher)
        }
        assertSame(SharedHttpClients.base.connectionPool, http.connectionPool)
        assertEquals(4, http.dispatcher.maxRequests)
        assertEquals(2, http.dispatcher.maxRequestsPerHost)
        assertEquals(2_500, http.connectTimeoutMillis)
        assertEquals(3_000, http.readTimeoutMillis)
        assertEquals(4_000, http.callTimeoutMillis)
    }

    @Test fun caches404AndEmptyBucketsForSixHours() = runTest {
        val server = Server()
        val client = client(server)
        server.status = 404
        assertTrue(client.segments("missing", intro).isEmpty())
        server.status = 200
        server.body = body
        assertTrue(client.segments("another-video", intro).isEmpty())
        advanceTimeBy(6 * 60 * 60_000L - 1)
        client.segments("missing", intro)
        client.segments("another-video", intro)
        assertEquals(2, server.calls.size)
        advanceTimeBy(1)
        client.segments("missing", intro)
        client.segments("another-video", intro)
        assertEquals(4, server.calls.size)
    }

    @Test fun evictsLeastRecentlyUsedEntryAcrossPositiveAndNegativeHits() = runTest {
        val server = Server().also { it.body = body }
        val client = client(server, capacity = 2)
        val video = "dQw4w9WgXcQ"
        val first = client.segments(video, intro)
        client.segments("cold", intro)
        assertSame(first, client.segments(video, intro))
        client.segments("new", intro)
        assertSame(first, client.segments(video, intro))
        assertEquals(3, server.calls.size)
        client.segments("cold", intro)
        assertEquals(4, server.calls.size)
    }

    @Test fun prefetchAndPlaybackShareOneRequestAndCancelIndependently() = runTest {
        val server = Server().also { it.hold = true; it.body = body }
        val client = client(server)
        val video = "dQw4w9WgXcQ"
        val prefetch = async { client.segments(video, intro) }
        val active = async { client.segments(video, intro) }
        runCurrent()
        assertFalse(active.isCompleted)
        val call = server.calls.single()
        prefetch.cancelAndJoin()
        assertFalse(call.isCanceled())
        server.reply()
        val data = active.await()
        assertEquals(18_000L, data.single().endMs)
        val handoff = async(start = CoroutineStart.UNDISPATCHED) { client.segments(video, intro) }
        assertTrue("Warm handoff must finish in the calling callback", handoff.isCompleted)
        assertSame(data, handoff.await())
        assertEquals(1, server.calls.size)
        val abandoned = async { client.segments("abandoned", intro) }
        runCurrent()
        abandoned.cancelAndJoin()
        assertTrue(server.calls.last().isCanceled())
        server.reply()
    }

    @Test fun successFromAnOlderInFlightRequestCannotReopenARateLimitedCircuit() = runTest {
        val server = Server().also { it.hold = true }
        val client = client(server)
        val limited = async { client.segments("limited", intro) }
        val other = async { client.segments("dQw4w9WgXcQ", intro) }
        runCurrent()
        server.status = 429
        server.reply()
        limited.await()
        server.status = 200
        server.body = body
        server.reply()
        assertEquals(1, other.await().size)
        assertTrue(client.segments("blocked", intro).isEmpty())
        assertEquals(2, server.calls.size)
    }

    @Test fun consecutiveNetworkAndServerFailuresOpenCircuitAndOnlyOneRequestProbesRecovery() = runTest {
        val server = Server().also { it.body = body }
        val client = client(server)
        val cached = client.segments("dQw4w9WgXcQ", intro)
        server.failNetwork = true
        client.segments("failed", intro)
        server.failNetwork = false
        server.status = 503
        repeat(2) { client.segments("failed", intro) }
        repeat(20) { client.segments("blocked-$it", intro) }
        assertSame(cached, client.segments("dQw4w9WgXcQ", intro))
        assertEquals(4, server.calls.size)
        advanceTimeBy(60_000)
        server.hold = true
        val probe = async { client.segments("probe", intro) }
        runCurrent()
        assertTrue(client.segments("waiting", intro).isEmpty())
        assertEquals(5, server.calls.size)
        server.status = 404
        server.reply()
        probe.await()
        server.hold = false
        client.segments("waiting", intro)
        assertEquals(6, server.calls.size)
    }

    @Test fun rateLimitOpensImmediatelyAndBackoffCapsAtFiveMinutesThenResets() = runTest {
        val server = Server().also { it.status = 429 }
        val client = client(server)
        client.segments("limited", intro)
        for (wait in listOf(60_000L, 120_000L, 240_000L, 300_000L, 300_000L)) {
            val count = server.calls.size
            advanceTimeBy(wait - 1)
            client.segments("probe", intro)
            assertEquals(count, server.calls.size)
            advanceTimeBy(1)
            client.segments("probe", intro)
            assertEquals(count + 1, server.calls.size)
        }
        server.status = 200
        server.body = body
        advanceTimeBy(300_000L)
        assertEquals(1, client.segments("dQw4w9WgXcQ", intro).size)
        server.status = 429
        client.segments("limited", intro)
        val count = server.calls.size
        advanceTimeBy(60_000L)
        client.segments("probe", intro)
        assertEquals(count + 1, server.calls.size)
    }

    @Test fun malformedResponsesAndUnexpectedHttpErrorsAreRetriable() = runTest {
        val server = Server().also { it.body = "{}" }
        val client = client(server)
        val video = "dQw4w9WgXcQ"
        assertTrue(client.segments(video, intro).isEmpty())
        server.status = 403
        assertTrue(client.segments(video, intro).isEmpty())
        server.status = 200
        server.body = body
        assertEquals(1, client.segments(video, intro).size)
        assertEquals(3, server.calls.size)
    }
}
