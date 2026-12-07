package com.codetrio.spatialflow.data.innertube

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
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
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import org.schabi.newpipe.extractor.downloader.Request as ExtractorRequest

class NewPipeDownloaderTest {
    private class BlockingCall(private val blockInBody: Boolean) :
        Call by OkHttpClient().newCall(Request.Builder().url("http://localhost/").build()) {
        private val request = Request.Builder().url("http://localhost/").build()
        private val release = CountDownLatch(1)
        val entered = CountDownLatch(1)
        val closed = CountDownLatch(1)
        @Volatile var cancelled = false
        private val timeout = Timeout()
        override fun request() = request
        override fun enqueue(responseCallback: Callback) = error("Test uses synchronous execute")
        override fun cancel() { cancelled = true; release.countDown() }
        override fun isExecuted() = entered.count == 0L
        override fun isCanceled() = cancelled
        override fun timeout() = timeout
        override fun clone(): Call = BlockingCall(blockInBody)
        private fun block() {
            entered.countDown()
            if (!release.await(5, TimeUnit.SECONDS)) throw IOException("Test call was never cancelled")
            throw IOException("Cancelled")
        }
        override fun execute(): Response {
            if (!blockInBody) block()
            val source = object : ForwardingSource(Buffer().writeUtf8("{}")) {
                override fun read(sink: Buffer, byteCount: Long): Long { block(); return -1 }
                override fun close() { closed.countDown(); super.close() }
            }.buffer()
            val body = object : ResponseBody() {
                override fun contentType(): MediaType? = null
                override fun contentLength() = 2L
                override fun source(): BufferedSource = source
            }
            return Response.Builder().request(request).protocol(Protocol.HTTP_1_1)
                .message("test").code(200).body(body).build()
        }
    }

    private fun verifyCancellation(blockInBody: Boolean) = runBlocking {
        withTimeout(10_000L) {
            val call = BlockingCall(blockInBody)
            val downloader = NewPipeDownloader(Call.Factory { call })
            val extraction = async(Dispatchers.Default) {
                downloader.runExtraction(5_000L) {
                    downloader.execute(ExtractorRequest.newBuilder().get("http://localhost/").build())
                }
            }
            withContext(Dispatchers.IO) { assertTrue(call.entered.await(5, TimeUnit.SECONDS)) }
            assertTrue(call.timeout().timeoutNanos() in 1..TimeUnit.SECONDS.toNanos(5))
            extraction.cancelAndJoin()
            assertTrue(call.cancelled)
            if (blockInBody) {
                withContext(Dispatchers.IO) { assertTrue(call.closed.await(5, TimeUnit.SECONDS)) }
            }
        }
    }

    @Test
    fun cancellationBeforeHeadersCancelsSynchronousCall() = verifyCancellation(blockInBody = false)

    @Test
    fun cancellationDuringBodyReadCancelsCallAndClosesResponse() = verifyCancellation(blockInBody = true)
}
