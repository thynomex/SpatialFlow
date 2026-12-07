package com.codetrio.spatialflow.data.spotify

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test

class SpotifyApiClientTest {
    @Test fun playlistsFollowPaginationWithoutReusingCollectionEtag() = runTest {
        val auth = SpotifyAuthManager(MemorySpotifyTokenStore(), scope = this, clock = { 0 })
        auth.connectWithDirectToken("token")
        val requests = mutableListOf<okhttp3.Request>()
        val api = SpotifyApiClient(auth, SpotifyHttpTransport { request ->
            requests += request
            if (requests.size == 1) SpotifyHttpResponse(200, """{"items":[{"id":"one","name":"One"}],"next":"https://api.spotify.com/v1/me/playlists?offset=1"}""", "page-tag")
            else SpotifyHttpResponse(200, """{"items":[{"id":"two","name":"Two"}],"next":null}""")
        })
        val response = api.playlists("old")
        assertEquals(listOf("one", "two"), response.value!!.map { it.id })
        assertNull(response.etag)
        assertEquals("old", requests.first().header("If-None-Match"))
        assertNull(requests.last().header("If-None-Match"))
        assertTrue(requests.all { it.header("Authorization") == "Bearer token" })
    }

    @Test fun untrustedAndCyclicPaginationNeverReceivesBearer() = runTest {
        for (next in listOf("https://evil.test/collect", "https://api.spotify.com/v1/me", "https://api.spotify.com/v1/me/playlists?limit=50")) {
            val auth = SpotifyAuthManager(MemorySpotifyTokenStore(), scope = this, clock = { 0 })
            auth.connectWithDirectToken("token")
            var calls = 0
            val api = SpotifyApiClient(auth, SpotifyHttpTransport {
                calls++
                SpotifyHttpResponse(200, """{"items":[],"next":"$next"}""")
            })
            api.playlists()
            assertEquals(1, calls)
        }
    }

    @Test fun homeFallsBackToPublicLibraryAndSearchWhenQueryChanges() = runTest {
        val auth = SpotifyAuthManager(MemorySpotifyTokenStore(), scope = this, clock = { 0 })
        auth.connectWithDirectToken("token")
        val paths = mutableSetOf<String>()
        val api = SpotifyApiClient(auth, SpotifyHttpTransport { request ->
            paths += request.url.encodedPath
            when (request.url.encodedPath) {
                "/pathfinder/v2/query" -> SpotifyHttpResponse(200, """{"errors":[{"message":"PersistedQueryNotFound"}]}""")
                "/v1/me/playlists" -> SpotifyHttpResponse(200, """{"items":[{"id":"playlist","name":"Playlist"}]}""")
                "/v1/me/tracks" -> SpotifyHttpResponse(200, """{"items":[{"track":{"id":"song","name":"Song"}}]}""")
                "/v1/search" -> SpotifyHttpResponse(200, """{"playlists":{"items":[{"id":"focus","name":"Focus"}]}}""")
                else -> error("Unexpected endpoint")
            }
        })
        val sections = api.home().value!!
        assertEquals(listOf("liked", "library", "discover"), sections.map { it.id })
        assertEquals(4, paths.size)
    }

    @Test fun notModifiedDoesNotParseEmptyResponse() = runTest {
        val auth = SpotifyAuthManager(MemorySpotifyTokenStore(), scope = this, clock = { 0 })
        auth.connectWithDirectToken("token")
        val result = SpotifyApiClient(auth, SpotifyHttpTransport { SpotifyHttpResponse(304, "", "tag") }).likedTracks("tag")
        assertTrue(result.notModified)
        assertNull(result.value)
    }

    @Test fun searchEscapesQueryAndParsesOnlyTrackContainer() = runTest {
        val auth = SpotifyAuthManager(MemorySpotifyTokenStore(), scope = this, clock = { 0 })
        auth.connectWithDirectToken("token")
        val query = "A & B #remix"
        val api = SpotifyApiClient(auth, SpotifyHttpTransport {
            assertEquals(query, it.url.queryParameter("q"))
            assertEquals("track", it.url.queryParameter("type"))
            SpotifyHttpResponse(200, """{"tracks":{"items":[{"id":"song","name":"Song"}]}}""")
        })
        assertEquals("song", api.search(query).single().id)
    }

    @Test fun forbiddenAndRateLimitedRequestsAreNotRetried() = runTest {
        for (code in listOf(403, 429)) {
            val auth = SpotifyAuthManager(MemorySpotifyTokenStore(), scope = this, clock = { 0 })
            auth.connectWithDirectToken("token")
            var calls = 0
            val api = SpotifyApiClient(auth, SpotifyHttpTransport { calls++; SpotifyHttpResponse(code, "secret") })
            try { api.profile(); fail("Expected HTTP failure") } catch (error: SpotifyException) {
                assertEquals(code, error.statusCode)
                assertFalse(error.message!!.contains("secret"))
            }
            assertEquals(1, calls)
        }
    }

    @Test fun unauthorizedCookieSessionRetriesExactlyOnceWithNewToken() = runTest {
        var exchanges = 0
        val auth = SpotifyAuthManager(MemorySpotifyTokenStore(), SpotifyTokenExchange {
            SpotifyTransportToken("token${++exchanges}", 100_000)
        }, this, { 0 })
        auth.connectWithCookies("cookie")
        var requests = 0
        val api = SpotifyApiClient(auth, SpotifyHttpTransport {
            requests++
            if (requests == 1) SpotifyHttpResponse(401, "") else {
                assertEquals("Bearer token2", it.header("Authorization"))
                SpotifyHttpResponse(200, """{"id":"user"}""")
            }
        })
        assertEquals("user", api.profile().id)
        assertEquals(2, exchanges)
        assertEquals(2, requests)
    }

    @Test fun cancellationNeverBecomesHomeFallback() = runTest {
        val auth = SpotifyAuthManager(MemorySpotifyTokenStore(), scope = this, clock = { 0 })
        auth.connectWithDirectToken("token")
        var requests = 0
        val api = SpotifyApiClient(auth, SpotifyHttpTransport { requests++; throw CancellationException("cancel") })
        try { api.home(); fail("Expected cancellation") } catch (_: CancellationException) { }
        assertEquals(1, requests)
    }
}
