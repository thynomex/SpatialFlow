package com.codetrio.spatialflow.data.spotify

import com.codetrio.spatialflow.data.innertube.OnlineSong
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

@OptIn(ExperimentalCoroutinesApi::class)
class SpotifyTrackMatcherTest {
    @get:Rule val temporary = TemporaryFolder()
    private val track = SpotifyTrack("song", "Northern Lights", "The Artist", 180_000, isrc = "US-ABC-12-34567")
    private fun candidate(title: String = track.title, artist: String = "The Artist - Topic", duration: Long = 180_000) =
        OnlineSong("video", title, artist, durationMs = duration)

    @Test fun exactArtistAudioAndDurationWinAgainstVideoAndWrongArtist() {
        val official = SpotifyTrackMatcher.score(track, candidate("Northern Lights (Official Audio)"))
        assertTrue(official > SpotifyTrackMatcher.score(track, candidate("Northern Lights (Official Video)", "The Artist", 204_000)))
        assertTrue(official > SpotifyTrackMatcher.score(track, candidate(artist = "Someone else")))
        assertTrue(official >= SpotifyTrackMatcher.MIN_SCORE)
    }

    @Test fun penalizesUnrequestedRemixLiveAcousticAndCover() {
        val clean = SpotifyTrackMatcher.score(track, candidate())
        for (variant in listOf("Remix", "Live", "Acoustic", "Cover", "Karaoke", "Sped Up")) {
            assertTrue(variant, clean > SpotifyTrackMatcher.score(track, candidate("Northern Lights $variant")))
        }
    }

    @Test fun requestedLiveAndRemixVersionsArePreferred() {
        for (variant in listOf("Live", "Remix", "Acoustic")) {
            val requested = track.copy(title = "Northern Lights $variant")
            assertTrue(SpotifyTrackMatcher.score(requested, candidate(requested.title)) > SpotifyTrackMatcher.score(requested, candidate()))
        }
    }

    @Test fun durationBonusAndPenaltyUseFourAndTwentySecondBounds() {
        assertTrue(SpotifyTrackMatcher.score(track, candidate(duration = 184_000)) > SpotifyTrackMatcher.score(track, candidate(duration = 185_000)))
        assertTrue(SpotifyTrackMatcher.score(track, candidate(duration = 200_000)) > SpotifyTrackMatcher.score(track, candidate(duration = 201_000)))
        assertEquals(SpotifyTrackMatcher.score(track, candidate()), SpotifyTrackMatcher.score(track, candidate(duration = 0).copy(duration = "3:00")))
    }

    @Test fun normalizedKeysUseIsrcAndTitleArtistDurationBucket() {
        val keys = SpotifyTrackMatcher.keys(track)
        assertEquals("isrc:usabc1234567", keys.first())
        assertEquals("northern lights|the artist|36", keys.last())
        assertEquals("beyonce", SpotifyTrackMatcher.normalize("Beyoncé"))
        assertEquals(keys, SpotifyTrackMatcher.keys(track.copy(title = " NORTHERN   LIGHTS ", isrc = "usabc1234567")))
    }

    @Test fun fiveSimultaneousResolvesRunOnlyOneSearch() = runTest {
        val gate = CompletableDeferred<Unit>()
        var calls = 0
        val matcher = SpotifyTrackMatcher(temporary.newFolder(), SpotifyMatchSearch {
            calls++; gate.await(); listOf(candidate())
        }, this, StandardTestDispatcher(testScheduler), { 0 })
        val results = List(5) { async { matcher.resolve(track) } }
        runCurrent()
        assertEquals(1, calls)
        gate.complete(Unit)
        val songs = results.awaitAll()
        songs.forEach { assertSame(songs.first(), it) }
        assertEquals("video", matcher.cachedMatch(track)!!.videoId)
    }

    @Test fun persistenceRoundTripMakesNewMatcherSearchFree() = runTest {
        val directory = temporary.newFolder()
        val dispatcher = StandardTestDispatcher(testScheduler)
        val first = SpotifyTrackMatcher(directory, SpotifyMatchSearch { listOf(candidate()) }, this, dispatcher, { 100 })
        first.resolve(track)
        first.flush()
        val restored = SpotifyTrackMatcher(directory, SpotifyMatchSearch { error("Must hit disk cache") }, this, dispatcher, { 200 })
        restored.warmUp()
        val song = restored.resolve(track)
        assertEquals("video", song.videoId)
        assertSame(song, restored.cachedMatch(track))
        assertEquals(0, directory.listFiles()!!.count { it.extension == "tmp" })
    }

    @Test fun cacheExpiresAtThirtyDaysAndClockRollbackIsMiss() = runTest {
        var now = 1000L
        var searches = 0
        val matcher = SpotifyTrackMatcher(temporary.newFolder(), SpotifyMatchSearch { searches++; listOf(candidate()) }, this, StandardTestDispatcher(testScheduler), { now })
        matcher.resolve(track)
        now += SpotifyTrackMatcher.CACHE_TTL_MS
        assertNull(matcher.cachedMatch(track))
        matcher.resolve(track)
        assertEquals(2, searches)
        now = 0
        assertNull(matcher.cachedMatch(track))
    }

    @Test fun prefetchHonorsEightTrackLimitAndFourConcurrentSearches() = runTest {
        var active = 0
        var peak = 0
        var searches = 0
        val matcher = SpotifyTrackMatcher(temporary.newFolder(), SpotifyMatchSearch { query ->
            active++
            peak = maxOf(active, peak)
            searches++
            delay(100)
            active--
            listOf(OnlineSong("video-$query", query.removeSuffix(" Artist"), "Artist", durationMs = 180_000))
        }, this, StandardTestDispatcher(testScheduler), { 0 })
        val tracks = List(20) { SpotifyTrack("track-$it", "Title $it", "Artist", 180_000) }
        matcher.prefetchMatches(tracks).join()
        assertEquals(8, searches)
        assertEquals(4, peak)
        assertNotNull(matcher.cachedMatch(tracks.first()))
        assertNull(matcher.cachedMatch(tracks[8]))
    }

    @Test fun poorMatchesAreRejectedAndFailureCanRetry() = runTest {
        var calls = 0
        val matcher = SpotifyTrackMatcher(temporary.newFolder(), SpotifyMatchSearch {
            calls++
            if (calls == 1) listOf(candidate("Completely Different", "Unrelated", 30_000)) else listOf(candidate())
        }, this, StandardTestDispatcher(testScheduler), { 0 })
        try { matcher.resolve(track); fail("Bad match must not play") } catch (_: SpotifyException) { }
        assertEquals("video", matcher.resolve(track).videoId)
        assertEquals(2, calls)
    }

    @Test fun lruEvictsOldMatchesWithinConfiguredBound() = runTest {
        val matcher = SpotifyTrackMatcher(temporary.newFolder(), SpotifyMatchSearch { query ->
            listOf(candidate(query.removeSuffix(" The Artist")))
        }, this, StandardTestDispatcher(testScheduler), { 0 }, capacity = 2)
        val first = track.copy(id = "first", title = "First", isrc = null)
        val second = track.copy(id = "second", title = "Second", isrc = null)
        val third = track.copy(id = "third", title = "Third", isrc = null)
        matcher.resolve(first)
        matcher.resolve(second)
        matcher.resolve(third)
        assertNull(matcher.cachedMatch(first))
        assertNotNull(matcher.cachedMatch(third))
    }

    @Test fun warmPersistentMatchBenchmarkDoesNotReadFileOrSearch() = runTest {
        val directory = temporary.newFolder()
        val dispatcher = StandardTestDispatcher(testScheduler)
        val first = SpotifyTrackMatcher(directory, SpotifyMatchSearch { listOf(candidate()) }, this, dispatcher, { 0 })
        first.resolve(track)
        first.flush()
        val matcher = SpotifyTrackMatcher(directory, SpotifyMatchSearch { error("No search on warm hit") }, this, dispatcher, { 0 })
        matcher.warmUp()
        java.io.File(directory, "spotify_yt_match_cache.json").delete()
        repeat(1000) { matcher.cachedMatch(track) }
        val start = System.nanoTime()
        repeat(10_000) { assertNotNull(matcher.cachedMatch(track)) }
        val averageNs = (System.nanoTime() - start) / 10_000
        println("SpotifyTrackMatcher warm persisted lookup average: $averageNs ns")
        assertTrue("Warm matched lookup should average below 5 ms", averageNs < 5_000_000)
    }
}
