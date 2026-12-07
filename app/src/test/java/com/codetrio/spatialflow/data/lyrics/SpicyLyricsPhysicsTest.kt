package com.codetrio.spatialflow.data.lyrics

import org.junit.Assert.*
import org.junit.Test

class SpicyLyricsPhysicsTest {
    @Test fun distanceBlurScalesBySpicyBlurMultiplierAndCaps() {
        assertEquals(0f, SpicyLyricsPhysics.distanceBlurDp(0), 0.001f)
        assertEquals(1.25f, SpicyLyricsPhysics.distanceBlurDp(1), 0.001f)
        assertEquals(2.50f, SpicyLyricsPhysics.distanceBlurDp(2), 0.001f)
        assertEquals(3.75f, SpicyLyricsPhysics.distanceBlurDp(3), 0.001f)
        assertEquals(5.00f, SpicyLyricsPhysics.distanceBlurDp(4), 0.001f)
        assertEquals(5.00f, SpicyLyricsPhysics.distanceBlurDp(12), 0.001f)
    }

    @Test fun lineScaleAndOpacityMatchMixedCss() {
        assertEquals(1.0f, SpicyLyricsPhysics.lineTargetScale(true), 0.001f)
        assertEquals(0.95f, SpicyLyricsPhysics.lineTargetScale(false), 0.001f)
        assertEquals(1.0f, SpicyLyricsPhysics.lineTargetAlpha(isActive = true, isPast = false, isBackground = false, fadePrevious = false), 0.001f)
        assertEquals(0.497f, SpicyLyricsPhysics.lineTargetAlpha(isActive = false, isPast = true, isBackground = false, fadePrevious = false), 0.001f)
        assertEquals(0.0f, SpicyLyricsPhysics.lineTargetAlpha(isActive = false, isPast = true, isBackground = false, fadePrevious = true), 0.001f)
        assertEquals(0.45f, SpicyLyricsPhysics.lineTargetAlpha(isActive = false, isPast = false, isBackground = false, fadePrevious = false), 0.001f)
    }

    @Test fun bloomSpringLiftStartsAtZeroAndSettlesNearMinus00588Em() {
        assertEquals(0f, SpicyLyricsPhysics.bloomLiftEm(0f), 0.0001f)
        val mid = SpicyLyricsPhysics.bloomLiftEm(300f)
        val settled = SpicyLyricsPhysics.bloomLiftEm(3000f)
        assertTrue("Expected upward (negative) lift at 300ms, got $mid", mid < -0.02f)
        assertEquals(-0.0588f, settled, 0.002f)
    }

    @Test fun heldWordsGetStrongerBloomGlowAndScaleThanShortWords() {
        val shortGlow = SpicyLyricsPhysics.bloomGlowAlpha(0.5f, 400f)
        val heldGlow = SpicyLyricsPhysics.bloomGlowAlpha(0.5f, 2000f)
        assertTrue("Held word glow ($heldGlow) should exceed short word ($shortGlow)", heldGlow > shortGlow * 2f)
        assertEquals(1.0f, SpicyLyricsPhysics.bloomWordScale(0.5f, 500f), 0.001f)
        assertTrue(SpicyLyricsPhysics.bloomWordScale(0.5f, 2000f) > 1.05f)
    }

    @Test fun springWordMotionPeaksAndSettles() {
        assertEquals(0.95f, SpicyLyricsPhysics.springWordScale(0f), 0.001f)
        assertEquals(1.04f, SpicyLyricsPhysics.springWordScale(0.7f), 0.005f)
        assertEquals(1.0f, SpicyLyricsPhysics.springWordScale(1.0f), 0.001f)
        assertTrue(SpicyLyricsPhysics.springWordYOffsetEm(0.9f) < -0.015f)
        assertEquals(0f, SpicyLyricsPhysics.springWordYOffsetEm(1.0f), 0.001f)
        assertTrue(SpicyLyricsPhysics.springWordGlowAlpha(0.35f) > 0.35f)
        assertEquals(0f, SpicyLyricsPhysics.springWordGlowAlpha(1.0f), 0.001f)
    }

    @Test fun interludeDotsAnimateSequentiallyAcrossThreeThirds() {
        // At 15%, dot 0 is active while dots 1 and 2 rest
        assertTrue(SpicyLyricsPhysics.interludeDotScale(0, 0.15f) > 0.85f)
        assertEquals(0.75f, SpicyLyricsPhysics.interludeDotScale(1, 0.15f), 0.001f)
        assertEquals(0.35f, SpicyLyricsPhysics.interludeDotOpacity(2, 0.15f), 0.001f)
        // At 50%, dot 0 is full, dot 1 is bouncing, dot 2 still rests
        assertEquals(1.0f, SpicyLyricsPhysics.interludeDotOpacity(0, 0.5f), 0.001f)
        assertTrue(SpicyLyricsPhysics.interludeDotYOffsetFraction(1, 0.5f) < -0.05f)
        assertEquals(0.35f, SpicyLyricsPhysics.interludeDotOpacity(2, 0.5f), 0.001f)
        // At 100%, all three dots are settled at scale 1.0 & opacity 1.0
        for (i in 0..2) {
            assertEquals(1.0f, SpicyLyricsPhysics.interludeDotScale(i, 1.0f), 0.001f)
            assertEquals(1.0f, SpicyLyricsPhysics.interludeDotOpacity(i, 1.0f), 0.001f)
        }
    }

    @Test fun fixedFeatherOverridesPerWordFeatherForBloomMode() {
        val sweep = KaraokeSweep(listOf(LyricWord("Hi", 1000, 500, 0..1)), 2, 0, fixedFeatherPx = 32f) { index ->
            KaraokeSweep.Glyph(index * 10f, index * 10f + 10f, 0f, 20f, 0, false)
        }
        assertEquals(32f, sweep.spans.single().feather, 0.001f)
    }
}
