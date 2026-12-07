package com.codetrio.spatialflow.data.spotify

import com.google.gson.Gson
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

@OptIn(ExperimentalCoroutinesApi::class)
class SpotifyCacheTest {
    @get:Rule val temporary = TemporaryFolder()
    private val gson = Gson()

    @Test fun missHitTtlAndColdRestore() = runTest {
        var now = 1000L
        val directory = temporary.newFolder()
        val dispatcher = StandardTestDispatcher(testScheduler)
        val cache = SpotifyDiskCache(directory, dispatcher) { now }
        assertNull(cache.read("account:home"))
        val entry = cache.write("account:home", gson.toJsonTree(listOf("cached")), "etag")
        assertSame(entry, cache.peek("account:home"))
        assertTrue(entry.isFresh(now, SpotifyDiskCache.HOME_TTL_MS))
        now += SpotifyDiskCache.HOME_TTL_MS
        assertFalse(entry.isFresh(now, SpotifyDiskCache.HOME_TTL_MS))
        assertFalse(entry.isFresh(0, SpotifyDiskCache.HOME_TTL_MS))
        val restored = SpotifyDiskCache(directory, dispatcher) { now }.read("account:home")!!
        assertEquals(entry, restored)
        assertEquals("etag", restored.etag)
    }

    @Test fun atomicReplacementLeavesOnlyOneValidFileAndNoTemporaryFiles() = runTest {
        val directory = temporary.newFolder()
        val cache = SpotifyDiskCache(directory, StandardTestDispatcher(testScheduler)) { 100 }
        repeat(5) { cache.write("same-key", gson.toJsonTree(it)) }
        val files = File(directory, "spotify_cache").listFiles()!!
        assertEquals(1, files.size)
        assertEquals("json", files.single().extension)
        assertEquals(4, SpotifyDiskCache(directory, StandardTestDispatcher(testScheduler)).read("same-key")!!.payload.asInt)
    }

    @Test fun corruptionIsACacheMissAndNeverDeletesUnrelatedFiles() = runTest {
        val directory = temporary.newFolder()
        val cache = SpotifyDiskCache(directory, StandardTestDispatcher(testScheduler))
        cache.write("key", gson.toJsonTree("value"))
        File(directory, "spotify_cache").listFiles()!!.single().writeText("{broken")
        assertNull(SpotifyDiskCache(directory, StandardTestDispatcher(testScheduler)).read("key"))
        val unrelated = File(directory, "unrelated.txt").apply { writeText("keep") }
        cache.clear()
        assertTrue(unrelated.exists())
        assertNull(cache.peek("key"))
    }

    @Test fun cacheKeysCannotEscapeDirectoryAndAccountsAreIsolated() = runTest {
        val directory = temporary.newFolder()
        val cache = SpotifyDiskCache(directory, StandardTestDispatcher(testScheduler))
        cache.write("../../outside", gson.toJsonTree("inside"))
        cache.write("alice:home", gson.toJsonTree("alice"))
        cache.write("bob:home", gson.toJsonTree("bob"))
        assertEquals("alice", cache.read("alice:home")!!.payload.asString)
        assertEquals("bob", cache.read("bob:home")!!.payload.asString)
        assertEquals(listOf("spotify_cache"), directory.list()!!.toList())
    }

    @Test fun freshRepositoryHitDoesNotFetchAndUsesSameDecodedList() = runTest {
        val cache = SpotifyDiskCache(temporary.newFolder(), StandardTestDispatcher(testScheduler)) { 0 }
        val source = FakeSpotifySource()
        val repository = SpotifyRepository(source, cache, { "account" }, this) { 0 }
        val first = repository.observePlaylists().toList().last()
        val next = repository.observePlaylists().toList().single()
        assertSame(first.value, next.value)
        assertEquals(1, source.playlistCalls)
        assertFalse(next.isLoading)
    }

    @Test fun staleValueIsEmittedBeforeNetworkAnd304RenewsTtl() = runTest {
        var now = 0L
        val cache = SpotifyDiskCache(temporary.newFolder(), StandardTestDispatcher(testScheduler)) { now }
        cache.write("account:playlists", gson.toJsonTree(listOf(SpotifyPlaylist("list", "Cached"))), "old-tag")
        now = SpotifyDiskCache.PLAYLISTS_TTL_MS + 1
        val gate = CompletableDeferred<Unit>()
        val source = FakeSpotifySource().apply { fetchPlaylists = { etag ->
            assertEquals("old-tag", etag)
            gate.await()
            SpotifyApiResult(null, "new-tag", true)
        } }
        val repository = SpotifyRepository(source, cache, { "account" }, this) { now }
        val states = mutableListOf<SpotifyResource<List<SpotifyPlaylist>>>()
        val request = async { repository.observePlaylists().toList(states) }
        runCurrent()
        assertEquals("Cached", states.single().value!!.single().name)
        assertTrue(states.single().isLoading)
        gate.complete(Unit)
        request.await()
        assertFalse(states.last().isLoading)
        assertEquals(now, cache.peek("account:playlists")!!.savedAtMs)
        assertEquals("new-tag", cache.peek("account:playlists")!!.etag)
    }

    @Test fun simultaneousRevisitsDeduplicateFetchAndRetainStaleOnFailure() = runTest {
        val cache = SpotifyDiskCache(temporary.newFolder(), StandardTestDispatcher(testScheduler)) { 0 }
        cache.write("account:playlists", gson.toJsonTree(listOf(SpotifyPlaylist("list", "Cached"))))
        val gate = CompletableDeferred<Unit>()
        val source = FakeSpotifySource().apply { fetchPlaylists = {
            gate.await()
            throw java.io.IOException("sensitive diagnostic")
        } }
        val repository = SpotifyRepository(source, cache, { "account" }, this) { 1_000_000 }
        val requests = List(5) { async { repository.observePlaylists().toList() } }
        runCurrent()
        assertEquals(1, source.playlistCalls)
        gate.complete(Unit)
        val results = requests.awaitAll()
        results.forEach { states ->
            assertEquals("Cached", states.last().value!!.single().name)
            assertNotNull(states.last().error)
            assertFalse(states.last().error!!.contains("sensitive"))
        }
    }

    @Test fun lateResponseCannotWriteDataForNewAccount() = runTest {
        var account: String? = "alice"
        val cache = SpotifyDiskCache(temporary.newFolder(), StandardTestDispatcher(testScheduler))
        val gate = CompletableDeferred<Unit>()
        val source = FakeSpotifySource().apply { fetchPlaylists = { gate.await(); SpotifyApiResult(listOf(SpotifyPlaylist("alice", "Private"))) } }
        val repository = SpotifyRepository(source, cache, { account }, this)
        val request = async { repository.observePlaylists().toList() }
        runCurrent()
        account = "bob"
        gate.complete(Unit)
        try { request.await(); fail("Expected session cancellation") } catch (_: kotlinx.coroutines.CancellationException) { }
        assertNull(cache.peek("alice:playlists"))
        assertNull(cache.peek("bob:playlists"))
    }

    @Test fun warmCacheReadBenchmarkHasNoDiskDependency() = runTest {
        val directory = temporary.newFolder()
        val cache = SpotifyDiskCache(directory, StandardTestDispatcher(testScheduler))
        val entry = cache.write("key", gson.toJsonTree("cached"))
        File(directory, "spotify_cache").listFiles()!!.single().delete()
        repeat(1000) { assertSame(entry, cache.peek("key")) }
        val started = System.nanoTime()
        repeat(10_000) { cache.peek("key") }
        val averageNs = (System.nanoTime() - started) / 10_000
        println("SpotifyDiskCache warm lookup average: $averageNs ns")
        assertTrue("Warm memory lookup should stay below 5 ms average", averageNs < 5_000_000)
        assertSame(entry, cache.read("key"))
    }
}

internal class FakeSpotifySource : SpotifyDataSource {
    var playlistCalls = 0
    var fetchPlaylists: suspend (String?) -> SpotifyApiResult<List<SpotifyPlaylist>> = { SpotifyApiResult(listOf(SpotifyPlaylist("list", "Library"))) }
    override suspend fun profile() = SpotifyProfile("user", "Listener")
    override suspend fun home(etag: String?) = SpotifyApiResult(emptyList<SpotifyHomeSection>())
    override suspend fun playlists(etag: String?): SpotifyApiResult<List<SpotifyPlaylist>> { playlistCalls++; return fetchPlaylists(etag) }
    override suspend fun likedTracks(etag: String?) = SpotifyApiResult(emptyList<SpotifyTrack>())
    override suspend fun playlist(id: String) = SpotifyPlaylist(id, "Playlist")
    override suspend fun playlistTracks(id: String) = emptyList<SpotifyTrack>()
    override suspend fun search(query: String) = emptyList<SpotifyTrack>()
}
