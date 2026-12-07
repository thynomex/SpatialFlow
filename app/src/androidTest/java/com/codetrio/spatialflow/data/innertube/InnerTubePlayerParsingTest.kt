package com.codetrio.spatialflow.data.innertube

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.gson.JsonParser
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class InnerTubePlayerParsingTest {
    @Test fun fallbackPreservesDataSaverCandidatesAndRepresentationIdentity() {
        val json = JsonParser.parseString("""
            {"playabilityStatus":{"status":"OK"},
             "videoDetails":{"videoId":"video","title":"Test","lengthSeconds":"10"},
             "streamingData":{"adaptiveFormats":[
               {"itag":251,"url":"https://cdn.example/high","mimeType":"audio/webm; codecs=\"opus\"",
                "bitrate":160000,"contentLength":"200000","lastModified":"1700000000000",
                "audioTrack":{"id":"en.4"},"isDrc":false,"xtags":"drc=0"},
               {"itag":249,"url":"https://cdn.example/low","mimeType":"audio/webm; codecs=\"opus\"",
                "bitrate":48000,"contentLength":"60000","lastModified":"1700000000001"},
               {"itag":250,"url":"https://cdn.example/mid","mimeType":"audio/webm; codecs=\"opus\"",
                "bitrate":96000,"contentLength":"120000","lastModified":"1700000000002"},
               {"itag":137,"url":"https://cdn.example/video","mimeType":"video/mp4","bitrate":1000000}
             ]}}
        """).asJsonObject
        val parsed = InnerTubeParser.parsePlayerResponse(json)!!
        assertEquals(3, parsed.streams.size)
        assertEquals(249, StreamCachePolicy.select(parsed.streams, StreamQuality.DATA_SAVER) { it.bitrate }!!.itag)
        assertEquals(250, StreamCachePolicy.select(parsed.streams, StreamQuality.NORMAL) { it.bitrate }!!.itag)
        val high = StreamCachePolicy.select(parsed.streams, StreamQuality.HIGH) { it.bitrate }!!
        assertEquals(251, high.itag)
        assertEquals("opus", high.codec)
        assertEquals("en.4", high.audioTrackId)
        assertEquals(false, high.isDrc)
        assertEquals("drc=0", high.xtags)
        assertNotNull(ResolvedStream.from(parsed.videoId, high).cacheKey)
    }

    @Test fun segmentedFallbackCannotJoinProgressiveAudioBytes() {
        val json = JsonParser.parseString("""
            {"playabilityStatus":{"status":"OK"},
             "videoDetails":{"videoId":"otf","title":"Segmented","lengthSeconds":"10"},
             "streamingData":{"adaptiveFormats":[
               {"itag":251,"url":"https://cdn.example/segmented","mimeType":"audio/webm; codecs=\"opus\"",
                "bitrate":160000,"contentLength":"200000","lastModified":"1700000000000",
                "type":"FORMAT_STREAM_TYPE_OTF"}
             ]}}
        """).asJsonObject
        val parsed = InnerTubeParser.parsePlayerResponse(json)!!
        assertFalse(parsed.streams.single().isProgressive)
        assertNull(ResolvedStream.from(parsed.videoId, parsed.streams.single()).cacheKey)
    }
}
