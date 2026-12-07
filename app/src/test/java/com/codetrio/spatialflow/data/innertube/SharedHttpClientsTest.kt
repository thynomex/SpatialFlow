package com.codetrio.spatialflow.data.innertube

import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okhttp3.Call
import okhttp3.Callback
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.*
import org.junit.Test
import java.io.IOException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

class SharedHttpClientsTest {
    @Test fun allTrafficSharesPoolAndDnsWithoutAnOkHttpDiskCache() {
        for (client in listOf(SharedHttpClients.api, SharedHttpClients.images, SharedHttpClients.downloads, SharedHttpClients.streaming, SharedHttpClients.extraction)) {
            assertSame(SharedHttpClients.base.connectionPool, client.connectionPool)
            assertSame(SharedHttpClients.base.dns, client.dns)
            assertNull(client.cache)
        }
        assertSame(SharedHttpClients.api, InnerTubeClient.httpClient)
        assertSame(SharedHttpClients.api.dispatcher, SharedHttpClients.extraction.dispatcher)
    }

    @Test fun imagesAndDownloadsHaveIndependentBoundedDispatchers() {
        val api = SharedHttpClients.api.dispatcher
        val images = SharedHttpClients.images.dispatcher
        val downloads = SharedHttpClients.downloads.dispatcher
        val streaming = SharedHttpClients.streaming.dispatcher
        assertNotSame(api, images)
        assertNotSame(api, downloads)
        assertNotSame(images, downloads)
        assertNotSame(api, streaming)
        assertNotSame(images, streaming)
        assertNotSame(downloads, streaming)
        assertEquals(64, api.maxRequests)
        assertEquals(16, api.maxRequestsPerHost)
        assertEquals(8, images.maxRequests)
        assertEquals(4, images.maxRequestsPerHost)
        assertEquals(18, downloads.maxRequests)
        assertEquals(12, downloads.maxRequestsPerHost)
        assertEquals(8, streaming.maxRequests)
        assertEquals(4, streaming.maxRequestsPerHost)
        assertEquals(0, SharedHttpClients.streaming.callTimeoutMillis)
        assertEquals(TimeUnit.MINUTES.toMillis(15).toInt(), SharedHttpClients.downloads.callTimeoutMillis)
    }

    @Test fun saturatedImageQueueCannotStarvePlayerSearchOrDownloadCalls() = runBlocking {
        val entered = CountDownLatch(4)
        val release = CountDownLatch(1)
        val finished = CountDownLatch(12)
        val images = SharedHttpClients.images.newBuilder().addInterceptor { chain ->
            entered.countDown()
            if (!release.await(5, TimeUnit.SECONDS)) throw IOException("Image queue was never released")
            response(chain.request())
        }.build()
        val api = SharedHttpClients.api.newBuilder().addInterceptor { response(it.request()) }.build()
        val download = SharedHttpClients.downloads.newBuilder().addInterceptor { response(it.request()) }.build()
        val calls = (1..12).map { index ->
            images.newCall(Request.Builder().url("https://same-host.example/image-$index").build()).apply {
                enqueue(object : Callback {
                    override fun onFailure(call: Call, e: IOException) { finished.countDown() }
                    override fun onResponse(call: Call, response: Response) { response.close(); finished.countDown() }
                })
            }
        }
        try {
            assertTrue(entered.await(3, TimeUnit.SECONDS))
            assertEquals(4, images.dispatcher.runningCallsCount())
            assertEquals(8, images.dispatcher.queuedCallsCount())
            withTimeout(2_000L) {
                for (path in listOf("player", "search")) {
                    assertEquals("ready", api.newCall(Request.Builder().url("https://same-host.example/$path").build()).awaitResponseText())
                }
                assertEquals("ready", download.newCall(Request.Builder().url("https://same-host.example/audio").build()).awaitResponseText())
            }
            assertEquals(1L, release.count)
        } finally {
            release.countDown()
            calls.forEach { it.cancel() }
            assertTrue(finished.await(5, TimeUnit.SECONDS))
        }
    }

    private fun response(request: Request) = Response.Builder().request(request).code(200)
        .protocol(Protocol.HTTP_1_1).message("OK").body("ready".toResponseBody()).build()
}
