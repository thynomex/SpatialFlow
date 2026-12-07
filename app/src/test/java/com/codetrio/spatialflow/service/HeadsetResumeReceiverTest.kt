package com.codetrio.spatialflow.service

import android.bluetooth.BluetoothA2dp
import android.bluetooth.BluetoothProfile
import android.content.Intent
import org.junit.Assert.*
import org.junit.Test

class HeadsetResumeReceiverTest {
    @Test fun onlyWiredPlugAndA2dpConnectedEventsQualify() {
        assertTrue(HeadsetResumeReceiver.isConnectionEvent(Intent.ACTION_HEADSET_PLUG, 1))
        assertTrue(HeadsetResumeReceiver.isConnectionEvent(BluetoothA2dp.ACTION_CONNECTION_STATE_CHANGED, BluetoothProfile.STATE_CONNECTED))
        assertFalse(HeadsetResumeReceiver.isConnectionEvent(Intent.ACTION_HEADSET_PLUG, 0))
        assertFalse(HeadsetResumeReceiver.isConnectionEvent(BluetoothA2dp.ACTION_CONNECTION_STATE_CHANGED, BluetoothProfile.STATE_CONNECTING))
        assertFalse(HeadsetResumeReceiver.isConnectionEvent("spoof", 1))
        assertFalse(HeadsetResumeReceiver.isConnectionEvent(null, 1))
    }
    @Test fun preferenceTrackPauseAndDebounceMustAllAllowResume() {
        for (connected in listOf(false, true)) for (enabled in listOf(false, true)) for (paused in listOf(false, true)) {
            assertEquals(connected && enabled && paused, HeadsetResumeReceiver.shouldResume(connected, enabled, paused, 1000, Long.MIN_VALUE))
        }
        assertFalse(HeadsetResumeReceiver.shouldResume(true, true, true, 1499, 1000))
        assertTrue(HeadsetResumeReceiver.shouldResume(true, true, true, 1500, 1000))
        assertFalse(HeadsetResumeReceiver.shouldResume(true, true, true, 900, 1000))
    }
}
