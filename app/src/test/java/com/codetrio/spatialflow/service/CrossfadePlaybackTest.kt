package com.codetrio.spatialflow.service

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class CrossfadePlaybackTest {
    private class Decks(private val scope: TestScope) {
        private val now get() = scope.testScheduler.currentTime
        var outgoing = FadeDeckState(true, true, false, false, 0L, 180_000L, 20_000L)
        var incoming = outgoing.copy()
        var outgoingPosition: () -> Long = { now }
        var incomingPosition: (Long) -> Long = { it }
        var startedMutedAt: Long? = null
            private set
        val progress = mutableListOf<Float>()

        fun start(durationMs: Long = 1_000L, intelligent: Boolean = false, manual: Boolean = true) = scope.async {
            playCrossfade(
                requestedMs = durationMs,
                intelligent = intelligent,
                manual = { manual },
                outgoing = { outgoing.copy(positionMs = outgoingPosition()) },
                incoming = {
                    val start = startedMutedAt
                    val position = if (start == null) 0L else incomingPosition(now - start)
                    val ended = incoming.ended || (incoming.durationMs > 0L && position >= incoming.durationMs)
                    incoming.copy(
                        ready = incoming.ready && !ended,
                        playing = incoming.playing && start != null && !ended,
                        ended = ended,
                        positionMs = position,
                    )
                },
                startMuted = {
                    check(startedMutedAt == null)
                    startedMutedAt = now
                },
                applyProgress = { progress.add(it) },
                nowMs = { now },
            )
        }
    }

    @Test fun manualStreamKeepsOutgoingGainUntilReadyAndAdvancing() = runTest {
        val decks = Decks(this)
        decks.incoming = decks.incoming.copy(ready = false, durationMs = -1L, bufferedMs = 0L)
        decks.incomingPosition = { 0L }
        val transition = decks.start(durationMs = 4_000L)
        advanceTimeBy(3_000L)
        assertNull(decks.startedMutedAt)
        assertTrue(decks.progress.isEmpty())

        decks.incoming = decks.incoming.copy(ready = true, bufferedMs = 9_000L)
        advanceTimeBy(800L)
        assertNotNull(decks.startedMutedAt)
        assertTrue(decks.progress.isEmpty())

        decks.incomingPosition = { it }
        advanceTimeBy(200L)
        assertTrue(decks.progress.any { it > 0f && it < 1f })
        assertTrue(transition.await())
        assertEquals(1f, decks.progress.last(), 0f)
    }

    @Test fun preparedLocalSkipOverlapsBothPlayersBeforePromotion() = runTest {
        val decks = Decks(this)
        val transition = decks.start()
        runCurrent()
        assertEquals(0L, decks.startedMutedAt)
        assertTrue(decks.progress.isEmpty())

        advanceTimeBy(600L)
        assertFalse(transition.isCompleted)
        assertTrue(decks.progress.any { it in 0.4f..0.6f })
        assertTrue(transition.await())
        assertTrue(decks.progress.zipWithNext().all { (before, after) -> before <= after })
        assertEquals(1, decks.progress.count { it == 1f })
    }

    @Test fun fadeFitsTheRemainingAudioOfAShortIncomingClip() = runTest {
        val decks = Decks(this)
        decks.incoming = decks.incoming.copy(durationMs = 900L, bufferedMs = 750L)
        val transition = decks.start(durationMs = 4_000L)
        advanceTimeBy(400L)
        assertTrue(decks.progress.any { it > 0f && it < 1f })
        assertTrue(transition.await())
        assertEquals(1f, decks.progress.last(), 0f)
        val remainingMs = decks.incoming.durationMs - testScheduler.currentTime
        assertTrue(remainingMs in 100L..150L)
    }

    @Test fun aManualSkipWithALimitedReserveShortensTheFadeAfterWaiting() = runTest {
        val manual = Decks(this)
        manual.incoming = manual.incoming.copy(durationMs = -1L, bufferedMs = 2_000L)
        val transition = manual.start(durationMs = 4_000L)
        advanceTimeBy(4_999L)
        assertNull(manual.startedMutedAt)
        assertTrue(transition.await())
        assertEquals(5_000L, manual.startedMutedAt)
        assertTrue(testScheduler.currentTime in 6_000L..6_200L)

        val automatic = Decks(this)
        automatic.incoming = manual.incoming
        assertFalse(automatic.start(durationMs = 4_000L, manual = false).await())
        assertNull(automatic.startedMutedAt)
        assertTrue(automatic.progress.isEmpty())
    }

    @Test fun stalledOrFailedStandbyNeverAttenuatesTheOutgoingTrack() = runTest {
        val stalled = Decks(this)
        stalled.incomingPosition = { 0L }
        assertFalse(stalled.start().await())
        assertNotNull(stalled.startedMutedAt)
        assertTrue(stalled.progress.isEmpty())

        val failed = Decks(this)
        val transition = failed.start()
        runCurrent()
        failed.incoming = failed.incoming.copy(failed = true)
        assertFalse(transition.await())
        assertTrue(failed.progress.isEmpty())
    }

    @Test fun rebufferAndDecoderErrorDuringOverlapAbortWithoutPromoting() = runTest {
        for (decoderError in listOf(false, true)) {
            val decks = Decks(this)
            val transition = decks.start()
            advanceTimeBy(400L)
            assertTrue(decks.progress.last() > 0f)
            val lastProgress = decks.progress.toList()

            decks.incoming = if (decoderError) decks.incoming.copy(failed = true)
                else decks.incoming.copy(ready = false, playing = false)
            assertFalse(transition.await())
            assertEquals(lastProgress, decks.progress)
            assertTrue(decks.progress.last() < 1f)
        }
    }

    @Test fun aFrozenIncomingClockDuringOverlapStopsFurtherAttenuation() = runTest {
        val decks = Decks(this)
        decks.incomingPosition = { elapsed -> elapsed.coerceAtMost(320L) }
        val transition = decks.start(durationMs = 1_000L)
        advanceTimeBy(600L)
        val partiallyMixed = decks.progress.toList()
        assertTrue(partiallyMixed.last() in 0.1f..0.4f)
        assertFalse(transition.await())
        assertEquals(partiallyMixed, decks.progress)
    }

    @Test fun rapidSkipsCancelWaitingAndMixingCandidatesBeforeTheLastPromotes() = runTest {
        val waiting = Decks(this)
        waiting.incoming = waiting.incoming.copy(ready = false)
        val first = waiting.start()
        advanceTimeBy(150L)
        first.cancelAndJoin()

        val mixing = Decks(this)
        val second = mixing.start()
        advanceTimeBy(400L)
        assertTrue(mixing.progress.last() in 0.1f..0.5f)
        second.cancelAndJoin()
        val cancelledProgress = mixing.progress.toList()

        val finalChoice = Decks(this)
        assertTrue(finalChoice.start().await())
        assertNull(waiting.startedMutedAt)
        assertTrue(waiting.progress.isEmpty())
        assertEquals(cancelledProgress, mixing.progress)
        assertEquals(1f, finalChoice.progress.last(), 0f)
    }

    @Test fun outgoingEndsWhileWaitingAndIncomingTakesOverOnlyAfterAdvancing() = runTest {
        val decks = Decks(this)
        decks.incoming = decks.incoming.copy(ready = false)
        decks.incomingPosition = { 0L }
        val transition = decks.start()
        advanceTimeBy(100L)
        decks.outgoing = decks.outgoing.copy(playing = false, ended = true)
        advanceTimeBy(300L)
        assertFalse(transition.isCompleted)
        assertNull(decks.startedMutedAt)

        decks.incoming = decks.incoming.copy(ready = true)
        advanceTimeBy(200L)
        assertNotNull(decks.startedMutedAt)
        assertTrue(decks.progress.isEmpty())
        decks.incomingPosition = { it }
        assertTrue(transition.await())
        assertEquals(listOf(1f), decks.progress)
    }

    @Test fun intelligentFadeFollowsOutgoingMediaPosition() = runTest {
        val decks = Decks(this)
        var positionMs = 12_000L
        decks.outgoingPosition = { positionMs }
        val transition = decks.start(intelligent = true)
        advanceTimeBy(1_500L)
        assertFalse(transition.isCompleted)
        assertTrue(decks.progress.all { it == 0f })

        positionMs += 400L
        advanceTimeBy(100L)
        assertEquals(0.4f, decks.progress.last(), 0.0001f)
        positionMs += 600L
        assertTrue(transition.await())
        assertEquals(1f, decks.progress.last(), 0f)
    }

    @Test fun intelligentFadePromotesAdvancingIncomingAfterOutgoingStallsForTwoSeconds() = runTest {
        val decks = Decks(this)
        decks.outgoingPosition = { 12_000L }
        val transition = decks.start(durationMs = 4_000L, intelligent = true)
        advanceTimeBy(2_000L)
        assertFalse(transition.isCompleted)
        assertTrue(decks.progress.all { it == 0f })

        assertTrue(transition.await())
        assertTrue(testScheduler.currentTime in 2_080L..2_120L)
        assertEquals(1f, decks.progress.last(), 0f)
    }

    @Test fun automaticIntelligentFadeHoldsTheMutedTailForAtMostTwoSeconds() = runTest {
        val decks = Decks(this)
        val transition = decks.start(intelligent = true, manual = false)
        advanceTimeBy(1_150L)
        assertEquals(1f, decks.progress.last(), 0f)
        assertFalse(transition.isCompleted)
        advanceTimeBy(1_800L)
        assertFalse(transition.isCompleted)
        assertTrue(transition.await())
        assertTrue(testScheduler.currentTime in 3_080L..3_160L)
        assertEquals(1, decks.progress.count { it == 1f })
    }
}
