package com.codetrio.spatialflow.service

import com.codetrio.spatialflow.service.dsp.MemoryPreferences
import org.junit.Assert.*
import org.junit.Test

class PlaybackQolPreferencesTest {
    @Test fun defaultsMatchSettingsContract() {
        val p = PlaybackQolPreferences(MemoryPreferences().api)
        assertFalse(p.skipSilenceEnabled); assertTrue(p.autoplayEnabled)
        assertFalse(p.resumeOnConnect); assertFalse(p.offlineOnlyMode)
        assertFalse(p.autoDownloadFavorites); assertFalse(p.wifiOnlyDownload)
        assertFalse(p.forceOpus); assertTrue(p.hapticBatterySaver)
        assertTrue(p.hapticPauseBackground); assertFalse(p.hapticPunchBoost)
        assertEquals("High", p.downloadAudioQuality)
    }
    @Test fun allKeysRoundTripAndMalformedValuesRecover() {
        val memory = MemoryPreferences()
        val p = PlaybackQolPreferences(memory.api)
        p.skipSilenceEnabled = true; p.autoplayEnabled = false; p.resumeOnConnect = true
        p.offlineOnlyMode = true; p.autoDownloadFavorites = true; p.wifiOnlyDownload = true
        p.forceOpus = true; p.hapticBatterySaver = false; p.hapticPauseBackground = false; p.hapticPunchBoost = true
        val loaded = PlaybackQolPreferences(memory.api)
        assertTrue(loaded.skipSilenceEnabled); assertFalse(loaded.autoplayEnabled); assertTrue(loaded.resumeOnConnect)
        assertTrue(loaded.offlineOnlyMode); assertTrue(loaded.autoDownloadFavorites); assertTrue(loaded.wifiOnlyDownload)
        assertTrue(loaded.forceOpus); assertFalse(loaded.hapticBatterySaver); assertFalse(loaded.hapticPauseBackground); assertTrue(loaded.hapticPunchBoost)
        for (quality in listOf("High", "Medium", "Low")) { p.downloadAudioQuality = quality; assertEquals(quality, loaded.downloadAudioQuality) }
        p.downloadAudioQuality = "broken"; assertEquals("High", loaded.downloadAudioQuality)
        memory.values["skip_silence_enabled"] = "bad"; assertFalse(loaded.skipSilenceEnabled)
        memory.values["download_audio_quality"] = 4f; assertEquals("High", loaded.downloadAudioQuality)
        assertEquals(11, memory.values.size)
    }
}
