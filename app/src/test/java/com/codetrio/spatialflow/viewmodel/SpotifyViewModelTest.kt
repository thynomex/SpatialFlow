package com.codetrio.spatialflow.viewmodel

import android.app.Application
import com.codetrio.spatialflow.data.spotify.*
import com.codetrio.spatialflow.model.SongItem
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import org.junit.Assert.*
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class SpotifyViewModelTest {
    @Test fun loginLoadsHomeProfileAndLibraryThenLogoutClearsEverything() = runTest {
        val dependencies = testDependencies(backgroundScope)
        val model = SpotifyViewModel(testApplication(), dependencies, backgroundScope, false)
        assertEquals(SpotifyAuthState.Disconnected, model.authState.value)
        model.connectWithDirectToken("token")
        runCurrent()
        assertEquals(SpotifyAuthState.Connected, model.authState.value)
        assertEquals("Listener", model.accountName.value)
        assertEquals("https://avatar", model.accountAvatarUrl.value)
        assertEquals(1, model.homeFeed.value.size)
        assertEquals(1, model.playlists.value.size)
        assertEquals(1, model.likedTracks.value.size)
        assertFalse(model.isLoadingHome.value)
        model.logout()
        runCurrent()
        assertEquals(SpotifyAuthState.Disconnected, model.authState.value)
        assertNull(model.accountName.value)
        assertTrue(model.homeFeed.value.isEmpty())
        assertTrue(model.playlists.value.isEmpty())
        assertTrue(model.likedTracks.value.isEmpty())
    }

    @Test fun cookieLoginShowsAuthenticatingThenConnected() = runTest {
        val gate = CompletableDeferred<Unit>()
        val dependencies = testDependencies(backgroundScope, exchange = SpotifyTokenExchange {
            gate.await(); SpotifyTransportToken("token", 100_000)
        })
        val model = SpotifyViewModel(testApplication(), dependencies, backgroundScope, false)
        model.connectWithCookies("cookie")
        runCurrent()
        assertEquals(SpotifyAuthState.Authenticating, model.authState.value)
        gate.complete(Unit)
        runCurrent()
        assertEquals(SpotifyAuthState.Connected, model.authState.value)
    }

    @Test fun failedLoginExposesSanitizedError() = runTest {
        val dependencies = testDependencies(backgroundScope, exchange = SpotifyTokenExchange { throw java.io.IOException("private cookie") })
        val model = SpotifyViewModel(testApplication(), dependencies, backgroundScope, false)
        model.connectWithCookies("secret")
        runCurrent()
        assertEquals(SpotifyAuthState.Error, model.authState.value)
        assertNotNull(model.errorMessage.value)
        assertFalse(model.errorMessage.value!!.contains("private"))
    }

    @Test fun homeFailureKeepsCachedFeedAndEndsLoading() = runTest {
        val repository = TestSpotifyRepository().apply {
            home = flowOf(SpotifyResource(listOf(testSection), true), SpotifyResource(listOf(testSection), error = "Offline"))
        }
        val model = SpotifyViewModel(testApplication(), testDependencies(backgroundScope, repository), backgroundScope, false)
        model.connectWithDirectToken("token")
        runCurrent()
        assertEquals(listOf(testSection), model.homeFeed.value)
        assertEquals("Offline", model.homeError.value)
        assertFalse(model.isLoadingHome.value)
    }

    @Test fun uncachedTappedRowResolvesAndClearsOnlyItsSpinner() = runTest {
        val gate = CompletableDeferred<Unit>()
        val matcher = TestSpotifyMatcher().apply { resolveBlock = { gate.await(); testSong } }
        val model = SpotifyViewModel(testApplication(), testDependencies(backgroundScope, matcher = matcher), backgroundScope, false)
        model.connectWithDirectToken("token")
        runCurrent()
        var result: List<SongItem>? = null
        model.resolveAndPlayTrack(testTrack, listOf(testTrack)) { songs, index -> result = songs; assertEquals(0, index) }
        runCurrent()
        assertEquals(testTrack.id, model.matchingTrackId.value)
        gate.complete(Unit)
        runCurrent()
        assertEquals(listOf(testSong), result)
        assertNull(model.matchingTrackId.value)
    }

    @Test fun logoutSuppressesLatePlayback() = runTest {
        val gate = CompletableDeferred<Unit>()
        val matcher = TestSpotifyMatcher().apply { resolveBlock = { withContext(NonCancellable) { gate.await() }; testSong } }
        val model = SpotifyViewModel(testApplication(), testDependencies(backgroundScope, matcher = matcher), backgroundScope, false)
        model.connectWithDirectToken("token")
        runCurrent()
        var played = false
        model.resolveAndPlayTrack(testTrack, listOf(testTrack)) { _, _ -> played = true }
        runCurrent()
        model.logout()
        gate.complete(Unit)
        runCurrent()
        assertFalse(played)
        assertNull(model.matchingTrackId.value)
    }

    @Test fun restoreSessionLoadsWithoutConnectingAgain() = runTest {
        val dependencies = testDependencies(backgroundScope)
        dependencies.auth.connectWithDirectToken("token")
        val model = SpotifyViewModel(testApplication(), dependencies, backgroundScope)
        runCurrent()
        assertEquals(SpotifyAuthState.Connected, model.authState.value)
        assertEquals("Listener", model.accountName.value)
    }

    @Test fun independentLoginViewModelUpdatesAlreadyMountedExplore() = runTest {
        val dependencies = testDependencies(backgroundScope)
        val explore = SpotifyViewModel(testApplication(), dependencies, backgroundScope, false)
        val login = SpotifyViewModel(testApplication(), dependencies, backgroundScope, false)
        runCurrent()
        login.connectWithDirectToken("token")
        runCurrent()
        assertEquals("Listener", explore.accountName.value)
        assertEquals(listOf(testSection), explore.homeFeed.value)
        login.logout()
        runCurrent()
        assertTrue(explore.homeFeed.value.isEmpty())
        assertNull(explore.accountName.value)
    }

    @Test fun selectingNewTrackKeepsNewSpinnerWhileCancelledOldTrackCompletes() = runTest {
        val firstGate = CompletableDeferred<Unit>()
        val secondGate = CompletableDeferred<Unit>()
        val matcher = TestSpotifyMatcher().apply { resolveBlock = {
            withContext(NonCancellable) { if (it.id == "song") firstGate.await() else secondGate.await() }
            testSong
        } }
        val model = SpotifyViewModel(testApplication(), testDependencies(backgroundScope, matcher = matcher), backgroundScope, false)
        model.connectWithDirectToken("token")
        runCurrent()
        var oldPlayed = false
        model.resolveAndPlayTrack(testTrack, listOf(testTrack)) { _, _ -> oldPlayed = true }
        runCurrent()
        val nextTrack = testTrack.copy(id = "next")
        model.resolveAndPlayTrack(nextTrack, listOf(nextTrack)) { _, _ -> }
        runCurrent()
        firstGate.complete(Unit)
        runCurrent()
        assertFalse(oldPlayed)
        assertEquals("next", model.matchingTrackId.value)
        secondGate.complete(Unit)
        runCurrent()
        assertNull(model.matchingTrackId.value)
    }

    @Test fun failedExternalLoginCannotLeavePreviousAccountsFeedVisible() = runTest {
        val dependencies = testDependencies(backgroundScope)
        val model = SpotifyViewModel(testApplication(), dependencies, backgroundScope, false)
        model.connectWithDirectToken("first")
        runCurrent()
        assertTrue(model.homeFeed.value.isNotEmpty())
        try { dependencies.auth.loginWithManualToken("Cookie: missing=yes") } catch (_: IllegalArgumentException) { }
        runCurrent()
        assertTrue(model.homeFeed.value.isEmpty())
        assertNull(model.accountName.value)
        assertNotNull(model.errorMessage.value)
    }

    @Test fun logoutCacheFailureIsReportedWithoutCrashing() = runTest {
        val repository = TestSpotifyRepository()
        val dependencies = testDependencies(backgroundScope, repository)
        val model = SpotifyViewModel(testApplication(), dependencies, backgroundScope, false)
        model.connectWithDirectToken("token")
        runCurrent()
        repository.clearBlock = { throw java.io.IOException("private path") }
        model.logout()
        runCurrent()
        assertEquals(SpotifyAuthState.Disconnected, model.authState.value)
        assertTrue(model.homeFeed.value.isEmpty())
        assertNotNull(model.errorMessage.value)
    }
}

internal fun testApplication(): Application {
    val field = sun.misc.Unsafe::class.java.getDeclaredField("theUnsafe").apply { isAccessible = true }
    return (field.get(null) as sun.misc.Unsafe).allocateInstance(Application::class.java) as Application
}

internal val testTrack = SpotifyTrack("song", "Title", "Artist", 180_000)
internal val testSection = SpotifyHomeSection("home", "Home", tracks = listOf(testTrack))
internal val testSong = SongItem(1, "Title", "Artist", -1, null, 180_000, 0, null).apply { videoId = "video" }

internal fun testDependencies(
    scope: CoroutineScope,
    repository: TestSpotifyRepository = TestSpotifyRepository(),
    matcher: TestSpotifyMatcher = TestSpotifyMatcher(),
    exchange: SpotifyTokenExchange = SpotifyTokenExchange { SpotifyTransportToken("token", 100_000) },
): SpotifyDependencies = SpotifyDependencies(SpotifyAuthManager(MemorySpotifyTokenStore(), exchange, scope, { 0 }), repository, matcher)

internal class TestSpotifyRepository : SpotifyRepositorySource {
    var home: Flow<SpotifyResource<List<SpotifyHomeSection>>> = flowOf(SpotifyResource(listOf(testSection)))
    var playlistBlock: suspend (String) -> SpotifyPlaylist = { SpotifyPlaylist(it, "Playlist") }
    var tracksBlock: suspend (String) -> List<SpotifyTrack> = { listOf(testTrack) }
    var clearCalls = 0
    var clearBlock: suspend () -> Unit = { }
    override fun observeHome(forceRefresh: Boolean) = home
    override fun observePlaylists(forceRefresh: Boolean) = flowOf(SpotifyResource(listOf(SpotifyPlaylist("list", "Library"))))
    override fun observeLikedTracks(forceRefresh: Boolean) = flowOf(SpotifyResource(listOf(testTrack)))
    override suspend fun getProfile() = SpotifyProfile("user", "Listener", "https://avatar")
    override suspend fun getPlaylist(playlistId: String) = playlistBlock(playlistId)
    override suspend fun getPlaylistTracks(playlistId: String) = tracksBlock(playlistId)
    override suspend fun clearCache() { clearCalls++; clearBlock() }
}

internal class TestSpotifyMatcher : SpotifyMatcher {
    override val cacheRevision = MutableStateFlow(0L)
    var ready: SongItem? = null
    var resolveBlock: suspend (SpotifyTrack) -> SongItem = { testSong }
    override fun cachedMatch(track: SpotifyTrack) = ready
    override suspend fun resolve(track: SpotifyTrack) = resolveBlock(track)
    override fun prefetchMatches(tracks: List<SpotifyTrack>, limit: Int) = Job().apply { complete() }
}
