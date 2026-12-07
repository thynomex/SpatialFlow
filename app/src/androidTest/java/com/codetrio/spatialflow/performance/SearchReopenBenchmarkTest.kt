package com.codetrio.spatialflow.performance

import android.os.Build
import android.os.SystemClock
import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.codetrio.spatialflow.data.innertube.InnerTubeParser
import com.codetrio.spatialflow.data.innertube.SearchFilter
import com.codetrio.spatialflow.data.innertube.SearchResult
import com.codetrio.spatialflow.data.innertube.awaitResponseText
import com.codetrio.spatialflow.viewmodel.FileSearchResultStore
import com.codetrio.spatialflow.viewmodel.SearchController
import com.codetrio.spatialflow.viewmodel.SearchSource
import com.codetrio.spatialflow.viewmodel.SearchState
import com.google.gson.JsonParser
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.io.Closeable
import java.io.File
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/** Real HTTP, parser, disk serialization and controller publication. The server delay is controlled. */
@RunWith(AndroidJUnit4::class)
class SearchReopenBenchmarkTest {
    @Test fun reopenedSearchReusesDiskAndStillSupportsForcedRefresh(): Unit = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val directory = File(context.cacheDir, "search-benchmark-${System.nanoTime()}")
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        val client = OkHttpClient.Builder().callTimeout(10, TimeUnit.SECONDS).build()
        val expected = InnerTubeParser.parseSearchResponse(JsonParser.parseString(fixture()).asJsonObject)
        SearchServer().use { server ->
            val source = object : SearchSource {
                override suspend fun search(query: String, filter: SearchFilter?): Result<SearchResult> =
                    runCatching {
                        val text = client.newCall(Request.Builder().url(server.url).build()).awaitResponseText()
                        withContext(Dispatchers.Default) {
                            InnerTubeParser.parseSearchResponse(JsonParser.parseString(text).asJsonObject)
                        }
                    }
                override suspend fun continuation(token: String) = Result.success(SearchResult(emptyList()))
                override suspend fun suggestions(query: String) = Result.success(emptyList<String>())
            }
            suspend fun measure(persist: Boolean, refresh: Boolean = false): Pair<Long, SearchState> {
                val completion = CompletableDeferred<SearchState>()
                val started = SystemClock.elapsedRealtimeNanos()
                withContext(Dispatchers.Main.immediate) {
                    val controller = SearchController(scope, source,
                        store = if (persist) FileSearchResultStore(directory) else null,
                        onStateChanged = { state ->
                            if (state.hasSearched && !state.isSearching) completion.complete(state)
                        })
                    controller.search("benchmark query", refresh)
                }
                val result = withTimeout(15_000L) { completion.await() }
                assertNull(result.error)
                assertEquals(expected.items, result.results)
                assertEquals(expected.continuation != null, result.hasMore)
                return (SystemClock.elapsedRealtimeNanos() - started) to result
            }
            try {
                repeat(2) { measure(false) }
                val productionCacheMiss = measure(true).first
                // Search is published before optional persistence finishes.
                withTimeout(5_000L) {
                    while (directory.listFiles()?.none { it.extension == "json" } != false) {
                        kotlinx.coroutines.delay(10)
                    }
                }
                repeat(2) { measure(true) }
                val baseline = mutableListOf<Long>()
                val persisted = mutableListOf<Long>()
                repeat(7) { sample ->
                    suspend fun oldPath() {
                        val before = server.requests.get()
                        val (elapsed, state) = measure(false)
                        assertEquals(before + 1, server.requests.get())
                        assertFalse(state.showingCachedResults)
                        baseline += elapsed
                    }
                    suspend fun newPath() {
                        val before = server.requests.get()
                        val (elapsed, state) = measure(true)
                        assertEquals("A recreated controller must not need the server", before, server.requests.get())
                        assertTrue(state.showingCachedResults)
                        persisted += elapsed
                    }
                    if (sample % 2 == 0) { oldPath(); newPath() } else { newPath(); oldPath() }
                }
                val beforeRefresh = server.requests.get()
                measure(true, refresh = true)
                assertEquals(beforeRefresh + 1, server.requests.get())
                val baselineMedian = baseline.sorted()[3]
                val diskMedian = persisted.sorted()[3]
                val report = JSONObject()
                    .put("benchmark", "reopened search to published results")
                    .put("scope", "A new SearchController and store instance for every sample. Baseline is the previous memory-only controller. Production reads parsed results from app cache. This is a controller recreation benchmark, not cold OS process launch or first-ever query.")
                    .put("device", Build.MODEL).put("sdk", Build.VERSION.SDK_INT)
                    .put("build_type", "debug instrumentation")
                    .put("response_latency_ms", LATENCY_MS)
                    .put("delivery_bytes_per_second", BYTES_PER_SECOND)
                    .put("response_bytes", server.responseBytes)
                    .put("production_cache_miss_nanos", productionCacheMiss)
                    .put("items", 30).put("samples_per_path", 7)
                    .put("previous_raw_nanos", JSONArray(baseline))
                    .put("production_raw_nanos", JSONArray(persisted))
                    .put("previous_median_nanos", baselineMedian)
                    .put("production_median_nanos", diskMedian)
                    .put("median_speedup", baselineMedian.toDouble() / diskMedian)
                    .put("network_requests_per_reopen_before", 1)
                    .put("network_requests_per_reopen_after", 0)
                    .put("forced_refresh_verified", true)
                val reportFile = File(context.filesDir, "performance/search-reopen.json")
                check(reportFile.parentFile!!.isDirectory || reportFile.parentFile!!.mkdirs())
                reportFile.writeText(report.toString(2))
                Log.i("SearchReopenBenchmark", report.toString())
            } finally {
                scope.cancel()
                client.dispatcher.executorService.shutdownNow()
                client.connectionPool.evictAll()
                directory.listFiles()?.forEach { it.delete() }
                directory.delete()
            }
        }
    }

    private class SearchServer : Closeable {
        private val socket = ServerSocket(0, 8, InetAddress.getByName("127.0.0.1"))
        private val workers = Executors.newCachedThreadPool()
        private val response = fixture().toByteArray(Charsets.UTF_8)
        val requests = AtomicInteger()
        val responseBytes get() = response.size
        val url = "http://127.0.0.1:${socket.localPort}/search"
        init {
            workers.execute {
                while (!socket.isClosed) {
                    try {
                        val connection = socket.accept()
                        workers.execute { serve(connection) }
                    } catch (_: Exception) { break }
                }
            }
        }
        private fun serve(connection: Socket) {
            connection.use {
                try {
                    val input = it.getInputStream().bufferedReader()
                    while (true) { if (input.readLine().isNullOrEmpty()) break }
                    requests.incrementAndGet()
                    Thread.sleep(LATENCY_MS)
                    val output = it.getOutputStream()
                    output.write(("HTTP/1.1 200 OK\r\nContent-Type: application/json\r\n" +
                        "Content-Length: ${response.size}\r\nConnection: close\r\n\r\n").toByteArray())
                    var offset = 0
                    while (offset < response.size) {
                        val count = minOf(2048, response.size - offset)
                        output.write(response, offset, count)
                        output.flush()
                        offset += count
                        if (offset < response.size) Thread.sleep(count * 1_000L / BYTES_PER_SECOND)
                    }
                } catch (_: Exception) { /* A cancelled request closes its socket. */ }
            }
        }
        override fun close() {
            socket.close()
            workers.shutdownNow()
            workers.awaitTermination(2, TimeUnit.SECONDS)
        }
    }

    companion object {
        private const val LATENCY_MS = 1_000L
        private const val BYTES_PER_SECOND = 32_768L
        private fun fixture(): String {
            val items = (0 until 30).joinToString(",") { index ->
                """{"musicResponsiveListItemRenderer":{
                    "navigationEndpoint":{"watchEndpoint":{"videoId":"track-$index"}},
                    "flexColumns":[
                      {"musicResponsiveListItemFlexColumnRenderer":{"text":{"runs":[{"text":"Song $index"}]}}},
                      {"musicResponsiveListItemFlexColumnRenderer":{"text":{"runs":[{"text":"Artist $index"},{"text":" • "},{"text":"3:45"}]}}}
                    ]
                }}""".trimIndent()
            }
            return """{"contents":{"sectionListRenderer":{"contents":[{"musicShelfRenderer":{"contents":[$items]}}]}}}"""
        }
    }
}
