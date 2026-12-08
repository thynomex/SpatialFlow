package com.codetrio.spatialflow.service

import com.codetrio.spatialflow.service.automix.AutoMixPlanner
import com.codetrio.spatialflow.service.automix.AutoMixStyle
import com.codetrio.spatialflow.service.automix.AutoMixTrackInfo
import com.codetrio.spatialflow.service.automix.CrossfadePolicy
import org.junit.Assert.*
import org.junit.Test

class AutoMixPlannerTest {
    private val current = AutoMixTrackInfo("1", 120_000, "First", "Artist", "Album")
    private val next = current.copy(id = "2", title = "Second")

    @Test fun preservesAlbumSequenceAndFallsBackWithoutAnalysis() {
        val gapless = AutoMixPlanner.plan(null, null, current, next, 0, 6_000, 2_500, true)
        assertEquals(AutoMixStyle.GAPLESS, gapless.style)
        assertEquals(0L, gapless.fadeMs)
        val fade = AutoMixPlanner.plan(null, null, current, next, 0, 6_000, 2_500, false)
        assertEquals(AutoMixStyle.EQUAL_POWER, fade.style)
        assertEquals(6_000L, fade.fadeMs)
        assertFalse(fade.markerVisible)
        val midOut = CrossfadePolicy.outgoingGain(.5f)
        val midIn = CrossfadePolicy.incomingGain(.5f)
        assertEquals(1f, midOut * midOut + midIn * midIn, .0001f)
    }
}
