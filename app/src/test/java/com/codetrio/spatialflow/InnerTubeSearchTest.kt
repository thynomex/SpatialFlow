package com.codetrio.spatialflow

import com.codetrio.spatialflow.data.innertube.InnerTubeParser
import com.codetrio.spatialflow.data.innertube.SearchItem
import com.google.gson.JsonParser
import org.junit.Assert.*
import org.junit.Test

class InnerTubeSearchTest {
    private val song = """
        {"musicResponsiveListItemRenderer":{
          "navigationEndpoint":{"watchEndpoint":{"videoId":"track-123"}},
          "flexColumns":[
            {"musicResponsiveListItemFlexColumnRenderer":{"text":{"runs":[{"text":"Test song"}]}}},
            {"musicResponsiveListItemFlexColumnRenderer":{"text":{"runs":[{"text":"Test artist"},{"text":" • "},{"text":"3:45"}]}}}
          ]
        }}
    """.trimIndent()

    @Test fun parsesInitialSearchAndContinuationWithoutNetwork() {
        val json = JsonParser.parseString("""
            {"contents":{"sectionListRenderer":{"contents":[{"musicShelfRenderer":{
              "contents":[$song],
              "continuations":[{"nextContinuationData":{"continuation":"page-two"}}]
            }}]}}}
        """).asJsonObject
        val result = InnerTubeParser.parseSearchResponse(json)
        val parsed = (result.items.single() as SearchItem.Song).song
        assertEquals("track-123", parsed.videoId)
        assertEquals("Test song", parsed.title)
        assertEquals("Test artist", parsed.artist)
        assertEquals(225_000L, parsed.durationMs)
        assertEquals("page-two", result.continuation)
    }

    @Test fun parsesNextSearchPage() {
        val json = JsonParser.parseString("""
            {"continuationContents":{"musicShelfContinuation":{"contents":[$song]}}}
        """).asJsonObject
        val result = InnerTubeParser.parseSearchResponse(json)
        assertEquals("track-123", (result.items.single() as SearchItem.Song).song.videoId)
        assertNull(result.continuation)
    }

    @Test fun validEmptySearchHasNoContinuation() {
        val result = InnerTubeParser.parseSearchResponse(JsonParser.parseString("{}").asJsonObject)
        assertTrue(result.items.isEmpty())
        assertNull(result.continuation)
    }
}
