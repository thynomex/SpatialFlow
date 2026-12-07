package com.codetrio.spatialflow.performance

import android.net.Uri
import android.os.Build
import android.os.SystemClock
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.database.StandaloneDatabaseProvider
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.datasource.cache.CacheDataSource
import androidx.media3.datasource.cache.NoOpCacheEvictor
import androidx.media3.datasource.cache.SimpleCache
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.codetrio.spatialflow.data.innertube.ResolvedStream
import com.codetrio.spatialflow.data.innertube.StreamData
import com.google.gson.GsonBuilder
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.io.ByteArrayOutputStream
import java.io.Closeable
import java.io.File
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.sin

/** Measures the complete Media3 byte-read path. Player startup is checked separately below. */
@androidx.annotation.OptIn(UnstableApi::class)
@RunWith(AndroidJUnit4::class)
class AudioCacheBenchmarkTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context get() = instrumentation.targetContext

    @Test fun rotatingSignedUrlsReuseBytesAndReportElapsedTime() {
        val body = wav()
        val rows = mutableListOf<Map<String, Any>>()
        // Warm both code paths without a network stall before collecting the controlled profile.
        ThrottledAudioServer(body).use { warmup ->
            listOf(false, true).forEach { stable ->
                withCache { cache ->
                    val first = resolved(warmup.url("warmup-first"), "warmup", body.size)
                    assertArrayEquals(body, read(cache, first, stable, warmup).body)
                    assertArrayEquals(body, read(cache, first.copy(url = warmup.url("warmup-refreshed")), stable, warmup).body)
                }
            }
        }
        ThrottledAudioServer(body, latencyMs = 800L, bytesPerSecond = 64 * 1024).use { server ->
            repeat(5) { sample ->
                // Each pair gets its own disk cache. Both cases start with a fully read old URL.
                (if (sample % 2 == 0) listOf(false, true) else listOf(true, false)).forEach { stable ->
                    withCache { cache ->
                        val first = resolved(server.url("$sample-$stable-first"), "sample-$sample", body.size)
                        val second = first.copy(url = server.url("$sample-$stable-refreshed"))
                        val initial = read(cache, first, stable, server)
                        assertArrayEquals(body, initial.body)
                        val replay = read(cache, second, stable, server)
                        assertArrayEquals(body, replay.body)
                        if (stable) {
                            assertEquals("A signature refresh must not fetch cached bytes", 0, replay.requests)
                            assertEquals(0L, replay.upstreamBytes)
                        } else {
                            assertEquals(1, replay.requests)
                            assertEquals(body.size.toLong(), replay.upstreamBytes)
                        }
                        rows += mapOf("sample" to sample, "keyPolicy" to if (stable) "exact_representation" else "original_full_url",
                            "prime" to initial.measurement(), "rotatedUrlReplay" to replay.measurement())
                    }
                }
            }
            val original = rows.filter { it["keyPolicy"] == "original_full_url" }.map { replayMs(it) }
            val stable = rows.filter { it["keyPolicy"] == "exact_representation" }.map { replayMs(it) }
            val report = mapOf(
                "measuredAtEpochMs" to System.currentTimeMillis(),
                "device" to mapOf("manufacturer" to Build.MANUFACTURER, "model" to Build.MODEL,
                    "sdk" to Build.VERSION.SDK_INT, "media3Version" to "1.10.1"),
                "path" to "CacheDataSource.open plus complete read and close; new datasource on every read",
                "warmup" to "One prime and replay per policy before timing; policy order alternates by sample",
                "profile" to mapOf("responseLatencyMs" to 800, "bytesPerSecond" to 64 * 1024,
                    "fixtureBytes" to body.size, "samplesPerPolicy" to 5, "transport" to "device loopback HTTP"),
                "samples" to rows,
                "medianRotatedOriginalUrlMs" to median(original),
                "medianRotatedStableKeyMs" to median(stable),
                "medianElapsedTimeSpeedup" to median(original) / median(stable))
            val output = File(context.filesDir, "performance/audio-cache.json")
            output.parentFile!!.mkdirs()
            output.writeText(GsonBuilder().setPrettyPrinting().create().toJson(report))
            println("Audio cache timings: " + output.absolutePath + "; median speedup=" + report["medianElapsedTimeSpeedup"])
        }
    }

    @Test fun partialPrefixAndChangedRepresentationReadTheCorrectBytes() {
        val originalBody = wav()
        ThrottledAudioServer(originalBody).use { server ->
            withCache { cache ->
                val first = resolved(server.url("prefix"), "partial-song", originalBody.size)
                val prefixLength = originalBody.size / 2
                val prefix = read(cache, first, true, server, prefixLength.toLong())
                assertArrayEquals(originalBody.copyOf(prefixLength), prefix.body)
                val refreshed = read(cache, first.copy(url = server.url("new-signature")), true, server)
                assertArrayEquals("The cached prefix and fresh suffix must preserve byte order", originalBody, refreshed.body)
                assertEquals(1, refreshed.requests)
                assertEquals(prefixLength, server.lastRangeStart.get())
                assertEquals((originalBody.size - prefixLength).toLong(), refreshed.upstreamBytes)

                val changedBody = wav(frequency = 880.0)
                server.body = changedBody
                val changed = ResolvedStream.from("partial-song", representation(
                    server.url("different-encoding"), changedBody.size).copy(isDrc = true))
                assertNotEquals(first.cacheKey, changed.cacheKey)
                val changedRead = read(cache, changed, true, server)
                assertEquals(1, changedRead.requests)
                assertEquals(changedBody.size.toLong(), changedRead.upstreamBytes)
                assertArrayEquals("Changed representations must not reuse the prior PCM bytes", changedBody, changedRead.body)
            }
        }
    }

    @Test fun aNewExoPlayerPlaysTheRefreshedUrlWhenUpstreamRejects() {
        val body = wav()
        ThrottledAudioServer(body).use { server ->
            withCache { cache ->
                val first = resolved(server.url("player-first"), "player-song", body.size)
                // First use the real player, then release it to discard every player memory buffer.
                val firstPlayer = newPlayer(cache)
                try {
                    preparePlayer(firstPlayer, first)
                    await("First player should cache the complete small fixture") {
                        cache.isCached(first.cacheKey!!, 0L, body.size.toLong())
                    }
                } finally { main { firstPlayer.release() } }
                val requestCount = server.requests.get()
                val byteCount = server.bytesSent.get()
                server.reject = true
                val replayPlayer = newPlayer(cache)
                try {
                    preparePlayer(replayPlayer, first.copy(url = server.url("player-refreshed")))
                    main { replayPlayer.play() }
                    await("A new player should advance from disk despite a rejected fresh URL") {
                        replayPlayer.currentPosition >= 100L
                    }
                    assertEquals("The replay must never request the rejecting server", requestCount, server.requests.get())
                    assertEquals(byteCount, server.bytesSent.get())
                } finally { main { replayPlayer.release() } }
            }
        }
    }

    private fun representation(url: String, length: Int) = StreamData(
        url = url, mimeType = "audio/wav", bitrate = 256_000, contentLength = length.toLong(),
        audioQuality = null, itag = 140, codec = "pcm_s16le", lastModified = 1_700_000_000_000L,
        audioTrackId = "test.original", isDrc = false, xtags = "test", isProgressive = true)

    private fun resolved(url: String, videoId: String, length: Int) =
        ResolvedStream.from(videoId, representation(url, length)).also { assertNotNull(it.cacheKey) }

    private fun factory(cache: SimpleCache) = CacheDataSource.Factory()
        .setCache(cache)
        .setUpstreamDataSourceFactory(DefaultHttpDataSource.Factory().setConnectTimeoutMs(5_000).setReadTimeoutMs(5_000))
        .setFlags(CacheDataSource.FLAG_IGNORE_CACHE_ON_ERROR)

    private data class ReadResult(val body: ByteArray, val nanos: Long, val requests: Int, val upstreamBytes: Long) {
        fun measurement(): Map<String, Number> = mapOf(
            "elapsedNs" to nanos, "elapsedMs" to nanos / 1_000_000.0,
            "requests" to requests, "upstreamBytes" to upstreamBytes, "readBytes" to body.size)
    }

    private fun read(cache: SimpleCache, source: ResolvedStream, stable: Boolean,
        server: ThrottledAudioServer, length: Long? = null): ReadResult {
        val requestCount = server.requests.get()
        val byteCount = server.bytesSent.get()
        val dataSource = factory(cache).createDataSource()
        val spec = DataSpec.Builder().setUri(source.url).setKey(if (stable) source.cacheKey else null)
            .apply { if (length != null) setLength(length) }.build()
        val result = ByteArrayOutputStream()
        val buffer = ByteArray(8192)
        val started = SystemClock.elapsedRealtimeNanos()
        try {
            dataSource.open(spec)
            while (true) {
                val read = dataSource.read(buffer, 0, buffer.size)
                if (read == -1) break
                result.write(buffer, 0, read)
            }
        } finally { dataSource.close() }
        val elapsed = SystemClock.elapsedRealtimeNanos() - started
        return ReadResult(result.toByteArray(), elapsed, server.requests.get() - requestCount, server.bytesSent.get() - byteCount)
    }

    @Suppress("UNCHECKED_CAST")
    private fun replayMs(row: Map<String, Any>) =
        ((row["rotatedUrlReplay"] as Map<String, Number>)["elapsedMs"]!!).toDouble()

    private fun median(values: List<Double>) = values.sorted()[values.size / 2]

    private fun <T> withCache(block: (SimpleCache) -> T): T {
        val directory = File(context.cacheDir, "audio-benchmark-" + UUID.randomUUID()).apply { mkdirs() }
        val database = StandaloneDatabaseProvider(context)
        val cache = SimpleCache(directory, NoOpCacheEvictor(), database)
        return try { block(cache) } finally { cache.release(); database.close(); directory.deleteRecursively() }
    }

    private fun newPlayer(cache: SimpleCache): ExoPlayer = main {
        ExoPlayer.Builder(context).setMediaSourceFactory(DefaultMediaSourceFactory(context)
            .setDataSourceFactory(factory(cache))).build().apply { volume = 0f }
    }

    private fun preparePlayer(player: ExoPlayer, stream: ResolvedStream) {
        val ready = CountDownLatch(1)
        var failure: PlaybackException? = null
        val listener = object : Player.Listener {
            override fun onPlaybackStateChanged(state: Int) { if (state == Player.STATE_READY) ready.countDown() }
            override fun onPlayerError(error: PlaybackException) { failure = error; ready.countDown() }
        }
        main {
            player.addListener(listener)
            player.setMediaItem(MediaItem.Builder().setUri(Uri.parse(stream.url)).setCustomCacheKey(stream.cacheKey).build())
            player.prepare()
        }
        try {
            assertTrue("Player did not prepare", ready.await(10, TimeUnit.SECONDS))
            failure?.let { throw AssertionError("Player could not decode the cached fixture", it) }
            assertEquals(Player.STATE_READY, main { player.playbackState })
        } finally { main { player.removeListener(listener) } }
    }

    private fun await(message: String, condition: () -> Boolean) {
        val deadline = SystemClock.elapsedRealtime() + 8_000L
        while (SystemClock.elapsedRealtime() < deadline) {
            if (main(condition)) return
            SystemClock.sleep(20L)
        }
        assertTrue(message, main(condition))
    }

    private fun <T> main(block: () -> T): T {
        var result: Result<T>? = null
        instrumentation.runOnMainSync { result = runCatching(block) }
        return result!!.getOrThrow()
    }

    private fun wav(frequency: Double = 440.0): ByteArray {
        val rate = 16_000
        val samples = rate * 2
        return ByteBuffer.allocate(44 + samples * 2).order(ByteOrder.LITTLE_ENDIAN).apply {
            put("RIFF".toByteArray()); putInt(36 + samples * 2); put("WAVEfmt ".toByteArray())
            putInt(16); putShort(1); putShort(1); putInt(rate); putInt(rate * 2)
            putShort(2); putShort(16); put("data".toByteArray()); putInt(samples * 2)
            repeat(samples) { putShort((sin(2.0 * Math.PI * frequency * it / rate) * 8_000).toInt().toShort()) }
        }.array()
    }

    private class ThrottledAudioServer(@Volatile var body: ByteArray,
        private val latencyMs: Long = 0L, private val bytesPerSecond: Int = 0) : Closeable {
        private val listener = ServerSocket(0, 8, InetAddress.getByName("127.0.0.1"))
        private val workers = Executors.newFixedThreadPool(2)
        private val sockets = mutableSetOf<Socket>()
        val requests = AtomicInteger()
        val bytesSent = AtomicLong()
        val lastRangeStart = AtomicInteger()
        @Volatile var reject = false
        private val acceptThread = Thread({
            while (!listener.isClosed) {
                try {
                    val socket = listener.accept()
                    synchronized(sockets) { sockets.add(socket) }
                    workers.execute { respond(socket) }
                } catch (_: Exception) { if (listener.isClosed) break }
            }
        }, "AudioBenchmarkHttp").apply { isDaemon = true; start() }

        fun url(signature: String) = "http://127.0.0.1:" + listener.localPort +
            "/audio.wav?expire=2000000000&sig=" + signature

        private fun respond(socket: Socket) {
            try {
                socket.soTimeout = 5_000
                val reader = socket.getInputStream().bufferedReader()
                var range: String? = null
                while (true) {
                    val header = reader.readLine() ?: break
                    if (header.isEmpty()) break
                    if (header.startsWith("Range: bytes=", true)) range = header.substringAfter('=')
                }
                requests.incrementAndGet()
                if (latencyMs > 0L) Thread.sleep(latencyMs)
                val output = socket.getOutputStream()
                if (reject) {
                    output.write("HTTP/1.1 403 Forbidden\r\nContent-Length: 0\r\nConnection: close\r\n\r\n".toByteArray())
                } else {
                    val currentBody = body
                    val start = range?.substringBefore('-')?.toIntOrNull() ?: 0
                    val end = (range?.substringAfter('-')?.toIntOrNull() ?: currentBody.lastIndex).coerceAtMost(currentBody.lastIndex)
                    lastRangeStart.set(start)
                    require(start in 0..end) { "Invalid range" }
                    val status = if (range != null) "206 Partial Content" else "200 OK"
                    val rangeHeader = if (range != null) "Content-Range: bytes $start-$end/" + currentBody.size + "\r\n" else ""
                    output.write(("HTTP/1.1 $status\r\nContent-Type: audio/wav\r\n" + rangeHeader +
                        "Content-Length: " + (end - start + 1) + "\r\nAccept-Ranges: bytes\r\nConnection: close\r\n\r\n").toByteArray())
                    var offset = start
                    val transferStarted = SystemClock.elapsedRealtimeNanos()
                    while (offset <= end) {
                        if (bytesPerSecond > 0 && offset > start) {
                            val target = (offset - start).toLong() * 1_000_000_000L / bytesPerSecond
                            val remaining = target - (SystemClock.elapsedRealtimeNanos() - transferStarted)
                            if (remaining > 0L) TimeUnit.NANOSECONDS.sleep(remaining)
                        }
                        val count = minOf(4096, end - offset + 1)
                        // Count before publishing the bytes, so the reader cannot outrun this counter.
                        bytesSent.addAndGet(count.toLong())
                        output.write(currentBody, offset, count)
                        output.flush()
                        offset += count
                    }
                }
                output.flush()
            } catch (_: Exception) {
                // Player cancellation and server shutdown intentionally close sockets.
            } finally {
                socket.close()
                synchronized(sockets) { sockets.remove(socket) }
            }
        }

        override fun close() {
            listener.close()
            synchronized(sockets) { sockets.toList().forEach { it.close() } }
            workers.shutdownNow()
            acceptThread.join(1_000L)
        }
    }
}
