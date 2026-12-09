package com.codetrio.spatialflow.service

import android.content.Context
import android.net.Uri
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.database.StandaloneDatabaseProvider
import androidx.media3.datasource.ByteArrayDataSource
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSourceException
import androidx.media3.datasource.DataSourceInputStream
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.TransferListener
import androidx.media3.datasource.cache.CacheDataSource
import androidx.media3.datasource.cache.LeastRecentlyUsedCacheEvictor
import androidx.media3.datasource.cache.SimpleCache
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.codetrio.spatialflow.data.deezer.DeezerAudioProvider
import com.codetrio.spatialflow.data.deezer.DeezerDecryptingDataSource
import com.codetrio.spatialflow.data.deezer.DeezerStreamUri
import com.codetrio.spatialflow.data.sourcepool.HiFiStreams
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.io.IOException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

@RunWith(AndroidJUnit4::class)
@androidx.annotation.OptIn(UnstableApi::class)
class PlaybackDataSourceTest {
    private val directUrl = "https://audio.example/track.flac?u=original&k=signed&s=A%2BB"
    private val match = DeezerAudioProvider.Resolved(
        uri = directUrl, mimeType = "audio/flac", codecs = "flac", contentLength = 42,
        label = "Deezer", matchedTitle = "Fixture", matchedArtist = null, matchedAlbum = null,
        matchedDurationMs = null, sampleRate = 44_100, bitDepth = 16, key = "fixture-track", salt = "fixture-salt"
    )

    @Test fun resolverPreservesTheSignedUrlAndValidatesTheNestedSource() {
        val direct = requireNotNull(HiFiStreams.deezerStream(match.copy(key = null)))
        val wrapped = requireNotNull(HiFiStreams.deezerStream(match))
        val uri = Uri.parse(wrapped.url)
        assertEquals(directUrl, direct.url)
        assertEquals(direct, wrapped.copy(url = directUrl))
        assertTrue(HiFiStreams.isLosslessDownloadStream(direct))
        assertFalse(HiFiStreams.isLosslessDownloadStream(wrapped))
        assertFalse(HiFiStreams.isLosslessDownloadStream(direct.copy(mimeType = "audio/mpeg")))
        assertEquals(Triple(Uri.parse(directUrl), match.key, match.salt), DeezerStreamUri.unwrap(uri))
        assertTrue(uri.isRemotePlaybackUri())
        assertFalse(Uri.parse("content://media/1").isRemotePlaybackUri())
        assertNull(HiFiStreams.deezerStream(match.copy(key = "")))
        val playlist = "https://audio.example/playlist.m3u8"
        assertNull(HiFiStreams.deezerStream(match.copy(uri = playlist)))
        val tampered = uri.buildUpon().clearQuery().appendQueryParameter("u", playlist).appendQueryParameter("k", "fixture").build()
        assertNull(DeezerStreamUri.unwrap(tampered))
        assertNull(DeezerStreamUri.unwrap(Uri.parse("deezer:opaque")))
    }

    @Test fun goingOfflineCancelsResolutionAndAllowsLocalFallback() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().context
        val prefs = context.getSharedPreferences("resolution-mode-test", Context.MODE_PRIVATE)
        prefs.edit().clear().commit()
        try {
            withTimeout(5_000) {
                val started = CompletableDeferred<Unit>()
                val pending = async(Dispatchers.IO) {
                    HiFiStreams.whileOnline<String>(prefs) {
                        started.complete(Unit)
                        awaitCancellation()
                    }
                }
                started.await()
                prefs.edit().putBoolean("offline_only_mode", true).apply()
                assertNull(pending.await())
                assertNull(HiFiStreams.whileOnline<String>(prefs) { error("Started an offline resolution") })
                prefs.edit().putBoolean("offline_only_mode", false).apply()
                assertEquals("available", HiFiStreams.whileOnline(prefs) { "available" })
            }
        } finally {
            context.deleteSharedPreferences("resolution-mode-test")
        }
    }

    @Test fun exoPlayerPlaysTheWrappedFixtureToTheEnd() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val audio = instrumentation.context.assets.open("audio/tone-opus.ogg").use { it.readBytes() }
        val wrapped = requireNotNull(HiFiStreams.deezerStream(match.copy(
            uri = "https://audio.example/tone.ogg", mimeType = "audio/ogg", codecs = "opus", contentLength = audio.size.toLong()
        )))
        val sources = DataSource.Factory {
            PlaybackDataSource(ByteArrayDataSource(ByteArray(1)), DeezerDecryptingDataSource(ByteArrayDataSource(audio)))
        }
        val ended = CountDownLatch(1)
        var failure: PlaybackException? = null
        lateinit var player: ExoPlayer
        instrumentation.runOnMainSync {
            player = ExoPlayer.Builder(instrumentation.targetContext)
                .setMediaSourceFactory(DefaultMediaSourceFactory(instrumentation.targetContext).setDataSourceFactory(sources))
                .build()
            player.addListener(object : Player.Listener {
                override fun onPlaybackStateChanged(state: Int) {
                    if (state == Player.STATE_ENDED) ended.countDown()
                }
                override fun onPlayerError(error: PlaybackException) {
                    failure = error
                    ended.countDown()
                }
            })
            player.volume = 0f
            player.setMediaItem(MediaItem.fromUri(wrapped.url))
            player.prepare()
            player.play()
        }
        try {
            assertTrue("Wrapped audio never finished playing", ended.await(10, TimeUnit.SECONDS))
            failure?.let { throw AssertionError("Wrapped audio failed", it) }
        } finally {
            instrumentation.runOnMainSync { player.release() }
        }
    }

    @Test fun bothRoutesExposeHeadersAndEmitOneNetworkTransferPerOpen() {
        val payload = "local audio fixture".encodeToByteArray()
        val http = OkHttpDataSource.Factory(OkHttpClient.Builder().addInterceptor { chain ->
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(200).message("OK")
                .header("X-Fixture", "audio").body(payload.toResponseBody()).build()
        }.build())
        val source = PlaybackDataSource(http.createDataSource(), DeezerDecryptingDataSource(http.createDataSource()))
        val transfers = Transfers()
        source.addTransferListener(transfers)
        val direct = Uri.parse(directUrl)
        val wrapped = Uri.parse(requireNotNull(HiFiStreams.deezerStream(match)).url)
        for (uri in listOf(direct, wrapped, direct)) {
            DataSourceInputStream(source, DataSpec(uri)).use { input ->
                input.open()
                assertEquals(direct, source.uri)
                assertEquals(listOf("audio"), source.responseHeaders["X-Fixture"])
                assertArrayEquals(payload, input.readBytes())
            }
            assertNull(source.uri)
            assertTrue(source.responseHeaders.isEmpty())
        }
        assertEquals(listOf(true, true, true), transfers.initialized)
        assertEquals(transfers.initialized, transfers.started)
        assertEquals(transfers.initialized, transfers.ended)
        assertEquals(payload.size * 3, transfers.bytes)
    }

    @Test fun boundedSeeksAndReopensMatchAnUnboundedRead() {
        val data = ByteArray(2 * DeezerStreamUri.chunkSize + 93) { (it * 13).toByte() }
        val source = DeezerDecryptingDataSource(ByteArrayDataSource(data))
        val uri = Uri.parse(requireNotNull(HiFiStreams.deezerStream(match)).url)
        fun read(position: Int, length: Long) =
            DataSourceInputStream(source, DataSpec(uri, position.toLong(), length)).use { it.readBytes() }
        val full = read(0, C.LENGTH_UNSET.toLong())
        assertEquals(data.size, full.size)
        assertArrayEquals(full.copyOfRange(67, 110), read(67, 43))
        assertArrayEquals(full.copyOfRange(2021, 2160), read(2021, 139))
        assertArrayEquals(full.copyOfRange(4111, full.size), read(4111, C.LENGTH_UNSET.toLong()))
        assertArrayEquals(full, read(0, Int.MAX_VALUE.toLong() + 1))
        assertEquals(0, read(data.size, C.LENGTH_UNSET.toLong()).size)
        try {
            read(data.size + 1, C.LENGTH_UNSET.toLong())
            fail("A seek past the end should fail")
        } catch (error: IOException) {
            assertTrue(DataSourceException.isCausedByPositionOutOfRange(error))
        }
        assertArrayEquals(full.copyOfRange(0, 5), read(0, 5))
    }

    @Test fun cachedTransfersKeepTheirLocalClassification() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val directory = File(context.cacheDir, "playback-transfer-" + System.nanoTime())
        val database = StandaloneDatabaseProvider(context)
        val cache = SimpleCache(directory, LeastRecentlyUsedCacheEvictor(64_000), database)
        val payload = byteArrayOf(1, 2, 3)
        val spec = DataSpec(Uri.parse(directUrl))
        try {
            val writer = CacheDataSource.Factory().setCache(cache)
                .setUpstreamDataSourceFactory { ByteArrayDataSource(payload) }.createDataSource()
            DataSourceInputStream(writer, spec).use { assertArrayEquals(payload, it.readBytes()) }
            assertTrue(cache.isCached(directUrl, 0, payload.size.toLong()))
            val cacheOnly = CacheDataSource.Factory().setCache(cache).createDataSource()
            val source = PlaybackDataSource(cacheOnly, DeezerDecryptingDataSource(ByteArrayDataSource(payload)))
            val transfers = Transfers()
            source.addTransferListener(transfers)
            DataSourceInputStream(source, spec).use { assertArrayEquals(payload, it.readBytes()) }
            assertEquals(listOf(false), transfers.started)
            assertEquals(transfers.started, transfers.ended)
            assertEquals(payload.size, transfers.bytes)
        } finally {
            cache.release()
            SimpleCache.delete(directory, database)
            database.close()
        }
    }

    private class Transfers : TransferListener {
        val initialized = mutableListOf<Boolean>()
        val started = mutableListOf<Boolean>()
        val ended = mutableListOf<Boolean>()
        var bytes = 0
        override fun onTransferInitializing(source: DataSource, dataSpec: DataSpec, isNetwork: Boolean) { initialized += isNetwork }
        override fun onTransferStart(source: DataSource, dataSpec: DataSpec, isNetwork: Boolean) { started += isNetwork }
        override fun onTransferEnd(source: DataSource, dataSpec: DataSpec, isNetwork: Boolean) { ended += isNetwork }
        override fun onBytesTransferred(source: DataSource, dataSpec: DataSpec, isNetwork: Boolean, bytesTransferred: Int) {
            bytes += bytesTransferred
        }
    }
}
