package com.codetrio.spatialflow.audio.dolby

import android.content.Context
import android.content.Intent
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.media.Spatializer
import android.media.audiofx.AudioEffect
import android.os.Build
import android.os.Handler
import android.os.Looper
import androidx.annotation.RequiresApi
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.util.UnstableApi
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@androidx.annotation.OptIn(UnstableApi::class)
internal class SpatialAudioRouting(private val context: Context, private val scope: CoroutineScope) {
    companion object {
        private val latest = MutableStateFlow(DolbyAtmosDiagnostics())
        val diagnostics = latest.asStateFlow()
    }

    private val audio = context.getSystemService(AudioManager::class.java)
    private var detachSpatialListener: (() -> Unit)? = null
    private var inspection: Job? = null
    private var enabled = true
    private var bypass = false
    private var sessionId = C.AUDIO_SESSION_ID_UNSET
    private var announced = C.AUDIO_SESSION_ID_UNSET
    private var track: Format? = null
    private var closed = false
    private val devices = object : AudioDeviceCallback() {
        override fun onAudioDevicesAdded(addedDevices: Array<out AudioDeviceInfo>) = refresh()
        override fun onAudioDevicesRemoved(removedDevices: Array<out AudioDeviceInfo>) = refresh()
    }

    fun start() {
        audio?.registerAudioDeviceCallback(devices, Handler(Looper.getMainLooper()))
        if (Build.VERSION.SDK_INT >= 32 && audio != null) {
            detachSpatialListener = runCatching { listen(audio.spatializer) }.getOrNull()
        }
        refresh()
    }

    @RequiresApi(32)
    private fun listen(spatializer: Spatializer): () -> Unit {
        val listener = object : Spatializer.OnSpatializerStateChangedListener {
            override fun onSpatializerAvailableChanged(spatializer: Spatializer, available: Boolean) = refresh()
            override fun onSpatializerEnabledChanged(spatializer: Spatializer, enabled: Boolean) = refresh()
        }
        spatializer.addOnSpatializerStateChangedListener(context.mainExecutor, listener)
        return { spatializer.removeOnSpatializerStateChangedListener(listener) }
    }

    fun update(allowed: Boolean, bitPerfect: Boolean, currentSession: Int, format: Format?) {
        if (allowed == enabled && bitPerfect == bypass && currentSession == sessionId && track == format) return
        enabled = allowed
        bypass = bitPerfect
        sessionId = currentSession
        track = format
        refresh()
    }

    private fun refresh() {
        if (closed) return
        inspection?.cancel()
        val requested = enabled && !bypass
        val format = track
        inspection = scope.launch {
            val capabilities = withContext(Dispatchers.Default) { DolbyAtmosDetector.evaluate(context, requested) }
            val mime = format?.sampleMimeType.orEmpty()
            val mode = capabilities.modeForTrack(requested, mime, format?.codecs)
            latest.value = capabilities.copy(currentMode = mode, activeMimeType = mime,
                channelCount = format?.channelCount?.takeIf { it > 0 } ?: 0)
            announce(if (requested) sessionId else C.AUDIO_SESSION_ID_UNSET)
        }
    }

    private fun announce(session: Int) {
        if (announced == session) return
        fun event(action: String, id: Int) {
            if (id == C.AUDIO_SESSION_ID_UNSET) return
            try {
                context.sendBroadcast(Intent(action).putExtra(AudioEffect.EXTRA_AUDIO_SESSION, id)
                    .putExtra(AudioEffect.EXTRA_PACKAGE_NAME, context.packageName)
                    .putExtra(AudioEffect.EXTRA_CONTENT_TYPE, AudioEffect.CONTENT_TYPE_MUSIC))
            } catch (_: SecurityException) { /* Some audio-effect control panels restrict session broadcasts. */ }
        }
        event(AudioEffect.ACTION_CLOSE_AUDIO_EFFECT_CONTROL_SESSION, announced)
        announced = session
        event(AudioEffect.ACTION_OPEN_AUDIO_EFFECT_CONTROL_SESSION, announced)
    }

    fun close() {
        closed = true
        inspection?.cancel()
        audio?.unregisterAudioDeviceCallback(devices)
        detachSpatialListener?.invoke()
        detachSpatialListener = null
        announce(C.AUDIO_SESSION_ID_UNSET)
        latest.value = DolbyAtmosDiagnostics()
    }
}
