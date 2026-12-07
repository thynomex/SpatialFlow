package com.codetrio.spatialflow.data.lastfm

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class LastFmScrobbleEngineTest {
    private class Fixture(val scope: TestScope) {
        val dao = FakeScrobbleDao()
        val api = FakeLastFmGateway()
        val settings = MutableStateFlow(LastFmSettings())
        val network = MutableStateFlow(LastFmNetworkState())
        var account: LastFmAccess? = LastFmAccess(LastFmApiCredentials("test-api-key", "test-secret"), LastFmSession("listener", "test-session"))
        val errors = mutableListOf<String>()
        val engine = LastFmScrobbleEngine(dao, api, { account }, settings, network, scope.backgroundScope,
            wallClockMs = { 1_700_000_000_000 + scope.testScheduler.currentTime }, elapsedMs = { scope.testScheduler.currentTime }, onError = { errors += it })
        fun start(duration: Long = 300_000, key: String = "song") = engine.onTrackStarted(key, "Song", "Artist", "Album", duration)
        suspend fun tick(delta: Long, duration: Long = 300_000, key: String = "song") {
            scope.advanceTimeBy(delta)
            engine.onPlaybackTick(key, delta, duration)
            scope.runCurrent()
        }
    }

    @Test fun rejectsTracksUnderThirtySeconds() = runTest {
        val fixture = Fixture(this)
        fixture.start(29_999)
        fixture.tick(30_000, 29_999)
        assertTrue(fixture.dao.rows.isEmpty())
    }

    @Test fun thirtySecondTrackQualifiesAfterFifteenSecondsExactlyOnce() = runTest {
        val fixture = Fixture(this)
        fixture.start(30_000)
        fixture.tick(14_999, 30_000)
        assertEquals(0, fixture.dao.rows.size)
        fixture.tick(1, 30_000)
        fixture.tick(30_000, 30_000)
        assertEquals(1, fixture.dao.rows.size)
        assertEquals(1_700_000_000L, fixture.dao.rows.single().timestampSec)
    }

    @Test fun fiftyPercentThresholdAndFourMinuteCap() {
        assertEquals(150_000L, LastFmScrobbleEngine.thresholdMs(300_000))
        assertEquals(240_000L, LastFmScrobbleEngine.thresholdMs(1_200_000))
        assertEquals(90_000L, LastFmScrobbleEngine.thresholdMs(300_000, 30))
        assertEquals(240_000L, LastFmScrobbleEngine.thresholdMs(300_000, 90))
    }

    @Test fun longTrackQueuesAtFourMinutesNotAtHalfItsLength() = runTest {
        val fixture = Fixture(this)
        fixture.start(1_200_000)
        fixture.tick(239_999, 1_200_000)
        assertTrue(fixture.dao.rows.isEmpty())
        fixture.tick(1, 1_200_000)
        assertEquals(1, fixture.dao.rows.size)
    }

    @Test fun seekJumpCannotCreditMoreThanElapsedTime() = runTest {
        val fixture = Fixture(this)
        fixture.start()
        fixture.engine.onPlaybackTick("song", 250_000, 300_000)
        runCurrent()
        assertTrue(fixture.dao.rows.isEmpty())
        advanceTimeBy(1_000)
        fixture.engine.onPlaybackTick("song", 250_000, 300_000)
        runCurrent()
        assertTrue(fixture.dao.rows.isEmpty())
        fixture.tick(149_000)
        assertEquals(1, fixture.dao.rows.size)
    }

    @Test fun negativeDeltasAndOtherTrackKeysDoNotCount() = runTest {
        val fixture = Fixture(this)
        fixture.start()
        advanceTimeBy(200_000)
        fixture.engine.onPlaybackTick("song", -10_000, 300_000)
        fixture.engine.onPlaybackTick("other", 200_000, 300_000)
        runCurrent()
        assertTrue(fixture.dao.rows.isEmpty())
    }

    @Test fun disabledOrLoggedOutPlaybackNeverQueues() = runTest {
        val fixture = Fixture(this)
        fixture.settings.value = LastFmSettings(scrobblingEnabled = false)
        fixture.start()
        fixture.tick(300_000)
        fixture.settings.value = LastFmSettings()
        fixture.account = null
        fixture.start()
        fixture.tick(300_000)
        assertTrue(fixture.dao.rows.isEmpty())
    }

    @Test fun repeatedPlayOfSameTrackCanScrobbleAgain() = runTest {
        val fixture = Fixture(this)
        fixture.start()
        fixture.tick(150_000)
        fixture.start()
        fixture.tick(150_000)
        assertEquals(2, fixture.dao.rows.size)
    }

    @Test fun onlineFlushUsesFiftyItemBatches() = runTest {
        val fixture = Fixture(this)
        repeat(123) { fixture.dao.insert(queuedTrack(it)) }
        fixture.network.value = LastFmNetworkState(true, true)
        fixture.engine.flushPendingScrobbles()
        assertEquals(listOf(50, 50, 23), fixture.api.batches.map { it.size })
        assertTrue(fixture.dao.rows.isEmpty())
    }

    @Test fun wifiOnlyKeepsMobileQueueUntilWifiReturns() = runTest {
        val fixture = Fixture(this)
        fixture.dao.insert(queuedTrack())
        fixture.settings.value = LastFmSettings(wifiOnly = true)
        fixture.network.value = LastFmNetworkState(true, false)
        fixture.engine.flushPendingScrobbles()
        assertTrue(fixture.api.batches.isEmpty())
        fixture.network.value = LastFmNetworkState(true, true)
        runCurrent()
        assertEquals(1, fixture.api.batches.size)
        assertTrue(fixture.dao.rows.isEmpty())
    }

    @Test fun flushIsSingleFlightAndNeverSubmitsSameRowsConcurrently() = runTest {
        val fixture = Fixture(this)
        fixture.dao.insert(queuedTrack())
        fixture.network.value = LastFmNetworkState(true, true)
        val entered = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        var active = 0
        var maximum = 0
        fixture.api.submit = { tracks -> active++; maximum = maxOf(maximum, active); entered.complete(Unit); release.await(); active--; LastFmBatchResult(tracks.map { it.id }) }
        val first = async { fixture.engine.flushPendingScrobbles() }
        val second = async { fixture.engine.flushPendingScrobbles() }
        entered.await()
        assertEquals(1, fixture.api.batches.size)
        release.complete(Unit)
        first.await(); second.await()
        assertEquals(1, maximum)
        assertEquals(1, fixture.api.batches.size)
    }

    @Test fun transientFailurePersistsAttemptAndHonorsBackoff() = runTest {
        val fixture = Fixture(this)
        fixture.dao.insert(queuedTrack())
        fixture.network.value = LastFmNetworkState(true, true)
        fixture.api.submit = { throw LastFmApiException(code = 11, isTransient = true) }
        fixture.engine.flushPendingScrobbles()
        assertEquals(1, fixture.dao.rows.single().attemptCount)
        fixture.engine.flushPendingScrobbles()
        assertEquals(1, fixture.api.batches.size)
        fixture.api.submit = { LastFmBatchResult(it.map { row -> row.id }) }
        advanceTimeBy(2_000)
        runCurrent()
        assertEquals(2, fixture.api.batches.size)
        assertTrue(fixture.dao.rows.isEmpty())
    }

    @Test fun authenticationErrorRetainsRowsWithoutBurningAttempts() = runTest {
        val fixture = Fixture(this)
        fixture.dao.insert(queuedTrack())
        fixture.network.value = LastFmNetworkState(true, true)
        fixture.api.submit = { throw lastFmError(9) }
        fixture.engine.flushPendingScrobbles()
        fixture.engine.flushPendingScrobbles()
        assertEquals(1, fixture.api.batches.size)
        assertEquals(0, fixture.dao.rows.single().attemptCount)
    }

    @Test fun missingAcknowledgementsRemainQueued() = runTest {
        val fixture = Fixture(this)
        val first = fixture.dao.insert(queuedTrack(1))
        fixture.dao.insert(queuedTrack(2))
        fixture.network.value = LastFmNetworkState(true, true)
        fixture.api.submit = { LastFmBatchResult(listOf(first)) }
        fixture.engine.flushPendingScrobbles()
        assertEquals(1, fixture.dao.rows.size)
        assertEquals(1, fixture.dao.rows.single().attemptCount)
    }

    @Test fun maxAttemptsPrunedWithoutSubmitting() = runTest {
        val fixture = Fixture(this)
        fixture.dao.insert(queuedTrack().copy(attemptCount = 8))
        fixture.network.value = LastFmNetworkState(true, true)
        fixture.engine.flushPendingScrobbles()
        assertTrue(fixture.api.batches.isEmpty())
        assertTrue(fixture.dao.rows.isEmpty())
    }

    @Test fun nowPlayingDebouncesRapidTrackChangesAndRespectsToggle() = runTest {
        val fixture = Fixture(this)
        fixture.network.value = LastFmNetworkState(true, true)
        fixture.start(key = "first")
        advanceTimeBy(500)
        fixture.start(key = "second")
        advanceTimeBy(750)
        runCurrent()
        assertEquals(1, fixture.api.nowPlayingCalls)
        fixture.settings.value = LastFmSettings(nowPlayingEnabled = false)
        fixture.start()
        advanceTimeBy(750)
        runCurrent()
        assertEquals(1, fixture.api.nowPlayingCalls)
    }

    @Test fun lovedChangesRespectToggleAndWifiPolicy() = runTest {
        val fixture = Fixture(this)
        fixture.network.value = LastFmNetworkState(true, true)
        fixture.engine.onTrackLovedChanged("Song", "Artist", true)
        runCurrent()
        fixture.engine.onTrackLovedChanged("Song", "Artist", false)
        runCurrent()
        fixture.settings.value = LastFmSettings(syncLovedTracks = false)
        fixture.engine.onTrackLovedChanged("Song", "Artist", true)
        runCurrent()
        fixture.settings.value = LastFmSettings(wifiOnly = true)
        fixture.network.value = LastFmNetworkState(true, false)
        fixture.engine.onTrackLovedChanged("Song", "Artist", true)
        runCurrent()
        assertEquals(listOf(true, false), fixture.api.loves)
    }

    @Test fun accountResetClearsQueueAndPendingPlayback() = runTest {
        val fixture = Fixture(this)
        fixture.dao.insert(queuedTrack())
        fixture.start()
        fixture.engine.resetAccount { fixture.account = null }
        fixture.tick(300_000)
        assertTrue(fixture.dao.rows.isEmpty())
        assertTrue(fixture.api.batches.isEmpty())
    }

    @Test fun retryDelayIsExponentialAndCapped() {
        assertEquals(2_000L, LastFmScrobbleEngine.retryDelayMs(1))
        assertEquals(4_000L, LastFmScrobbleEngine.retryDelayMs(2))
        assertEquals(900_000L, LastFmScrobbleEngine.retryDelayMs(100))
    }

    @Test fun reauthenticatingSameAccountPreservesOfflineQueue() = runTest {
        val fixture = Fixture(this)
        fixture.dao.insert(queuedTrack())
        fixture.engine.resetAccount(clearQueue = false) {
            fixture.account = LastFmAccess(LastFmApiCredentials("test-api-key", "test-secret"), LastFmSession("listener", "replacement-session"))
        }
        assertEquals(1, fixture.dao.rows.size)
        fixture.network.value = LastFmNetworkState(true, true)
        fixture.engine.flushPendingScrobbles()
        assertEquals(1, fixture.api.batches.size)
    }

    @Test fun accountChangeStopsFurtherBatchesAfterInflightRequest() = runTest {
        val fixture = Fixture(this)
        repeat(60) { fixture.dao.insert(queuedTrack(it)) }
        fixture.network.value = LastFmNetworkState(true, true)
        val entered = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        fixture.api.submit = { rows -> entered.complete(Unit); release.await(); LastFmBatchResult(rows.map { it.id }) }
        val flushing = async { fixture.engine.flushPendingScrobbles() }
        entered.await()
        val reset = async { fixture.engine.resetAccount { fixture.account = null } }
        runCurrent()
        release.complete(Unit)
        flushing.await(); reset.await()
        assertEquals(1, fixture.api.batches.size)
        assertTrue(fixture.dao.rows.isEmpty())
    }

    @Test fun cancellingFlushKeepsRowsWithoutRecordingAnAttempt() = runTest {
        val fixture = Fixture(this)
        fixture.dao.insert(queuedTrack())
        fixture.network.value = LastFmNetworkState(true, true)
        fixture.api.submit = { throw kotlinx.coroutines.CancellationException("cancelled") }
        try { fixture.engine.flushPendingScrobbles(); fail("Expected cancellation") }
        catch (_: kotlinx.coroutines.CancellationException) { }
        assertEquals(0, fixture.dao.rows.single().attemptCount)
        assertTrue(fixture.errors.isEmpty())
    }

    @Test fun disabledScrobblingNeverFlushesExistingQueue() = runTest {
        val fixture = Fixture(this)
        fixture.dao.insert(queuedTrack())
        fixture.network.value = LastFmNetworkState(true, true)
        fixture.settings.value = LastFmSettings(scrobblingEnabled = false)
        fixture.engine.flushPendingScrobbles()
        assertTrue(fixture.api.batches.isEmpty())
        assertEquals(1, fixture.dao.rows.size)
    }

    @Test fun rapidLovedTogglesSendOnlyLatestStateForThatTrack() = runTest {
        val fixture = Fixture(this)
        fixture.network.value = LastFmNetworkState(true, true)
        fixture.engine.onTrackLovedChanged("Song", "Artist", true)
        fixture.engine.onTrackLovedChanged("Song", "Artist", false)
        runCurrent()
        assertEquals(listOf(false), fixture.api.loves)
    }
}
