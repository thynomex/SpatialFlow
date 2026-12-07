package com.codetrio.spatialflow.data.innertube

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class PlayerStreamSelectionTest {
    private fun stream(mimeType: String = "audio/mp4", bitrate: Int = 128_000) = StreamData(
        url = "https://media.example/audio", mimeType = mimeType, bitrate = bitrate,
        contentLength = 1000, audioQuality = null, isProgressive = true,
        itag = 140, lastModified = 100, codec = "mp4a.40.2"
    )

    private fun result(vararg streams: StreamData) = PlayerResult(
        videoId = "video", title = "Title", artist = "Artist", thumbnailUrl = null,
        durationMs = 1000, streams = streams.toList()
    )

    @Test fun emptyPrimaryAudioUsesNativeFallbackForDownloadsAndPlayback() = runBlocking {
        val fallback = stream()
        val selected = PlayerStreamSelection.resolve(StreamQuality.HIGH, { result() }, { result(fallback) })
        assertEquals(listOf(fallback), selected?.streams)
    }

    @Test fun failedPrimaryUsesNativeFallback() = runBlocking {
        val fallback = stream()
        val selected = PlayerStreamSelection.resolve(StreamQuality.HIGH, { null }, { result(fallback) })
        assertEquals(listOf(fallback), selected?.streams)
    }

    @Test fun playableMuxedPrimaryKeepsPlaybackAvailableWithoutAnotherSlowRequest() = runBlocking {
        val muxed = stream("video/mp4")
        val selected = PlayerStreamSelection.resolve(StreamQuality.HIGH, { result(muxed) }, {
            fail("A usable muxed stream should not wait for a second network extraction")
            null
        })
        assertEquals(muxed, selected?.streams?.single())
        assertNull(ResolvedStream.from("video", selected!!.streams.single()).cacheKey)
    }

    @Test fun audioIsPreferredOverMuxedAndRespectsDataSaver() = runBlocking {
        val low = stream(bitrate = 48_000)
        val high = stream(bitrate = 256_000)
        val selected = PlayerStreamSelection.resolve(StreamQuality.DATA_SAVER, {
            result(stream("video/mp4"), high, low)
        }, { null })
        assertEquals(low, selected?.streams?.single())
    }

    @Test fun emptyNativeResultsRemainAnExplicitFailure() = runBlocking {
        assertNull(PlayerStreamSelection.resolve(StreamQuality.HIGH, { result() }, { result() }))
    }

    @Test fun cancellationDoesNotStartAnotherNetworkRequest() {
        assertThrows(CancellationException::class.java) {
            runBlocking {
                PlayerStreamSelection.resolve(StreamQuality.HIGH, { throw CancellationException() }, {
                    fail("Cancelled resolution must not start fallback")
                    null
                })
            }
        }
    }
}
