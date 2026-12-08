package com.codetrio.spatialflow.data.innertube

import com.google.gson.JsonParser
import org.junit.Assert.*
import org.junit.Test

class ReleaseSearchParserTest {
    @Test fun topResultUsesTheCardEndpointAndItsExplicitRating() {
        val json = JsonParser.parseString("""
            {"contents":{"sectionListRenderer":{"contents":[{"musicCardShelfRenderer":{
              "title":{"runs":[{"text":"Test Song","navigationEndpoint":{"watchEndpoint":{"videoId":"test-video"}}}]},
              "subtitle":{"runs":[{"text":"Song • Artist"}]},
              "badges":[{"musicInlineBadgeRenderer":{"icon":{"iconType":"MUSIC_EXPLICIT_BADGE"}}}]
            }}]}}}
        """).asJsonObject
        val only = InnerTubeParser.parseSearchResponse(json).items.single() as SearchItem.Song
        assertTrue(only.topResult)
        assertTrue(only.song.isExplicit)
        assertEquals("test-video", only.song.videoId)
        assertEquals("Artist", only.song.artist)
    }

    @Test fun playlistOnlyEndpointsKeepTheOccurrenceIdAndFixedColumnDuration() {
        val row = JsonParser.parseString("""
            {"musicResponsiveListItemRenderer":{
                "playlistItemData":{"videoId":"repeated","playlistSetVideoId":"occurrence-two"},
                "flexColumns":[{"musicResponsiveListItemFlexColumnRenderer":{"text":{"runs":[{"text":"Track"}]}}}],
                "fixedColumns":[{"musicResponsiveListItemFixedColumnRenderer":{"text":{"runs":[{"text":"3:45"}]}}}]
            }}
        """).asJsonObject
        val song = (InnerTubeParser.parseSearchItem(row) as SearchItem.Song).song
        assertEquals("occurrence-two", song.setVideoId)
        assertEquals(225000L, song.durationMs)
    }
}
