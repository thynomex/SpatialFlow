package com.codetrio.spatialflow.service.dac

import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.audio.AudioSink
import java.nio.ByteBuffer
import kotlin.math.abs

/** Routes only unmodified interleaved PCM to Oboe. The normal Media3 sink owns speed, DSP and silence skipping. */
@androidx.annotation.OptIn(UnstableApi::class)
internal class OboeAudioSink(
    private val fallback: AudioSink,
    private val activePlayer: () -> Boolean
) : AudioSink by fallback {
    private var native = false
    private var hal: BitPerfectTrack? = null
    private var playing = false
    private var current: Format? = null
    private var bufferSize = 0
    private var channels: IntArray? = null
    private var deviceId = -1
    private var firstUs = C.TIME_UNSET
    private var startFrame = 0L
    private var submittedFrames = 0L
    private var frameBytes = 1
    private var scratch = ByteArray(0)
    @Volatile private var disconnected = false

    private fun depth(format: Format): Int = when (format.pcmEncoding) {
        C.ENCODING_PCM_16BIT -> 16
        C.ENCODING_PCM_24BIT -> 24
        C.ENCODING_PCM_32BIT -> 32
        C.ENCODING_PCM_FLOAT -> -32
        else -> 0
    }

    private fun accepts(format: Format) = activePlayer() && UsbDacManager.nativeRequested &&
        format.sampleMimeType == MimeTypes.AUDIO_RAW && depth(format) != 0 && NativeOboeEngine.isAvailable

    private fun acceptsDirect(format: Format) = accepts(format) || activePlayer() && UsbDacManager.bypass &&
        android.os.Build.VERSION.SDK_INT >= 34 && format.sampleMimeType == MimeTypes.AUDIO_RAW && depth(format) != 0
    override fun supportsFormat(format: Format) = acceptsDirect(format) || fallback.supportsFormat(format)
    override fun getFormatSupport(format: Format) =
        if (acceptsDirect(format)) AudioSink.SINK_FORMAT_SUPPORTED_DIRECTLY else fallback.getFormatSupport(format)

    override fun configure(inputFormat: Format, specifiedBufferSize: Int, outputChannels: IntArray?) {
        bufferSize = specifiedBufferSize
        channels = outputChannels
        val previous = current
        current = inputFormat
        hal?.close()
        hal = null
        val device = UsbDacManager.device
        if (activePlayer()) UsbDacManager.decoded(inputFormat)
        if (device != null && accepts(inputFormat) && inputFormat.sampleRate > 0 && inputFormat.channelCount > 0 &&
            (outputChannels == null || outputChannels.size == inputFormat.channelCount &&
                outputChannels.indices.all { outputChannels[it] == it })) {
            if (native && !disconnected && previous == inputFormat && deviceId == device.id) return
            closeNative()
            if (NativeOboeEngine.openStream(device.id, inputFormat.sampleRate, inputFormat.channelCount, depth(inputFormat))) {
                if (NativeOboeEngine.isExclusive && NativeOboeEngine.actualSampleRate == inputFormat.sampleRate &&
                    NativeOboeEngine.channelCount == inputFormat.channelCount && NativeOboeEngine.bitDepth == depth(inputFormat)) {
                    native = true
                    deviceId = device.id
                    frameBytes = inputFormat.channelCount * (abs(depth(inputFormat)) / 8)
                    disconnected = false
                    NativeOboeEngine.onStreamDisconnected = { disconnected = true }
                    resetPosition()
                    UsbDacManager.clearMixer()
                    UsbDacManager.output("${NativeOboeEngine.audioApi} exclusive · ${NativeOboeEngine.actualSampleRate} Hz · ${abs(depth(inputFormat))}-bit")
                    if (playing && !NativeOboeEngine.start()) disconnected = true
                    return
                }
                NativeOboeEngine.close()
            }
        }
        closeNative()
        configureFallback(inputFormat)
    }

    private fun configureFallback(format: Format) {
        if (activePlayer()) {
            val device = UsbDacManager.device
            val channelMap = channels
            if (device != null && depth(format) != 0 && android.os.Build.VERSION.SDK_INT >= 34 &&
                (channelMap == null || channelMap.size == format.channelCount && channelMap.indices.all { channelMap[it] == it })) {
                val matching = UsbDacManager.applyMixer(format)
                if (matching != null) {
                    frameBytes = format.channelCount * (abs(depth(format)) / 8)
                    hal = runCatching { BitPerfectTrack.open(matching, device, frameBytes) }.getOrNull()
                    if (hal != null) {
                        resetPosition()
                        UsbDacManager.output("Android bit-perfect mixer · ${format.sampleRate} Hz · ${abs(depth(format))}-bit")
                        if (playing) hal?.play()
                        return
                    }
                }
            }
            UsbDacManager.clearMixer()
            UsbDacManager.output("Android system mixer")
        }
        fallback.configure(format, bufferSize, channels)
        if (playing) fallback.play()
    }

    override fun handleBuffer(buffer: ByteBuffer, presentationTimeUs: Long, encodedAccessUnitCount: Int): Boolean {
        if (native && disconnected) {
            closeNative()
            configureFallback(checkNotNull(current))
        }
        val directTrack = hal
        if (directTrack != null) {
            if (firstUs == C.TIME_UNSET) firstUs = presentationTimeUs
            if (directTrack.write(buffer) >= 0) return !buffer.hasRemaining()
            directTrack.close()
            hal = null
            UsbDacManager.clearMixer()
            UsbDacManager.output("Android system mixer")
            fallback.configure(checkNotNull(current), bufferSize, channels)
            if (playing) fallback.play()
        }
        if (!native) return fallback.handleBuffer(buffer, presentationTimeUs, encodedAccessUnitCount)
        val remaining = buffer.remaining()
        if (remaining == 0) return true
        if (firstUs == C.TIME_UNSET) {
            firstUs = presentationTimeUs
            startFrame = NativeOboeEngine.totalFramesRendered
        }
        val written = if (buffer.isDirect) NativeOboeEngine.writeDirectBuffer(buffer, buffer.position(), remaining)
        else if (buffer.hasArray()) NativeOboeEngine.writeByteArray(buffer.array(), buffer.arrayOffset() + buffer.position(), remaining)
        else {
            if (scratch.size < remaining) scratch = ByteArray(remaining)
            buffer.duplicate().get(scratch, 0, remaining)
            NativeOboeEngine.writeByteArray(scratch, 0, remaining)
        }
        if (written > 0) {
            buffer.position(buffer.position() + written)
            submittedFrames += written / frameBytes
        }
        return !buffer.hasRemaining()
    }

    override fun getCurrentPositionUs(sourceEnded: Boolean): Long {
        hal?.let { return if (firstUs == C.TIME_UNSET) AudioSink.CURRENT_POSITION_NOT_SET else
            firstUs + it.rendered * 1_000_000L / checkNotNull(current).sampleRate }
        if (!native) return fallback.getCurrentPositionUs(sourceEnded)
        if (firstUs == C.TIME_UNSET) return AudioSink.CURRENT_POSITION_NOT_SET
        val frames = (NativeOboeEngine.totalFramesRendered - startFrame).coerceIn(0L, submittedFrames)
        return firstUs + frames * 1_000_000L / checkNotNull(current).sampleRate
    }

    override fun play() {
        playing = true
        if (hal != null) hal?.play() else if (native) {
            if (!NativeOboeEngine.start()) disconnected = true
        } else fallback.play()
    }
    override fun pause() { playing = false; if (hal != null) hal?.pause() else if (native) NativeOboeEngine.pause() else fallback.pause() }
    override fun playToEndOfStream() { if (!native && hal == null) fallback.playToEndOfStream() }
    override fun isEnded() = hal?.drained ?: if (native) disconnected || NativeOboeEngine.hasDrained() else fallback.isEnded
    override fun hasPendingData() = hal?.let { !it.drained } ?: if (native) !disconnected && !NativeOboeEngine.hasDrained() else fallback.hasPendingData()
    override fun setPlaybackParameters(playbackParameters: PlaybackParameters) {
        fallback.playbackParameters = if (UsbDacManager.bypass) PlaybackParameters.DEFAULT else playbackParameters
    }
    override fun getPlaybackParameters(): PlaybackParameters = if (UsbDacManager.bypass) PlaybackParameters.DEFAULT else fallback.playbackParameters
    override fun setSkipSilenceEnabled(skipSilenceEnabled: Boolean) = fallback.setSkipSilenceEnabled(!UsbDacManager.bypass && skipSilenceEnabled)
    override fun getSkipSilenceEnabled() = !UsbDacManager.bypass && fallback.skipSilenceEnabled
    override fun flush() {
        hal?.flush(playing)
        if (native && !NativeOboeEngine.flush()) disconnected = true
        resetPosition()
        fallback.flush()
    }
    override fun reset() { closeDirect(); playing = false; fallback.reset() }
    override fun release() { closeDirect(); playing = false; fallback.release() }
    private fun closeDirect() {
        closeNative()
        hal?.close()
        if (hal != null) UsbDacManager.clearMixer()
        hal = null
    }
    private fun resetPosition() { firstUs = C.TIME_UNSET; submittedFrames = 0L; startFrame = 0L }
    private fun closeNative() {
        if (!native) return
        native = false
        NativeOboeEngine.onStreamDisconnected = null
        NativeOboeEngine.stop()
        NativeOboeEngine.close()
        resetPosition()
    }
}
