package com.codetrio.spatialflow.data.spotify

import org.junit.Assert.*
import org.junit.Test

class SpotifyJsonTest {
    @Test fun parsesProfileWithMissingDisplayNameAndAvatar() {
        assertEquals(SpotifyProfile("user", "user"), SpotifyJson.profile(SpotifyJson.parse("""{"id":"user"}""")))
        val profile = SpotifyJson.profile(SpotifyJson.parse("""{"id":"user","display_name":"Listener","images":[{"url":"https://image"}]}"""))!!
        assertEquals("Listener", profile.accountName)
        assertEquals("https://image", profile.accountAvatarUrl)
    }

    @Test fun parsesWebTracksWithAlbumArtistsIsrcAndPagination() {
        val page = SpotifyJson.tracks(SpotifyJson.parse("""{"items":[{"track":{"id":"song","name":"Title","artists":[{"name":"First"},{"name":"Second"}],"duration_ms":123000,"external_ids":{"isrc":"USABC1234567"},"album":{"name":"Album","images":[{"url":"https://cover"}]}}}],"next":"https://api.spotify.com/v1/me/tracks?offset=1","total":2}"""))
        assertEquals("First, Second", page.items.single().artist)
        assertEquals(123000L, page.items.single().durationMs)
        assertEquals("USABC1234567", page.items.single().isrc)
        assertEquals("https://cover", page.items.single().imageUrl)
        assertNotNull(page.next)
        assertEquals(2, page.total)
    }

    @Test fun parsesPlaylistOwnerAndTrackCount() {
        val item = SpotifyJson.playlists(SpotifyJson.parse("""{"items":[{"id":"list","name":"Saved","owner":{"display_name":"Owner"},"tracks":{"total":52},"description":"Description"}]}""")).items.single()
        assertEquals("Owner", item.ownerName)
        assertEquals(52, item.trackCount)
        assertEquals("Description", item.description)
    }

    @Test fun parsesNestedPathfinderSectionsWithoutDependingOnOneSchemaPath() {
        val root = SpotifyJson.parse("""{"data":{"home":{"sectionContainer":{"sections":{"items":[{"uri":"section:a","data":{"title":{"text":"For you"}},"sectionItems":{"items":[{"content":{"data":{"__typename":"Track","uri":"spotify:track:song","name":"Title","artists":{"items":[{"profile":{"name":"Artist"}}]},"duration":{"totalMilliseconds":180000},"albumOfTrack":{"coverArt":{"sources":[{"url":"https://cover"}]}}}}},{"content":{"data":{"__typename":"Playlist","uri":"spotify:playlist:list","name":"Mix"}}}]}}]}}}}}""")
        val section = SpotifyJson.home(root).single()
        assertEquals("For you", section.title)
        assertEquals("song", section.tracks.single().id)
        assertEquals("Artist", section.tracks.single().artist)
        assertEquals("list", section.playlists.single().id)
    }

    @Test fun malformedAndPartialPayloadsNeverCrash() {
        for (text in listOf("{", "null", "[]", "42", "{}", """{"items":[null,{},42,{"track":null},{"name":3,"id":false}]}""", """{"data":{"home":{"sections":null}},"title":[],"items":false}""")) {
            val root = SpotifyJson.parse(text)
            SpotifyJson.home(root)
            SpotifyJson.tracks(root)
            SpotifyJson.playlists(root)
            SpotifyJson.profile(root)
        }
    }

    @Test fun skipsLocalRemovedAndUnavailableTracks() {
        val page = SpotifyJson.tracks(SpotifyJson.parse("""{"items":[{"track":null},{"id":"a","name":"A","is_local":true},{"id":"b","name":"B","is_playable":false},{"id":"ok","name":"OK"}]}"""))
        assertEquals(listOf("ok"), page.items.map { it.id })
    }

    @Test fun serializedModelsRoundTripThroughResilientCacheParser() {
        val track = SpotifyTrack("song", "Title", "Artist", 1000, "https://image", "Album", "ISRC")
        val playlist = SpotifyPlaylist("list", "List", "https://image", "Owner", "Description", 9)
        val section = SpotifyHomeSection("home", "Home", listOf(playlist), listOf(track))
        assertEquals(listOf(section), SpotifyJson.home(com.google.gson.Gson().toJsonTree(listOf(section))))
        assertEquals(listOf(track), SpotifyJson.tracks(com.google.gson.Gson().toJsonTree(listOf(track))).items)
        assertEquals(listOf(playlist), SpotifyJson.playlists(com.google.gson.Gson().toJsonTree(listOf(playlist))).items)
    }

    @Test fun networkAllowlistRejectsForeignAndCredentialBearingUrls() {
        for (url in listOf("http://api.spotify.com/v1/me", "https://evil.test/v1/me", "https://api.spotify.com.evil.test/v1/me", "https://api.spotify.com/v1/admin", "https://user:pass@api.spotify.com/v1/me", "https://api.spotify.com:444/v1/me")) {
            assertThrows(IllegalArgumentException::class.java) { SpotifyHttp.requireAllowedUrl(url) }
        }
        SpotifyHttp.requireAllowedUrl("https://api.spotify.com/v1/playlists/abc/tracks?offset=100")
    }

    @Test fun homePreservesSectionAndTrackDisplayOrder() {
        val first = SpotifyHomeSection("first", "First", tracks = listOf(SpotifyTrack("one", "One", "Artist"), SpotifyTrack("two", "Two", "Artist")))
        val second = SpotifyHomeSection("second", "Second", playlists = listOf(SpotifyPlaylist("list", "List")))
        val sections = SpotifyJson.home(com.google.gson.Gson().toJsonTree(listOf(first, second)))
        assertEquals(listOf("first", "second"), sections.map { it.id })
        assertEquals(listOf("one", "two"), sections.first().tracks.map { it.id })
    }
}
