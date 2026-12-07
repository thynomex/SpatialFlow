package com.codetrio.spatialflow.service

import org.junit.Assert.*
import org.junit.Test

class PlaybackPolicyTest {
    @Test fun transientRecoveryHasABoundedBackoff() {
        val state = PlaybackRequestState()
        state.begin(true)
        assertEquals(1_000L, state.nextRecoveryDelayMs(true))
        assertEquals(2_000L, state.nextRecoveryDelayMs(true))
        assertEquals(4_000L, state.nextRecoveryDelayMs(true))
        assertNull(state.nextRecoveryDelayMs(true))
    }

    @Test fun pauseDuringRecoveryKeepsSelectionAndSuppressesAutomaticRetry() {
        val state = PlaybackRequestState()
        val request = state.begin(true)
        state.setPlaybackIntent(false)
        assertTrue(state.isCurrent(request))
        assertFalse(state.playWhenReady)
        assertNull(state.nextRecoveryDelayMs(true))
        state.setPlaybackIntent(true)
        assertEquals(1_000L, state.nextRecoveryDelayMs(true))
    }

    @Test fun skipInvalidatesOldWorkAndStartsANewRecoveryBudget() {
        val state = PlaybackRequestState()
        val oldRequest = state.begin(true)
        state.nextRecoveryDelayMs(true)
        val newRequest = state.begin(false)
        assertFalse(state.isCurrent(oldRequest))
        assertTrue(state.isCurrent(newRequest))
        state.setPlaybackIntent(true)
        assertEquals(1_000L, state.nextRecoveryDelayMs(true))
    }

    @Test fun permanentFailuresDoNotUseTheTransientRecoveryBudget() {
        val state = PlaybackRequestState()
        state.begin(true)
        assertNull(state.nextRecoveryDelayMs(false))
        assertEquals(1_000L, state.nextRecoveryDelayMs(true))
        state.resetRecoveryBudget()
        assertEquals(1_000L, state.nextRecoveryDelayMs(true))
    }

    @Test fun crossfadeRequiresReadyAudioAndEnoughBufferedForTheFade() {
        assertFalse(PlaybackPolicy.canCrossfade(false, 20_000, 5_000, 200_000))
        assertFalse(PlaybackPolicy.canCrossfade(true, 5_500, 5_000, 200_000))
        assertTrue(PlaybackPolicy.canCrossfade(true, 6_000, 5_000, 200_000))
        assertTrue(PlaybackPolicy.canCrossfade(true, 3_000, 5_000, 3_000))
        assertFalse(PlaybackPolicy.canCrossfade(true, 6_000, 0, 200_000))
    }

    @Test fun nextTrackDoesNotCompeteWithStarvedForegroundAudio() {
        assertFalse(PlaybackPolicy.mayPrepareNext(true, true, true, 2_000, 100_000))
        assertTrue(PlaybackPolicy.mayPrepareNext(true, true, true, 15_000, 100_000))
        assertTrue(PlaybackPolicy.mayPrepareNext(true, true, true, 3_000, 3_000))
        assertFalse(PlaybackPolicy.mayPrepareNext(false, true, false, 0, 100_000))
        assertFalse(PlaybackPolicy.mayPrepareNext(false, false, true, 0, 100_000))
        assertTrue(PlaybackPolicy.mayPrepareNext(false, true, true, 0, 100_000))
    }

    @Test fun delayedNextTrackCannotOverwriteANewerSelectionOrQueue() {
        assertTrue(PlaybackPolicy.isCurrentPreparation(1, 1, 2, 2, 10, 10, true))
        assertFalse(PlaybackPolicy.isCurrentPreparation(1, 2, 2, 2, 10, 10, true))
        assertFalse(PlaybackPolicy.isCurrentPreparation(1, 1, 2, 3, 10, 10, true))
        assertFalse(PlaybackPolicy.isCurrentPreparation(1, 1, 2, 2, 10, 11, true))
        assertFalse(PlaybackPolicy.isCurrentPreparation(1, 1, 2, 2, 10, 10, false))
    }
}
