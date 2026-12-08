package com.codetrio.spatialflow.service.dac

import android.media.AudioAttributes
import android.media.AudioDeviceInfo
import android.media.AudioFormat
import android.media.AudioTrack
import androidx.annotation.RequiresApi
import java.nio.ByteBuffer

/** The HAL mixer path must submit the exact decoder bytes. Media3's normal integer chain can convert them to 16-bit. */
internal class BitPerfectTrack private constructor(
    private val track: AudioTrack,
    private val frameBytes: Int
) {
    private var framesWritten = 0L
    private var headWrap = 0L
    private var previousHead = 0L

    val rendered: Long get() {
        val head = track.playbackHeadPosition.toLong() and 0xffffffffL
        if (head < previousHead) headWrap += 1L shl 32
        previousHead = head
        return (headWrap + head).coerceAtMost(framesWritten)
    }
    val drained: Boolean get() = rendered >= framesWritten

    fun write(buffer: ByteBuffer): Int {
        val bytes = track.write(buffer, buffer.remaining(), AudioTrack.WRITE_NON_BLOCKING)
        if (bytes > 0) framesWritten += bytes / frameBytes
        return bytes
    }

    fun play() = track.play()
    fun pause() = track.pause()
    fun flush(resume: Boolean) {
        pause()
        track.flush()
        framesWritten = 0
        previousHead = 0
        headWrap = 0
        if (resume) play()
    }
    fun close() = track.release()

    companion object {
        @RequiresApi(34)
        fun open(format: AudioFormat, device: AudioDeviceInfo, frameBytes: Int): BitPerfectTrack? {
            val minimum = AudioTrack.getMinBufferSize(format.sampleRate, format.channelMask, format.encoding)
            if (minimum <= 0 || frameBytes <= 0) return null
            val track = AudioTrack.Builder().setAudioFormat(format).setTransferMode(AudioTrack.MODE_STREAM)
                .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                    .setSpatializationBehavior(AudioAttributes.SPATIALIZATION_BEHAVIOR_NEVER).build())
                .setBufferSizeInBytes(((minimum * 2 + frameBytes - 1) / frameBytes) * frameBytes).build()
            try {
                if (track.state == AudioTrack.STATE_INITIALIZED && track.setPreferredDevice(device) &&
                    track.sampleRate == format.sampleRate && track.format.encoding == format.encoding &&
                    track.channelCount == format.channelCount) return BitPerfectTrack(track, frameBytes)
            } catch (error: Exception) {
                track.release()
                throw error
            }
            track.release()
            return null
        }
    }
}
