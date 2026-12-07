package com.codetrio.spatialflow.data.innertube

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
import okio.BufferedSource
import okio.ForwardingSource
import okio.Timeout
import okio.buffer
import org.junit.Assert.*
import org.junit.Test
import java.io.IOException

@OptIn(ExperimentalCoroutinesApi::class)
class CancellableHttpTest {
    private class FakeCall : Call by OkHttpClient().newCall(Request.Builder().url("http://localhost/").build()) {
        private val request = Request.Builder().url("http://localhost/").build()
        lateinit var callback: Callback
        var cancelled = false
        override fun request() = request
        override fun execute(): Response = error("Test uses callbacks")
        override fun enqueue(responseCallback: Callback) { callback = responseCallback }
        override fun cancel() { cancelled = true }
        override fun isExecuted() = ::callback.isInitialized
        override fun isCanceled() = cancelled
        override fun timeout() = Timeout.NONE
        override fun clone(): Call = FakeCall()
        fun respond(body: ResponseBody, code: Int = 200) {
            callback.onResponse(this, Response.Builder().request(request).protocol(Protocol.HTTP_1_1)
                .message("test").code(code).body(body).build())
        }
    }

    private class TrackingBody(private val onRead: () -> Unit = {}) : ResponseBody() {
        var closed = false
        private val buffer = object : ForwardingSource(Buffer().writeUtf8("{}")) {
            override fun read(sink: Buffer, byteCount: Long): Long {
                onRead()
                return super.read(sink, byteCount)
            }
            override fun close() { closed = true; super.close() }
        }.buffer()
        override fun contentType(): MediaType? = null
        override fun contentLength() = 2L
        override fun source(): BufferedSource = buffer
    }

    @Test
    fun cancellationBeforeHeadersCancelsCallAndClosesLateResponse() = runTest {
        val call = FakeCall()
        val pending = async { call.awaitResponseText() }
        runCurrent()
        pending.cancel()
        runCurrent()
        assertTrue(call.cancelled)
        val body = TrackingBody()
        call.respond(body)
        assertTrue(body.closed)
    }

    @Test
    fun cancellationWhileReadingBodyStillCancelsCallAndClosesBody() = runTest {
        val call = FakeCall()
        val pending = async { call.awaitResponseText() }
        runCurrent()
        val body = TrackingBody { pending.cancel() }
        call.respond(body)
        runCurrent()
        assertTrue(call.cancelled)
        assertTrue(body.closed)
        assertTrue(pending.isCancelled)
    }

    @Test
    fun successfulBodyIsClosedAndHttpErrorsRemainFailures() = runTest {
        val call = FakeCall()
        val response = async { call.awaitResponseText() }
        runCurrent()
        val body = TrackingBody()
        call.respond(body)
        assertEquals("{}", response.await())
        assertTrue(body.closed)

        val failedCall = FakeCall()
        val failed = async {
            try { failedCall.awaitResponseText(); null } catch (e: IOException) { e }
        }
        runCurrent()
        val failedBody = TrackingBody()
        failedCall.respond(failedBody, 503)
        assertEquals(503, (failed.await() as InnerTubeHttpException).statusCode)
        assertTrue(failedBody.closed)
    }
}
