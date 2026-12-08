package com.codetrio.spatialflow.service

import com.codetrio.spatialflow.audio.dolby.AtmosPlaybackMode
import com.codetrio.spatialflow.audio.dolby.DolbyAtmosCapability
import com.codetrio.spatialflow.audio.dolby.DolbyAtmosDiagnostics
import org.junit.Assert.assertEquals
import org.junit.Test

class SpatialAudioRoutingTest {
    @Test fun spatialLabelReflectsSourceAndOutputCapability() {
        val ready = DolbyAtmosDiagnostics(capability = DolbyAtmosCapability.FULLY_SUPPORTED)
        assertEquals(AtmosPlaybackMode.ACTIVE_ATMOS, ready.modeForTrack(true, "audio/eac3-joc", null))
        assertEquals(AtmosPlaybackMode.NOT_ATMOS, ready.modeForTrack(true, "audio/eac3", "ec-3"))
        assertEquals(AtmosPlaybackMode.DISABLED, ready.modeForTrack(false, "audio/eac3-joc", null))
        assertEquals(AtmosPlaybackMode.STEREO_FALLBACK, DolbyAtmosDiagnostics().modeForTrack(true, "audio/eac3", "ec+3-joc"))
    }
}
