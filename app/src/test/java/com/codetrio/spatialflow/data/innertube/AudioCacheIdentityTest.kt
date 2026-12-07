package com.codetrio.spatialflow.data.innertube

import org.junit.Assert.*
import org.junit.Test

class AudioCacheIdentityTest {
    private val stream = StreamData(
        url = "https://cdn.example/audio?expire=2000000000&sig=first",
        mimeType = "audio/webm", bitrate = 128_000, contentLength = 54_321L,
        audioQuality = "AUDIO_QUALITY_MEDIUM", itag = 251, codec = "opus",
        lastModified = 1_700_000_000_000L, audioTrackId = "en.4", isDrc = false,
        xtags = "drc=0", isProgressive = true
    )

    @Test fun refreshedSignatureAndCdnKeepTheExactRepresentationKey() {
        val first = ResolvedStream.from("video", stream)
        val refreshed = ResolvedStream.from("video", stream.copy(
            url = "https://other-cdn.example/audio?sig=second&expire=2100000000"))
        assertNotNull(first.cacheKey)
        assertEquals(first.cacheKey, refreshed.cacheKey)
        assertNotEquals(first.url, refreshed.url)
        // A changed preference or bitrate estimate does not change the actual encoded file.
        assertEquals(first.cacheKey, ResolvedStream.from("video", stream.copy(
            bitrate = 130_000, audioQuality = "AUDIO_QUALITY_HIGH")).cacheKey)
    }

    @Test fun everyRepresentationFieldSeparatesItsBytes() {
        val original = ResolvedStream.from("video", stream).cacheKey
        assertNotEquals(original, ResolvedStream.from("another-video", stream).cacheKey)
        listOf(
            stream.copy(itag = 250), stream.copy(mimeType = "audio/ogg"),
            stream.copy(codec = "vorbis"), stream.copy(contentLength = 54_322L),
            stream.copy(lastModified = stream.lastModified!! + 1), stream.copy(audioTrackId = "es.4"),
            stream.copy(isDrc = true), stream.copy(xtags = "drc=1"),
            stream.copy(audioTrackId = null), stream.copy(isDrc = null), stream.copy(xtags = null)
        ).forEach { changed ->
            val key = ResolvedStream.from("video", changed).cacheKey
            assertNotNull(key)
            assertNotEquals(changed.toString(), original, key)
        }
    }

    @Test fun missingIdentityOrNonProgressiveTransportKeepsTheUrlKey() {
        assertNull(ResolvedStream.from("", stream).cacheKey)
        listOf(
            stream.copy(itag = null), stream.copy(itag = 0), stream.copy(codec = null),
            stream.copy(codec = ""), stream.copy(contentLength = null), stream.copy(contentLength = 0),
            stream.copy(lastModified = null), stream.copy(lastModified = -1),
            stream.copy(isProgressive = false), stream.copy(mimeType = "video/webm"),
            stream.copy(url = "file:///cache/audio.webm"), stream.copy(url = "content://audio/1"),
            stream.copy(url = "https://cdn.example/audio.m3u8"),
            stream.copy(url = "https://cdn.example/audio.mpd"),
            stream.copy(url = "https://cdn.example/audio?range=1-100"),
            stream.copy(url = "https://cdn.example/audio?sq=3"), stream.copy(url = "invalid url")
        ).forEach { incomplete ->
            assertNull(incomplete.toString(), ResolvedStream.from("video", incomplete).cacheKey)
        }
    }

    @Test fun fieldEncodingCannotConfuseNullOrEmbeddedSeparators() {
        val a = stream.copy(audioTrackId = "a:b", xtags = "c")
        val b = stream.copy(audioTrackId = "a", xtags = "b:c")
        assertNotEquals(ResolvedStream.from("video", a).cacheKey, ResolvedStream.from("video", b).cacheKey)
        assertNotEquals(ResolvedStream.from("video", stream.copy(xtags = null)).cacheKey,
            ResolvedStream.from("video", stream.copy(xtags = "")).cacheKey)
    }
}
