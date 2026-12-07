package com.codetrio.spatialflow.service

import com.codetrio.spatialflow.util.PlayerHapticManager
import org.junit.Assert.*
import org.junit.Test

class HapticQolTest {
    @Test fun batteryAndBackgroundPreferencesGateMusicIndependently() {
        for (enabled in listOf(false, true)) for (batterySaver in listOf(false, true))
            for (powerSave in listOf(false, true)) for (pauseBackground in listOf(false, true))
                for (foreground in listOf(false, true)) {
                    assertEquals(enabled && !(batterySaver && powerSave) && !(pauseBackground && !foreground),
                        PlayerHapticManager.allowsHaptics(enabled, batterySaver, powerSave, pauseBackground, foreground))
                }
    }
    @Test fun punchAddsTwentyFivePercentAndClampsBassCurve() {
        val baseline = PlayerHapticManager.bassAmplitude(0.6f, false)
        assertEquals(baseline * 1.25f, PlayerHapticManager.bassAmplitude(0.6f, true), 0.000001f)
        assertEquals(1f, PlayerHapticManager.bassAmplitude(1f, true), 0f)
        assertEquals(0f, PlayerHapticManager.bassAmplitude(Float.NaN, true), 0f)
        assertEquals(0f, PlayerHapticManager.bassAmplitude(-1f, true), 0f)
    }
}
