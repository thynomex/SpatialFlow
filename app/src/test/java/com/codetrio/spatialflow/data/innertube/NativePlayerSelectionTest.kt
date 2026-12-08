package com.codetrio.spatialflow.data.innertube

import com.google.gson.JsonArray
import com.google.gson.JsonObject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test
import java.io.IOException
import java.net.URLEncoder

@OptIn(ExperimentalCoroutinesApi::class)
class NativePlayerSelectionTest {
    @Test fun preferredOpusIsSelectedBeforeAnAacRepresentationWithHigherBitrate() = runTest {
        val aac = format(140, 256_000).apply { addProperty("mimeType", "audio/mp4; codecs=\"mp4a.40.2\"") }
        val opus = format(251, 160_000)
        val payload = response(aac, opus)
        val preferred = InnerTubeParser.parseSelectedPlayerResponse(payload, StreamQuality.HIGH, preferOpus = true) { _, it -> it.stream.url }
        val normal = InnerTubeParser.parseSelectedPlayerResponse(payload, StreamQuality.HIGH) { _, it -> it.stream.url }
        assertEquals(251, preferred?.streams?.single()?.itag)
        assertEquals(140, normal?.streams?.single()?.itag)
        assertNotEquals(StreamSelectionKey("x", StreamQuality.HIGH, true), StreamSelectionKey("x", StreamQuality.HIGH))
    }

    private fun format(itag: Int, bitrate: Int, cipher: Boolean = true): JsonObject = JsonObject().apply {
        addProperty("itag", itag)
        addProperty("mimeType", "audio/webm; codecs=\"opus\"")
        addProperty("bitrate", bitrate)
        addProperty("contentLength", "200000")
        addProperty("lastModified", "1700000000000")
        addProperty("audioQuality", "AUDIO_QUALITY_MEDIUM")
        val url = "https://cdn.example/audio?itag=$itag&n=encrypted"
        if (cipher) addProperty("signatureCipher", "url=${URLEncoder.encode(url, "UTF-8")}&s=encrypted-$itag&sp=sig")
        else addProperty("url", url.substringBefore('&'))
    }

    private fun response(vararg formats: JsonObject): JsonObject = JsonObject().apply {
        add("playabilityStatus", JsonObject().apply { addProperty("status", "OK") })
        add("videoDetails", JsonObject().apply {
            addProperty("videoId", "video"); addProperty("title", "Title"); addProperty("lengthSeconds", "10")
        })
        add("streamingData", JsonObject().apply { add("adaptiveFormats", JsonArray().apply { formats.forEach(::add) }) })
    }

    private fun player(bitrate: Int = 160_000): PlayerResult = InnerTubeParser.parsePlayerResponse(
        response(format(251, bitrate, cipher = false)))!!

    @Test fun twelveEncryptedAudioFormatsOnlyDecipherTheWinner() = runTest {
        val formats = (1..12).map { format(240 + it, it * 16_000) }
        val attempted = mutableListOf<Int?>()
        val result = InnerTubeParser.parseSelectedPlayerResponse(response(*formats.toTypedArray()), StreamQuality.HIGH) { id, candidate ->
            assertEquals("video", id)
            assertEquals("encrypted-252", candidate.signature)
            assertEquals("sig", candidate.signatureParameter)
            attempted += candidate.stream.itag
            candidate.stream.url.replace("encrypted", "decoded") + "&sig=decoded"
        }!!
        assertEquals(listOf(252), attempted)
        assertEquals(252, result.streams.single().itag)
        assertTrue(result.streams.single().url.contains("sig=decoded"))
        assertNotNull(ResolvedStream.from(result.videoId, result.streams.single()).cacheKey)
    }

    @Test fun allQualityModesSelectBeforeDeciphering() = runTest {
        val formats = arrayOf(format(251, 160_000), format(249, 48_000), format(250, 96_000))
        for ((quality, expected) in listOf(StreamQuality.HIGH to 251, StreamQuality.NORMAL to 250, StreamQuality.DATA_SAVER to 249)) {
            var calls = 0
            val selected = InnerTubeParser.parseSelectedPlayerResponse(response(*formats), quality) { _, candidate ->
                calls++
                candidate.stream.url
            }!!
            assertEquals(expected, selected.streams.single().itag)
            assertEquals(1, calls)
        }
        assertEquals(StreamQuality.DATA_SAVER, StreamQuality.fromPreferences("High", true))
    }

    @Test fun onlyFailedWinnerDeciphersTheSecondChoice() = runTest {
        val attempted = mutableListOf<Int?>()
        val selected = InnerTubeParser.parseSelectedPlayerResponse(
            response(format(249, 48_000), format(250, 96_000), format(251, 160_000)), StreamQuality.HIGH
        ) { _, candidate ->
            attempted += candidate.stream.itag
            if (candidate.stream.itag == 251) throw IOException("Cannot decipher this format")
            candidate.stream.url
        }!!
        assertEquals(listOf(251, 250), attempted)
        assertEquals(250, selected.streams.single().itag)
    }

    @Test fun expiredSegmentedAndIncompleteFormatsAreRejectedBeforeDecipher() = runTest {
        val segmented = format(251, 300_000).apply { addProperty("type", "FORMAT_STREAM_TYPE_OTF") }
        val incomplete = format(252, 400_000).apply { remove("lastModified") }
        val expired = format(253, 500_000, cipher = false).apply { addProperty("url", "https://cdn.example/audio?expire=1") }
        val video = format(137, 1_000_000).apply { addProperty("mimeType", "video/mp4") }
        val attempted = mutableListOf<Int?>()
        val selected = InnerTubeParser.parseSelectedPlayerResponse(
            response(segmented, incomplete, expired, video, format(249, 48_000)), StreamQuality.HIGH
        ) { _, candidate -> attempted += candidate.stream.itag; candidate.stream.url }!!
        assertEquals(listOf(249), attempted)
        assertEquals(249, selected.streams.single().itag)
    }

    @Test fun malformedFormatDoesNotDiscardHealthyAudioOrRepresentationMetadata() = runTest {
        val healthy = format(251, 160_000, cipher = false).apply {
            add("audioTrack", JsonObject().apply { addProperty("id", "en.4") })
            addProperty("isDrc", false); addProperty("xtags", "drc=0")
        }
        val selected = InnerTubeParser.parseSelectedPlayerResponse(
            response(JsonObject().apply { addProperty("mimeType", "audio/mp4"); addProperty("bitrate", "bad") }, healthy),
            StreamQuality.HIGH
        )!!
        val stream = selected.streams.single()
        assertEquals("opus", stream.codec)
        assertEquals("en.4", stream.audioTrackId)
        assertEquals(false, stream.isDrc)
        assertEquals("drc=0", stream.xtags)
        assertEquals(200000L, stream.contentLength)
        assertNotNull(ResolvedStream.from(selected.videoId, stream).cacheKey)
    }

    @Test fun cancelledDecipherDoesNotAttemptOtherFormats() = runTest {
        var calls = 0
        try {
            InnerTubeParser.parseSelectedPlayerResponse(response(format(249, 48_000), format(251, 160_000)), StreamQuality.HIGH) { _, _ ->
                calls++
                throw CancellationException("Track changed")
            }
            fail("Cancellation must propagate")
        } catch (_: CancellationException) { }
        assertEquals(1, calls)
    }

    @Test fun nativeFirstAvoidsNewPipeAndKeepsDataSaverSelection() = runTest {
        val native = InnerTubeParser.parsePlayerResponse(response(format(251, 160_000, false), format(249, 48_000, false)))!!
        val selected = PlayerStreamSelection.nativeFirst("video", StreamQuality.DATA_SAVER, { native }, {
            fail("Eligible native audio must not start NewPipe"); null
        })!!
        assertEquals(249, selected.streams.single().itag)
    }

    @Test fun failedNativeEmptyAudioAndUnknownIdentityUseNewPipe() = runTest {
        val fallback = player()
        val invalid = listOf<PlayerResult?>(null, fallback.copy(streams = emptyList()),
            fallback.copy(videoId = "wrong-video"),
            fallback.copy(streams = fallback.streams.map { it.copy(lastModified = null) }),
            fallback.copy(streams = fallback.streams.map { it.copy(isProgressive = false) }))
        for (native in invalid) {
            var calls = 0
            val result = PlayerStreamSelection.nativeFirst("video", StreamQuality.HIGH, { native }, { calls++; fallback })
            assertEquals(fallback, result)
            assertEquals(1, calls)
        }
        assertEquals(fallback, PlayerStreamSelection.nativeFirst("video", StreamQuality.HIGH,
            { throw IOException("Native server unavailable") }, { fallback }))
    }

    @Test fun newPipeFallbackStillAppliesNormalAndDataSaverQuality() = runTest {
        val fallback = InnerTubeParser.parsePlayerResponse(response(format(251, 160_000, false),
            format(249, 48_000, false), format(250, 96_000, false)))!!
        for ((quality, expected) in listOf(StreamQuality.HIGH to 251, StreamQuality.NORMAL to 250, StreamQuality.DATA_SAVER to 249)) {
            val selected = PlayerStreamSelection.nativeFirst("video", quality, { null }, { fallback })!!
            assertEquals(expected, selected.streams.single().itag)
        }
    }

    @Test fun nativeDeadlineReleasesCancelledRequestBeforeFallback() = runTest {
        var released = false
        val fallback = player()
        val selected = PlayerStreamSelection.nativeFirst("video", StreamQuality.HIGH, {
            try { awaitCancellation() } finally { released = true }
        }, { assertTrue(released); fallback })
        assertEquals(1_500L, currentTime)
        assertEquals(fallback, selected)
    }

    @Test fun cancellingNativeResolutionNeverStartsFallback() = runTest {
        var fallbackCalls = 0
        var nativeCancelled = false
        val task = async {
            PlayerStreamSelection.nativeFirst("video", StreamQuality.HIGH, {
                try { awaitCancellation() } finally { nativeCancelled = true }
            }, { fallbackCalls++; player() })
        }
        runCurrent()
        task.cancel()
        runCurrent()
        assertTrue(nativeCancelled)
        assertEquals(0, fallbackCalls)
    }

    @Test fun checkpoint139msNativeResponseSkips1159msNewPipeWork() = runTest {
        val result = player()
        var newPipeCalls = 0
        assertEquals(result, PlayerStreamSelection.nativeFirst("video", StreamQuality.HIGH,
            { delay(139); result }, { newPipeCalls++; delay(1159); result }))
        assertEquals(139L, currentTime)
        assertEquals(0, newPipeCalls)
    }
}
