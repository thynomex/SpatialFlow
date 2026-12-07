package com.codetrio.spatialflow.ui.player

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PlayerVisibilityTest {
    @Test fun collapsedAndExpandedPlayersStopHiddenLayers() {
        assertFalse(isFullPlayerLayerVisible(0f))
        assertFalse(isFullPlayerLayerVisible(0.01f))
        assertTrue(isFullPlayerLayerVisible(0.011f))
        assertTrue(isMiniPlayerLayerVisible(0.989f))
        assertFalse(isMiniPlayerLayerVisible(0.99f))
        assertFalse(isMiniPlayerLayerVisible(1.03f))
        assertTrue(isMiniPlayerLayerVisible(-0.03f))
    }

    @Test fun queueStaysComposedThroughItsExitAndStartsImmediatelyOnOpen() {
        assertTrue(isQueueLayerVisible(true, 900f, 900f))
        assertTrue(isQueueLayerVisible(false, 850f, 900f))
        assertFalse(isQueueLayerVisible(false, 900f, 900f))
        assertFalse(isQueueLayerVisible(false, 910f, 900f))
    }
}
