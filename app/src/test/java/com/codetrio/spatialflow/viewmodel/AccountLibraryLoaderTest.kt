package com.codetrio.spatialflow.viewmodel

import com.codetrio.spatialflow.data.innertube.OnlineAlbum
import com.codetrio.spatialflow.data.innertube.OnlineArtist
import com.codetrio.spatialflow.data.innertube.OnlineArtistRef
import com.codetrio.spatialflow.data.innertube.OnlinePlaylist
import com.codetrio.spatialflow.data.innertube.OnlineSong
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
class AccountLibraryLoaderTest {
    @Test fun allSixEndpointsStartTogetherAndCompleteInOneNetworkDelay() = runTest {
        val source = FakeSource()
        val loader = AccountLibraryLoader(backgroundScope, source) { testScheduler.currentTime }
        val pending = async { loader.load() }
        runCurrent()
        assertEquals(6, source.calls)
        assertFalse(pending.isCompleted)
        val result = pending.await()
        assertEquals(100L, testScheduler.currentTime)
        assertTrue(result.failures.isEmpty())
        assertEquals(listOf("Followed", "From album", "From song"), result.library.artists.map { it.title })
    }

    @Test fun tabsDeduplicateInflightLoadsAndReuseResultsUntilFiveMinuteExpiry() = runTest {
        val source = FakeSource()
        var now = 0L
        val loader = AccountLibraryLoader(backgroundScope, source) { now }
        val results = List(6) { async { loader.load() } }.awaitAll()
        assertEquals(6, source.calls)
        results.forEach { assertSame(results[0], it) }
        now = 299_999L
        assertSame(results[0], loader.load())
        assertEquals(6, source.calls)
        now = 300_000L
        loader.load()
        assertEquals(12, source.calls)
        loader.load(force = true)
        assertEquals(18, source.calls)
    }

    @Test fun cancellingATabDoesNotCancelAnotherTabsSharedRequest() = runTest {
        val source = FakeSource()
        val loader = AccountLibraryLoader(backgroundScope, source) { 0L }
        val first = async { loader.load() }
        runCurrent()
        first.cancel()
        val other = async { loader.load() }
        assertTrue(other.await().failures.isEmpty())
        assertEquals(6, source.calls)
    }

    @Test fun sessionInvalidationCancelsInflightWorkAndDropsCachedAccountData() = runTest {
        val source = FakeSource()
        val loader = AccountLibraryLoader(backgroundScope, source) { 0L }
        val pending = async { loader.load() }
        runCurrent()
        loader.invalidate()
        runCurrent()
        assertTrue(pending.isCancelled)
        loader.load()
        assertEquals(12, source.calls)
        loader.invalidate()
        loader.load()
        assertEquals(18, source.calls)
    }

    @Test fun podcastFailureUsesFreshParallelPlaylistsAndDoesNotCacheFailureForFiveMinutes() = runTest {
        val source = FakeSource().apply { failPodcasts = true }
        val loader = AccountLibraryLoader(backgroundScope, source) { 0L }
        val result = loader.load()
        assertEquals(listOf("Podcast show"), result.library.playlists.map { it.title })
        assertEquals(result.library.playlists, result.library.podcasts)
        assertEquals(1, result.failures.size)
        source.failPodcasts = false
        assertTrue(loader.load().failures.isEmpty())
        assertEquals(12, source.calls)
    }

    @Test fun partialRefreshKeepsLastSuccessfulSectionsAndMergesArtistsWithoutDuplicates() = runTest {
        val source = FakeSource()
        val loader = AccountLibraryLoader(backgroundScope, source) { 0L }
        val previous = loader.load().library
        source.failAlbums = true
        val updated = loader.load(force = true)
        assertSame(previous.albums, updated.library.albums)
        assertEquals(3, updated.library.artists.size)
        assertEquals(1, updated.failures.size)
    }

    private class FakeSource : AccountLibrarySource {
        var calls = 0
        var failPodcasts = false
        var failAlbums = false
        private suspend fun <T> response(value: T, fail: Boolean = false): Result<T> {
            calls++
            delay(100)
            return if (fail) Result.failure(IllegalStateException("Network unavailable")) else Result.success(value)
        }
        override suspend fun playlists() = response(listOf(OnlinePlaylist("new", "New playlist"),
            OnlinePlaylist("podcast", "Podcast show")))
        override suspend fun podcasts() = response(emptyList<OnlinePlaylist>(), failPodcasts)
        override suspend fun albums() = response(listOf(OnlineAlbum(
            browseId = "album", title = "Album", artists = listOf(
                OnlineArtistRef("From album", "album-artist"), OnlineArtistRef("Duplicate", "followed"))
        )), failAlbums)
        override suspend fun songs() = response(listOf(OnlineSong("song", "Song", "From song", artistId = "song-artist")))
        override suspend fun history() = response(emptyList<OnlineSong>())
        override suspend fun artists() = response(listOf(OnlineArtist("followed", "Followed")))
    }
}
