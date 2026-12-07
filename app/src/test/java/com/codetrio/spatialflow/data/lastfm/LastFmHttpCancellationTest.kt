package com.codetrio.spatialflow.data.lastfm

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import okhttp3.Call
import okhttp3.Callback
import okhttp3.MediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody
import okio.Buffer
import okio.ForwardingSource
import okio.buffer
import org.junit.Assert.*
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class LastFmHttpCancellationTest {
    private class FakeCall : Call by OkHttpClient().newCall(Request.Builder().url(LastFmApiClient.ENDPOINT).build()) {
        lateinit var callback: Callback
        var cancelled = false
        override fun enqueue(responseCallback: Callback) { callback = responseCallback }
        override fun cancel() { cancelled = true }
        fun respond(body: ResponseBody) {
            callback.onResponse(this, Response.Builder().request(request()).protocol(Protocol.HTTP_1_1).message("test").code(200).body(body).build())
        }
    }
    private class TrackingBody(text: String = "{}", onRead: () -> Unit = {}) : ResponseBody() {
        var closed = false
        private val contents = object : ForwardingSource(Buffer().writeUtf8(text)) {
            override fun read(sink: Buffer, byteCount: Long): Long { onRead(); return super.read(sink, byteCount) }
            override fun close() { closed = true; super.close() }
        }.buffer()
        override fun contentType(): MediaType? = null
        override fun contentLength(): Long = -1
        override fun source() = contents
    }
    @Test fun cancellingBeforeHeadersCancelsTransportAndClosesLateBody() = runTest {
        val call = FakeCall()
        val pending = async { call.awaitLastFmResponseText() }
        runCurrent()
        pending.cancel()
        runCurrent()
        assertTrue(call.cancelled)
        val body = TrackingBody()
        call.respond(body)
        assertTrue(body.closed)
    }
    @Test fun cancellingDuringBodyReadStillCancelsAndClosesTransport() = runTest {
        val call = FakeCall()
        val pending = async { call.awaitLastFmResponseText() }
        runCurrent()
        val body = TrackingBody(onRead = { pending.cancel() })
        call.respond(body)
        runCurrent()
        assertTrue(call.cancelled)
        assertTrue(body.closed)
        assertTrue(pending.isCancelled)
    }
    @Test fun oversizedResponseIsRejectedAndClosed() = runTest {
        val call = FakeCall()
        val pending = async {
            try { call.awaitLastFmResponseText(); null }
            catch (exception: LastFmApiException) { exception }
        }
        runCurrent()
        val body = TrackingBody("x".repeat(2_000_001))
        call.respond(body)
        assertNotNull(pending.await())
        assertTrue(body.closed)
    }
}
