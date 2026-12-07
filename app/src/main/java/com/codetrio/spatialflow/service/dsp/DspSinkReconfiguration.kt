package com.codetrio.spatialflow.service.dsp

import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.PlayerMessage
import androidx.media3.exoplayer.audio.AudioSink

@androidx.annotation.OptIn(UnstableApi::class)
internal class DspSinkReconfiguration : PlayerMessage.Target {
    @Volatile private var sink: AudioSink? = null

    fun bind(sink: AudioSink) { this.sink = sink }

    fun request(player: ExoPlayer) { player.createMessage(this).send() }

    override fun handleMessage(messageType: Int, payload: Any?) {
        val current = sink ?: return
        current.setSkipSilenceEnabled(current.skipSilenceEnabled)
    }
}
