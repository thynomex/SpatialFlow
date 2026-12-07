package com.codetrio.spatialflow.viewmodel

import com.codetrio.spatialflow.data.spotify.SpotifyPlaylist
import com.codetrio.spatialflow.model.SongItem
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import org.junit.Assert.*
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class SpotifyPlaylistViewModelTest {
    @Test fun loadingAndLoadedStatesContainPlaylistAndTracks() = runTest {
        val gate = CompletableDeferred<Unit>()
        val repository = TestSpotifyRepository().apply { playlistBlock = { gate.await(); SpotifyPlaylist(it, "Mix") } }
        val model = SpotifyPlaylistViewModel(testApplication(), testDependencies(backgroundScope, repository), backgroundScope)
        model.load("list")
        runCurrent()
        assertTrue(model.isLoading.value)
        gate.complete(Unit)
        runCurrent()
        assertEquals("Mix", model.playlist.value!!.name)
        assertEquals(listOf(testTrack), model.tracks.value)
        assertFalse(model.isLoading.value)
        assertNull(model.errorMessage.value)
    }

    @Test fun laterLoadWinsEvenIfEarlierProviderIgnoresCancellation() = runTest {
        val gate = CompletableDeferred<Unit>()
        val repository = TestSpotifyRepository().apply { playlistBlock = {
            if (it == "old") withContext(NonCancellable) { gate.await() }
            SpotifyPlaylist(it, it)
        } }
        val model = SpotifyPlaylistViewModel(testApplication(), testDependencies(backgroundScope, repository), backgroundScope)
        model.load("old")
        runCurrent()
        model.load("new")
        runCurrent()
        gate.complete(Unit)
        runCurrent()
        assertEquals("new", model.playlist.value!!.id)
        assertFalse(model.isLoading.value)
    }

    @Test fun failureClearAndReloadRecover() = runTest {
        val repository = TestSpotifyRepository().apply { tracksBlock = { throw java.io.IOException("private diagnostic") } }
        val model = SpotifyPlaylistViewModel(testApplication(), testDependencies(backgroundScope, repository), backgroundScope)
        model.load("list")
        runCurrent()
        assertNotNull(model.errorMessage.value)
        assertFalse(model.isLoading.value)
        model.clearError()
        assertNull(model.errorMessage.value)
        repository.tracksBlock = { listOf(testTrack) }
        model.reload()
        runCurrent()
        assertEquals(listOf(testTrack), model.tracks.value)
    }

    @Test fun likedSongsUsesLibraryInsteadOfPlaylistEndpoint() = runTest {
        val repository = TestSpotifyRepository().apply { playlistBlock = { error("Liked tracks are not a playlist endpoint") } }
        val model = SpotifyPlaylistViewModel(testApplication(), testDependencies(backgroundScope, repository), backgroundScope)
        model.load(SpotifyPlaylistViewModel.LIKED_SONGS_ID)
        runCurrent()
        assertEquals("Liked songs", model.playlist.value!!.name)
        assertEquals(listOf(testTrack), model.tracks.value)
        assertFalse(model.isLoading.value)
    }

    @Test fun cachedTrackPlaysWithoutResolvingSpinner() = runTest {
        val matcher = TestSpotifyMatcher().apply { ready = testSong }
        val model = SpotifyPlaylistViewModel(testApplication(), testDependencies(backgroundScope, matcher = matcher), backgroundScope)
        model.load("list")
        runCurrent()
        var played: SongItem? = null
        model.resolveAndPlayTrack(testTrack) { songs, index -> played = songs[index] }
        assertNull(model.matchingTrackId.value)
        runCurrent()
        assertSame(testSong, played)
    }

    @Test fun playAllReturnsResolvedQueueAndSkipsFailedMatches() = runTest {
        val repository = TestSpotifyRepository().apply { tracksBlock = { listOf(testTrack, testTrack.copy(id = "missing")) } }
        val matcher = TestSpotifyMatcher().apply { resolveBlock = { if (it.id == "missing") throw java.io.IOException(); testSong } }
        val model = SpotifyPlaylistViewModel(testApplication(), testDependencies(backgroundScope, repository, matcher), backgroundScope)
        model.load("list")
        runCurrent()
        var result: List<SongItem>? = null
        model.playAll { songs, index -> result = songs; assertEquals(0, index) }
        runCurrent()
        assertEquals(listOf(testSong), result)
    }

    @Test fun logoutFromAnotherScreenClearsOpenPlaylist() = runTest {
        val dependencies = testDependencies(backgroundScope)
        dependencies.auth.connectWithDirectToken("token")
        val model = SpotifyPlaylistViewModel(testApplication(), dependencies, backgroundScope)
        runCurrent()
        model.load("list")
        runCurrent()
        assertTrue(model.tracks.value.isNotEmpty())
        dependencies.auth.logout()
        runCurrent()
        assertTrue(model.tracks.value.isEmpty())
        assertNull(model.playlist.value)
        assertFalse(model.isLoading.value)
    }
}
