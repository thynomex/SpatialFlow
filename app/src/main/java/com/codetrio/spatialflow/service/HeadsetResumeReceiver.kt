package com.codetrio.spatialflow.service

import android.bluetooth.BluetoothA2dp
import android.bluetooth.BluetoothProfile
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.SystemClock

class HeadsetResumeReceiver(
    private val enabled: () -> Boolean,
    private val loadedAndPaused: () -> Boolean,
    private val resume: () -> Unit,
    private val clock: () -> Long = { SystemClock.elapsedRealtime() }
) : BroadcastReceiver() {
    private var lastResumeMs = Long.MIN_VALUE

    override fun onReceive(context: Context?, intent: Intent?) {
        if (intent == null || isInitialStickyBroadcast) return
        try {
            val connected = isConnectionEvent(intent.action,
                if (intent.action == Intent.ACTION_HEADSET_PLUG) intent.getIntExtra("state", -1)
                else intent.getIntExtra(BluetoothProfile.EXTRA_STATE, -1))
            val now = clock()
            if (shouldResume(connected, enabled(), loadedAndPaused(), now, lastResumeMs)) {
                lastResumeMs = now
                resume()
            }
        } catch (_: SecurityException) { /* Bluetooth permissions can change while registered. */ }
    }

    companion object {
        fun isConnectionEvent(action: String?, state: Int): Boolean =
            (action == Intent.ACTION_HEADSET_PLUG && state == 1) ||
                (action == BluetoothA2dp.ACTION_CONNECTION_STATE_CHANGED && state == BluetoothProfile.STATE_CONNECTED)

        fun shouldResume(connected: Boolean, enabled: Boolean, loadedAndPaused: Boolean, nowMs: Long, lastResumeMs: Long): Boolean =
            connected && enabled && loadedAndPaused &&
                (lastResumeMs == Long.MIN_VALUE || (nowMs >= lastResumeMs && nowMs - lastResumeMs >= 500L))
    }
}
