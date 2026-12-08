package com.codetrio.spatialflow.service

import com.codetrio.spatialflow.service.automix.AutoMixAnalysis
import com.codetrio.spatialflow.service.automix.AutoMixPlan
import com.codetrio.spatialflow.service.automix.AutoMixPlanner
import com.codetrio.spatialflow.service.automix.AutoMixStyle
import com.codetrio.spatialflow.service.automix.AutoMixTrackInfo
import com.codetrio.spatialflow.service.automix.CrossfadePolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.sqrt

class IntelligentCrossfadeTest {
    private val fallback = AutoMixPlan.fallback(6_000L, 60_000L, "no analysis")

    @Test fun ordinaryCrossfadeAndAutoMixUseDifferentIncomingGains() {
        val baseVolume = 0.8f
        val halfway = sqrt(0.5f) * baseVolume
        assertEquals(halfway, CrossfadePolicy.outgoingVolume(0.5f, baseVolume), 0.0001f)
        assertEquals(halfway, CrossfadePolicy.incomingVolume(0.5f, baseVolume, null), 0.0001f)
        for (plan in listOf(fallback, fallback.copy(style = AutoMixStyle.DJ_BLEND))) {
            assertEquals(0f, CrossfadePolicy.incomingVolume(0f, baseVolume, plan), 0f)
            assertEquals(0.4f, CrossfadePolicy.incomingVolume(0.5f, baseVolume, plan), 0.0001f)
            assertEquals(baseVolume, CrossfadePolicy.incomingVolume(1f, baseVolume, plan), 0.0001f)
        }
    }

    @Test fun defaultModeHonorsLegacyCustomDurationsAndExplicitChoices() {
        assertTrue(CrossfadePolicy.usesAutomaticDuration(null, false))
        assertFalse(CrossfadePolicy.usesAutomaticDuration(null, true))
        assertTrue(CrossfadePolicy.usesAutomaticDuration("auto", true))
        assertFalse(CrossfadePolicy.usesAutomaticDuration("custom", false))
    }

    @Test fun ordinaryEndWindowScalesForShortTracksAndDisabledPlayback() {
        assertEquals(4_000L, CrossfadePolicy.automaticWindowMs(4_000L, 200_000L))
        assertEquals(2_000L, CrossfadePolicy.automaticWindowMs(4_000L, 20_000L))
        assertEquals(1_000L, CrossfadePolicy.automaticWindowMs(4_000L, 7_000L))
        assertEquals(0L, CrossfadePolicy.automaticWindowMs(0L, 200_000L))
        assertEquals(0L, CrossfadePolicy.automaticWindowMs(4_000L, -1L))
    }

    @Test fun analyzedBeatmatchUsesUserRateAndOffTempoFallsBackToFilterRide() {
        val outgoing = AutoMixAnalysis.unusable(120_000L).copy(
            bpm = 120.0, beatIntervalMs = 500.0, beatConfidence = 0.8,
            finalFadeOnsetMs = 112_000L, mixInCandidatesMs = listOf(2_000L),
            energyCurve = listOf(0.8f), vocalActivity = listOf(0.1f),
        )
        val track = AutoMixTrackInfo("out", 120_000L, "First", "Artist", "")
        fun plan(incomingBpm: Double) = AutoMixPlanner.plan(
            outgoing, outgoing.copy(bpm = incomingBpm, beatIntervalMs = 60_000.0 / incomingBpm),
            track, track.copy(id = "in"), 0L, 6_000L, 2_500L, false,
        )
        val beatmatch = plan(123.0)
        assertEquals(AutoMixStyle.DJ_BLEND, beatmatch.style)
        assertTrue(beatmatch.incomingCueMs > 0L)
        assertTrue(beatmatch.bassSwap)
        assertEquals(1.5 * 120.0 / 123.0, CrossfadePolicy.incomingSpeed(1.5f, beatmatch).toDouble(), 0.0001)
        val ride = plan(145.0)
        assertEquals(AutoMixStyle.DJ_FILTER, ride.style)
        assertEquals(1.5f, CrossfadePolicy.incomingSpeed(1.5f, ride), 0f)
        assertEquals(1.5f, CrossfadePolicy.incomingSpeed(1.5f, null), 0f)
        assertEquals(8f, CrossfadePolicy.incomingSpeed(8f, fallback.copy(incomingPlaybackRate = 1.04)), 0f)
    }

    @Test fun filterSweepClosesOutgoingAndReopensIncomingBeforeHandoff() {
        val plan = fallback.copy(style = AutoMixStyle.DJ_FILTER, filterSweep = 1.0)
        val start = CrossfadePolicy.filterCutoffs(plan, 0f)
        assertEquals(20_000.0, start.outgoingLowPass, 0.001)
        assertEquals(7_000.0, start.incomingHighPass, 0.001)
        val midpoint = CrossfadePolicy.filterCutoffs(plan, 0.5f)
        assertTrue(midpoint.outgoingLowPass in 300.0..3_000.0)
        assertEquals(10.0, CrossfadePolicy.filterCutoffs(plan, 0.6f).incomingHighPass, 0.001)
        assertEquals(300.0, CrossfadePolicy.filterCutoffs(plan, 1f).outgoingLowPass, 0.001)
        assertEquals(CrossfadePolicy.FilterCutoffs(), CrossfadePolicy.filterCutoffs(fallback, 1f))
    }

    @Test fun beatMatchedBassHandoverUsesQuietBeatAndVocalClash() {
        val plan = fallback.copy(style = AutoMixStyle.DJ_BLEND, bassSwap = true, bassSwapFraction = 0.7, vocalOverlap = 1.0)
        assertEquals(950.0, CrossfadePolicy.filterCutoffs(plan, 0f).incomingHighPass, 0.001)
        val before = CrossfadePolicy.filterCutoffs(plan, 0.55f)
        assertEquals(10.0, before.outgoingHighPass, 0.001)
        assertEquals(200.0, before.incomingHighPass, 0.001)
        val swap = CrossfadePolicy.filterCutoffs(plan, 0.7f)
        assertEquals(swap.outgoingHighPass, swap.incomingHighPass, 0.001)
        val end = CrossfadePolicy.filterCutoffs(plan, 1f)
        assertEquals(1_100.0, end.outgoingLowPass, 0.001)
        assertEquals(200.0, end.outgoingHighPass, 0.001)
        assertEquals(10.0, end.incomingHighPass, 0.001)
        assertEquals(700.0, CrossfadePolicy.filterCutoffs(plan.copy(bassSwap = false), 0f).incomingHighPass, 0.001)
    }
}
