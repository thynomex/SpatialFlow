package com.codetrio.spatialflow.data.spotify

import com.codetrio.spatialflow.data.innertube.SharedHttpClients
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import okhttp3.Call
import okhttp3.Callback
import okhttp3.MediaType
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody
import okio.Buffer
import okio.BufferedSource
import okio.ForwardingSource
import okio.buffer
import org.junit.Assert.*
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class SpotifyHttpTest {
    private class FakeCall : Call by SharedHttpClients.api.newCall(Request.Builder().url("https://api.spotify.com/v1/me").build()) {
        lateinit var callback: Callback
        var cancelled = false
        override fun enqueue(responseCallback: Callback) { callback = responseCallback }
        override fun cancel() { cancelled = true }
        fun respond(body: ResponseBody, code: Int = 200) {
            callback.onResponse(this, Response.Builder().request(request()).protocol(Protocol.HTTP_1_1)
                .message("test").code(code).header("ETag", "tag").body(body).build())
        }
    }

    private class TrackingBody(value: String = "{}", onRead: () -> Unit = {}) : ResponseBody() {
        var closed = false
        private val content = object : ForwardingSource(Buffer().writeUtf8(value)) {
            override fun read(sink: Buffer, byteCount: Long): Long { onRead(); return super.read(sink, byteCount) }
            override fun close() { closed = true; super.close() }
        }.buffer()
        override fun contentType(): MediaType? = null
        override fun contentLength() = -1L
        override fun source(): BufferedSource = content
    }

    @Test fun sharesExistingSocketsDnsAndDispatcherWithoutRedirectCredentialLeak() {
        assertSame(SharedHttpClients.api.connectionPool, SpotifyHttp.client.connectionPool)
        assertSame(SharedHttpClients.api.dns, SpotifyHttp.client.dns)
        assertSame(SharedHttpClients.api.dispatcher, SpotifyHttp.client.dispatcher)
        assertFalse(SpotifyHttp.client.followRedirects)
        assertFalse(SpotifyHttp.client.followSslRedirects)
    }

    @Test fun cancellationBeforeHeadersCancelsCallAndClosesLateBody() = runTest {
        val call = FakeCall()
        val request = async { call.awaitSpotifyResponse() }
        runCurrent()
        request.cancel()
        runCurrent()
        val body = TrackingBody()
        call.respond(body)
        assertTrue(call.cancelled)
        assertTrue(body.closed)
    }

    @Test fun cancellationDuringBodyReadCancelsCallAndClosesBody() = runTest {
        val call = FakeCall()
        val request = async { call.awaitSpotifyResponse() }
        runCurrent()
        val body = TrackingBody(onRead = { request.cancel() })
        call.respond(body)
        runCurrent()
        assertTrue(call.cancelled)
        assertTrue(body.closed)
        assertTrue(request.isCancelled)
    }

    @Test fun responsePreservesStatusAndEtagAndClosesBody() = runTest {
        val call = FakeCall()
        val request = async { call.awaitSpotifyResponse() }
        runCurrent()
        val body = TrackingBody()
        call.respond(body, 304)
        assertEquals(SpotifyHttpResponse(304, "{}", "tag"), request.await())
        assertTrue(body.closed)
    }

    @Test fun oversizedBodyIsRejectedAndClosed() = runTest {
        val call = FakeCall()
        val request = async { spotifyResult { call.awaitSpotifyResponse() } }
        runCurrent()
        val body = TrackingBody("x".repeat(4 * 1024 * 1024 + 1))
        call.respond(body)
        assertTrue(request.await().isFailure)
        assertTrue(body.closed)
    }
}
