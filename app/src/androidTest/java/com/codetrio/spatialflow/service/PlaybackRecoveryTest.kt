package com.codetrio.spatialflow.service

import android.app.Application
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.net.Uri
import android.os.IBinder
import android.os.SystemClock
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.core.content.FileProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.codetrio.spatialflow.data.db.MusicDatabase
import com.codetrio.spatialflow.data.innertube.NewPipeStreamExtractor
import com.codetrio.spatialflow.data.innertube.ResolvedStream
import com.codetrio.spatialflow.data.innertube.StreamRequestCache
import com.codetrio.spatialflow.data.innertube.StreamSelectionKey
import com.codetrio.spatialflow.data.innertube.YouTubeMusic
import com.codetrio.spatialflow.model.SongItem
import com.codetrio.spatialflow.viewmodel.PlayerSharedViewModel
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.Closeable
import java.io.File
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/** Uses the real service and ExoPlayer. All responses come from loopback or local files. */
@androidx.annotation.OptIn(UnstableApi::class)
@RunWith(AndroidJUnit4::class)
class PlaybackRecoveryTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context get() = instrumentation.targetContext
    private lateinit var service: AudioPlaybackService
    private lateinit var viewModel: PlayerSharedViewModel
    private lateinit var firstFile: File
    private lateinit var secondFile: File
    private var bound = false
    private var server: AudioServer? = null
    private val testScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val previousPreferences = mutableMapOf<String, Any?>()
    private val connected = CountDownLatch(1)
    private val connection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName, binder: IBinder) {
            service = (binder as AudioPlaybackService.LocalBinder).getService()
            connected.countDown()
        }
        override fun onServiceDisconnected(name: ComponentName) {}
    }

    @Before fun bindRealPlaybackService() {
        val prefs = context.getSharedPreferences("AppSettings", Context.MODE_PRIVATE)
        listOf("audio_focus", "crossfade_duration", "volume_normalization_enabled").forEach {
            previousPreferences[it] = prefs.all[it]
        }
        // Focus is independently configurable. Disable it so no foreground Activity is needed.
        prefs.edit().putBoolean("audio_focus", false).putFloat("crossfade_duration", 0f)
            .putBoolean("volume_normalization_enabled", false).commit()
        firstFile = File.createTempFile("playback-first-", ".wav", context.cacheDir).apply { writeBytes(wav()) }
        secondFile = File.createTempFile("playback-second-", ".wav", context.cacheDir).apply { writeBytes(wav()) }
        main {
            bound = context.bindService(Intent(context, AudioPlaybackService::class.java), connection, Context.BIND_AUTO_CREATE)
        }
        assertTrue("Service must bind", bound)
        assertTrue("Service connection timed out", connected.await(10, TimeUnit.SECONDS))
        main {
            service.stop()
            viewModel = PlayerSharedViewModel(context.applicationContext as Application,
                MusicDatabase.getDatabase(context).playlistDao())
            // Keep state flows but disable unrelated artwork, lyrics and database jobs.
            viewModel.cleanupBgScope()
            service.setViewModel(viewModel)
            viewModel.setSongList(listOf(song(101L, firstFile), song(102L, secondFile)))
            viewModel.updateSongIndexOnly(0)
        }
        instrumentation.waitForIdleSync()
    }

    @After fun releasePlaybackService() {
        testScope.cancel()
        server?.close()
        if (::service.isInitialized) main { service.dismissService() }
        if (::viewModel.isInitialized) main { viewModel.cleanupBgScope() }
        if (bound) main { context.unbindService(connection) }
        context.stopService(Intent(context, AudioPlaybackService::class.java))
        if (::firstFile.isInitialized) firstFile.delete()
        if (::secondFile.isInitialized) secondFile.delete()
        val editor = context.getSharedPreferences("AppSettings", Context.MODE_PRIVATE).edit()
        previousPreferences.forEach { (key, value) ->
            when (value) {
                null -> editor.remove(key)
                is Boolean -> editor.putBoolean(key, value)
                is Float -> editor.putFloat(key, value)
            }
        }
        editor.commit()
    }

    @Test fun pauseWhileBufferingPreventsPlaybackWhenTheResponseArrives() {
        val responseGate = CountDownLatch(1)
        val source = AudioServer(wav(), responseGate).also { server = it }
        val uri = Uri.parse(source.url)
        main { service.loadAndPlay(uri) }
        assertTrue("Player did not request audio", source.requested.await(5, TimeUnit.SECONDS))
        await("Player should be buffering") { service.getPlayerInstance().playbackState == Player.STATE_BUFFERING }
        main { service.pause() }
        responseGate.countDown()
        await("Paused source should still prepare") { service.getPlayerInstance().playbackState == Player.STATE_READY }
        val position = main { service.getPlayerInstance().currentPosition }
        SystemClock.sleep(400L)
        main {
            val player = service.getPlayerInstance()
            assertFalse("Paused buffering must not auto-start", player.playWhenReady)
            assertFalse(player.isPlaying)
            assertEquals(position, player.currentPosition)
            assertEquals(uri, service.getCurrentSourceUri())
            assertEquals(0, viewModel.currentSongIndex.value)
            service.play()
        }
        await("Explicit Play should resume the same selection") { service.getPlayerInstance().isPlaying }
        main { assertEquals(uri, service.getCurrentSourceUri()) }
    }

    @Test fun delayedOnlineResolutionCannotReplaceANewerLocalSelection() {
        val videoId = "playback-race-test"
        val key = NewPipeStreamExtractor.selectionKey(videoId)
        val cache = streamCache()
        val response = CompletableDeferred<ResolvedStream>()
        val started = CountDownLatch(1)
        val source = AudioServer(wav()).also { server = it }
        // Keep another real consumer alive after cancellation to model a late shared extraction.
        val provider = testScope.async {
            cache.get(key) { started.countDown(); response.await() }
        }
        try {
            assertTrue(started.await(5, TimeUnit.SECONDS))
            main { service.loadAndPlay(Uri.parse("innertube://$videoId")) }
            await("Service should join the delayed provider") { streamConsumers(cache, key) >= 2 }
            val temporaryCopies = context.cacheDir.listFiles()?.filter { it.name.startsWith("temp_") }?.map { it.name }?.toSet()
            val selected = FileProvider.getUriForFile(context, context.packageName + ".fileprovider", secondFile)
            main { viewModel.updateSongIndexOnly(1); service.loadAudio(selected, 1_500L) }
            await("New local selection should be ready") { service.getPlayerInstance().playbackState == Player.STATE_READY }
            response.complete(ResolvedStream(source.url))
            runBlocking { provider.await() }
            instrumentation.waitForIdleSync()
            SystemClock.sleep(300L)
            main {
                val player = service.getPlayerInstance()
                assertEquals(selected, service.getCurrentSourceUri())
                assertEquals(selected, player.currentMediaItem?.localConfiguration?.uri)
                assertEquals("102", player.currentMediaItem?.mediaId)
                assertEquals(1, viewModel.currentSongIndex.value)
                assertEquals(1_500L, player.currentPosition)
                assertFalse(player.playWhenReady)
            }
            assertEquals("Ordinary content playback must not copy the song to a temporary file", temporaryCopies,
                context.cacheDir.listFiles()?.filter { it.name.startsWith("temp_") }?.map { it.name }?.toSet())
            assertEquals("Stale stream must never be fetched", 0, source.requests.get())
        } finally {
            response.cancel(); provider.cancel(); YouTubeMusic.invalidateStream(videoId)
        }
    }

    @Test fun terminalNetworkErrorsRetainTrackAndPositionUntilExplicitRetry() {
        val source = AudioServer(wav()).also { server = it; it.reject = true }
        val uri = Uri.parse(source.url)
        val errors = AtomicInteger()
        main {
            service.getPlayerInstance().addListener(object : Player.Listener {
                override fun onPlayerError(error: PlaybackException) { errors.incrementAndGet() }
            })
            service.loadAndPlay(uri, 2_500L)
        }
        // One attempt plus three bounded same-song retries at 1, 2 and 4 seconds.
        await("Network recovery should stop after bounded retries", timeoutMs = 14_000L) {
            errors.get() >= 4 && !viewModel.isPlaying.value
        }
        main {
            val player = service.getPlayerInstance()
            assertEquals("Recovery must stop after the initial error and three retries", 4, errors.get())
            assertEquals("A rejected URL must be refreshed without nested HTTP retries", 4, source.requests.get())
            assertEquals(uri, service.getCurrentSourceUri())
            assertEquals("101", player.currentMediaItem?.mediaId)
            assertEquals(0, viewModel.currentSongIndex.value)
            assertEquals(listOf(101L, 102L), viewModel.songList.value.map { it.id })
            assertEquals("Recovery must keep the playback head", 2_500L, player.currentPosition)
            assertFalse(player.playWhenReady)
            source.reject = false
            service.play()
        }
        await("Explicit retry should play when the network recovers") { service.getPlayerInstance().isPlaying }
        main {
            assertEquals(uri, service.getCurrentSourceUri())
            assertEquals(0, viewModel.currentSongIndex.value)
            assertTrue(service.getPlayerInstance().currentPosition >= 2_500L)
        }
    }

    @Test fun resolvedIdentitySurvivesProcessedPlaybackAndOriginalRestore() {
        val videoId = "identity-original-" + System.nanoTime()
        val expectedKey = "test-audio-" + videoId
        val source = AudioServer(wav()).also { server = it }
        runBlocking {
            streamCache().get(NewPipeStreamExtractor.selectionKey(videoId)) { ResolvedStream(source.url, expectedKey) }
        }
        try {
            main { service.loadAudio(Uri.parse("innertube://$videoId")) }
            await("Resolved source should prepare") { service.getPlayerInstance().playbackState == Player.STATE_READY }
            main {
                assertEquals(expectedKey, service.getPlayerInstance().currentMediaItem?.localConfiguration?.customCacheKey)
                AudioPlaybackService::class.java.getDeclaredMethod("loadProcessedAudio",
                    String::class.java, Float::class.javaPrimitiveType, Boolean::class.javaPrimitiveType)
                    .apply { isAccessible = true }.invoke(service, firstFile.absolutePath, 1f, false)
            }
            await("Processed local file should prepare") { service.getPlayerInstance().playbackState == Player.STATE_READY }
            main {
                assertNull("Processed bytes must not use the original encoded key",
                    service.getPlayerInstance().currentMediaItem?.localConfiguration?.customCacheKey)
                AudioPlaybackService::class.java.getDeclaredMethod("loadOriginalAudio")
                    .apply { isAccessible = true }.invoke(service)
            }
            await("Original source should prepare again") { service.getPlayerInstance().playbackState == Player.STATE_READY }
            main {
                assertEquals(source.url, service.getPlayerInstance().currentMediaItem?.localConfiguration?.uri.toString())
                assertEquals(expectedKey, service.getPlayerInstance().currentMediaItem?.localConfiguration?.customCacheKey)
            }
        } finally {
            YouTubeMusic.invalidateStream(videoId)
        }
    }

    @Test fun preparedNextIdentitySurvivesNativeQueueAdoption() {
        val videoId = "identity-next-" + System.nanoTime()
        val expectedKey = "test-audio-" + videoId
        val source = AudioServer(wav()).also { server = it }
        val next = SongItem.createOnlineSong(videoId, "Next identity", "Test", "", 12_000L, null)
        runBlocking {
            streamCache().get(NewPipeStreamExtractor.selectionKey(videoId)) { ResolvedStream(source.url, expectedKey) }
        }
        try {
            main {
                viewModel.setSongList(listOf(song(101L, firstFile), next))
                viewModel.updateSongIndexOnly(0)
                service.loadAndPlay(Uri.fromFile(firstFile))
            }
            await("Next media item should be prepared") { service.getPlayerInstance().mediaItemCount == 2 }
            main {
                val player = service.getPlayerInstance()
                assertEquals(expectedKey, player.getMediaItemAt(1).localConfiguration?.customCacheKey)
                // Exercise the service's actual automatic-transition adoption path.
                player.seekTo((player.duration - 150L).coerceAtLeast(0L))
            }
            await("Next source should become ready") {
                service.getPlayerInstance().playbackState == Player.STATE_READY &&
                    service.getPlayerInstance().currentMediaItem?.mediaId == next.id.toString() &&
                    viewModel.currentSong.value?.id == next.id
            }
            main {
                assertEquals(expectedKey, service.getPlayerInstance().currentMediaItem?.localConfiguration?.customCacheKey)
                AudioPlaybackService::class.java.getDeclaredMethod("loadOriginalAudio")
                    .apply { isAccessible = true }.invoke(service)
            }
            await("Adopted original should retain its identity") { service.getPlayerInstance().playbackState == Player.STATE_READY }
            main { assertEquals(expectedKey, service.getPlayerInstance().currentMediaItem?.localConfiguration?.customCacheKey) }
        } finally {
            YouTubeMusic.invalidateStream(videoId)
        }
    }
    private fun song(id: Long, file: File) = SongItem(id, "Playback test $id", "Local test", 0L,
        file.absolutePath, 12_000L, 0L).apply { contentUri = Uri.fromFile(file) }

    private fun await(message: String, timeoutMs: Long = 8_000L, condition: () -> Boolean) {
        val deadline = SystemClock.elapsedRealtime() + timeoutMs
        while (SystemClock.elapsedRealtime() < deadline) {
            if (main(condition)) return
            SystemClock.sleep(25L)
        }
        assertTrue(message, main(condition))
    }

    private fun <T> main(block: () -> T): T {
        var result: Result<T>? = null
        instrumentation.runOnMainSync { result = runCatching(block) }
        return result!!.getOrThrow()
    }

    @Suppress("UNCHECKED_CAST")
    private fun streamCache(): StreamRequestCache<StreamSelectionKey, ResolvedStream> =
        YouTubeMusic::class.java.getDeclaredField("streamUrlCache").apply { isAccessible = true }
            .get(YouTubeMusic) as StreamRequestCache<StreamSelectionKey, ResolvedStream>

    private fun streamConsumers(cache: StreamRequestCache<StreamSelectionKey, ResolvedStream>, key: StreamSelectionKey): Int {
        val lock = cache.javaClass.getDeclaredField("lock").apply { isAccessible = true }.get(cache)
        return synchronized(lock) {
            val loads = cache.javaClass.getDeclaredField("loads").apply { isAccessible = true }.get(cache) as Map<*, *>
            val loading = loads[key] ?: return@synchronized 0
            loading.javaClass.getDeclaredField("consumers").apply { isAccessible = true }.getInt(loading)
        }
    }

    private fun wav(): ByteArray {
        val samples = 16_000 * 12
        return ByteBuffer.allocate(44 + samples * 2).order(ByteOrder.LITTLE_ENDIAN).apply {
            put("RIFF".toByteArray()); putInt(36 + samples * 2); put("WAVEfmt ".toByteArray())
            putInt(16); putShort(1); putShort(1); putInt(16_000); putInt(32_000)
            putShort(2); putShort(16); put("data".toByteArray()); putInt(samples * 2)
        }.array()
    }

    private class AudioServer(private val body: ByteArray, private val responseGate: CountDownLatch? = null) : Closeable {
        private val listener = ServerSocket(0, 8, InetAddress.getByName("127.0.0.1"))
        private val workers = Executors.newFixedThreadPool(3)
        private val sockets = mutableSetOf<Socket>()
        private val acceptThread = Thread({
            while (!listener.isClosed) {
                try {
                    val socket = listener.accept()
                    synchronized(sockets) { sockets.add(socket) }
                    workers.execute { respond(socket) }
                } catch (_: Exception) {
                    if (listener.isClosed) break
                }
            }
        }, "PlaybackTestHttp").apply { isDaemon = true; start() }
        val url = "http://127.0.0.1:" + listener.localPort + "/audio.wav"
        val requested = CountDownLatch(1)
        val requests = AtomicInteger()
        @Volatile var reject = false

        private fun respond(socket: Socket) {
            try {
                socket.soTimeout = 5_000
                val reader = socket.getInputStream().bufferedReader()
                var start = 0
                while (true) {
                    val header = reader.readLine() ?: break
                    if (header.isEmpty()) break
                    if (header.startsWith("Range: bytes=", true)) {
                        start = header.substringAfter('=').substringBefore('-').toIntOrNull() ?: 0
                    }
                }
                requests.incrementAndGet()
                requested.countDown()
                responseGate?.await(10, TimeUnit.SECONDS)
                val output = socket.getOutputStream()
                if (reject) {
                    output.write("HTTP/1.1 403 Forbidden\r\nContent-Length: 0\r\nConnection: close\r\n\r\n".toByteArray())
                } else {
                    val offset = start.coerceIn(0, body.size)
                    val status = if (offset > 0) "206 Partial Content" else "200 OK"
                    val range = if (offset > 0) "Content-Range: bytes " + offset + "-" + body.lastIndex + "/" + body.size + "\r\n" else ""
                    output.write(("HTTP/1.1 $status\r\nContent-Type: audio/wav\r\n" + range +
                        "Content-Length: " + (body.size - offset) + "\r\nAccept-Ranges: bytes\r\nConnection: close\r\n\r\n").toByteArray())
                    output.write(body, offset, body.size - offset)
                }
                output.flush()
            } catch (_: Exception) {
                // Player cancellation closes sockets during a stale request.
            } finally {
                socket.close()
                synchronized(sockets) { sockets.remove(socket) }
            }
        }

        override fun close() {
            responseGate?.countDown()
            listener.close()
            synchronized(sockets) { sockets.toList().forEach { it.close() } }
            workers.shutdownNow()
            acceptThread.join(1_000L)
        }
    }
}
