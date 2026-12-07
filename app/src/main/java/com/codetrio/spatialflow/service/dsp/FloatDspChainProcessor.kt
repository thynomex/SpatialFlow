package com.codetrio.spatialflow.service.dsp

import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.BaseAudioProcessor
import androidx.media3.common.util.UnstableApi
import java.nio.ByteBuffer
import kotlin.math.min
import kotlin.math.roundToInt

@androidx.annotation.OptIn(UnstableApi::class)
class FloatDspChainProcessor : BaseAudioProcessor() {
    internal val reconfiguration = DspSinkReconfiguration()

    private class Prepared(val config: DspConfig, val rate: Int) {
        val coefficients = ParametricEqStage.coefficients(config, rate)
        val mask = ParametricEqStage.activeMask(config)
        val preamp = ParametricEqStage.preamp(config)
        val stepSine = Realtime8DStage.incrementSine(config.realtime8D, rate)
        val stepCosine = Realtime8DStage.incrementCosine(config.realtime8D, rate)
    }

    private val parameterLock = Any()
    @Volatile private var parameters = Prepared(DspConfig(), 48000)
    private var applied: Prepared? = null
    private val equalizer = ParametricEqStage()
    private val binaural = BinauralSpatializerStage()
    private val orbit = Realtime8DStage()
    private val reverb = MultiSpaceReverbStage()
    private var stageRate = 0
    private var stagedParameters: Prepared? = null
    private var wetMix = 0f
    private var mixStep = 0f

    val config: DspConfig get() = parameters.config
    val processingRequested: Boolean get() = parameters.config.processingRequested

    fun setConfig(config: DspConfig) {
        val safe = config.sanitized()
        synchronized(parameterLock) {
            if (safe != parameters.config) parameters = Prepared(safe, parameters.rate)
        }
    }

    override fun isActive(): Boolean = super.isActive() && processingRequested

    override fun onConfigure(inputAudioFormat: AudioProcessor.AudioFormat): AudioProcessor.AudioFormat {
        if (inputAudioFormat.channelCount != 2 || inputAudioFormat.sampleRate !in 8000..192000 ||
            (inputAudioFormat.encoding != C.ENCODING_PCM_16BIT && inputAudioFormat.encoding != C.ENCODING_PCM_FLOAT)) {
            return AudioProcessor.AudioFormat.NOT_SET
        }
        synchronized(parameterLock) {
            stagedParameters = Prepared(parameters.config, inputAudioFormat.sampleRate)
        }
        return inputAudioFormat
    }

    override fun onFlush(streamMetadata: AudioProcessor.StreamMetadata) {
        replaceOutputBuffer(OUTPUT_CAPACITY_BYTES).limit(0)
        getOutput()
        if (inputAudioFormat.sampleRate !in 8000..192000 || inputAudioFormat.channelCount != 2) return
        val rate = inputAudioFormat.sampleRate
        synchronized(parameterLock) {
            if (parameters.rate != rate) {
                val staged = stagedParameters
                parameters = if (staged != null && staged.rate == rate && staged.config == parameters.config) staged else Prepared(parameters.config, rate)
            }
            stagedParameters = null
        }
        if (stageRate != rate) {
            binaural.configure(rate)
            orbit.configure(rate)
            reverb.configure(rate)
            stageRate = rate
        } else {
            binaural.reset()
            orbit.reset()
            reverb.reset()
        }
        equalizer.reset(rate)
        applied = null
        wetMix = 0f
        stagedParameters = null
        mixStep = 1f / (rate / 200).coerceAtLeast(1)
    }

    override fun onReset() {
        applied = null
        wetMix = 0f
        binaural.reset()
        orbit.reset()
        reverb.reset()
    }

    override fun queueInput(inputBuffer: ByteBuffer) {
        val remaining = inputBuffer.remaining()
        if (remaining == 0) return
        val snapshot = parameters
        val floating = inputAudioFormat.encoding == C.ENCODING_PCM_FLOAT
        val bytesPerFrame = if (floating) 8 else 4
        val byteCount = min(remaining, OUTPUT_CAPACITY_BYTES) / bytesPerFrame * bytesPerFrame
        if (byteCount == 0) {
            inputBuffer.position(inputBuffer.limit())
            return
        }
        val output = replaceOutputBuffer(byteCount)
        if (snapshot !== applied && snapshot.rate == stageRate) {
            equalizer.update(snapshot.coefficients, snapshot.mask, snapshot.preamp)
            binaural.update(snapshot.config.binaural)
            orbit.update(snapshot.config.realtime8D, snapshot.stepSine, snapshot.stepCosine)
            reverb.update(snapshot.config.reverb)
            applied = snapshot
        }
        val requested = snapshot.config.processingRequested
        val ending = inputBuffer.position() + byteCount
        if (!requested && wetMix == 0f) {
            if (output !== inputBuffer) {
                val previousLimit = inputBuffer.limit()
                inputBuffer.limit(ending)
                output.put(inputBuffer)
                inputBuffer.limit(previousLimit)
            }
        } else {
            var inputPosition = inputBuffer.position()
            var outputPosition = 0
            while (inputPosition < ending) {
                val dryLeft = if (floating) DspMath.clean(inputBuffer.getFloat(inputPosition)).coerceIn(-16f, 16f) else inputBuffer.getShort(inputPosition) / 32768f
                val dryRight = if (floating) DspMath.clean(inputBuffer.getFloat(inputPosition + 4)).coerceIn(-16f, 16f) else inputBuffer.getShort(inputPosition + 2) / 32768f
                equalizer.process(dryLeft, dryRight)
                binaural.process(equalizer.left, equalizer.right)
                orbit.process(binaural.left, binaural.right)
                reverb.processSample(orbit.left, orbit.right)
                if (requested) {
                    if (wetMix < 1f) wetMix = min(1f, wetMix + mixStep)
                } else wetMix = (wetMix - mixStep).coerceAtLeast(0f)
                val left = if (wetMix == 1f) DspMath.softClip(reverb.left) else (dryLeft + wetMix * (DspMath.softClip(reverb.left) - dryLeft)).coerceIn(-1f, 1f)
                val right = if (wetMix == 1f) DspMath.softClip(reverb.right) else (dryRight + wetMix * (DspMath.softClip(reverb.right) - dryRight)).coerceIn(-1f, 1f)
                if (floating) {
                    output.putFloat(outputPosition, left)
                    output.putFloat(outputPosition + 4, right)
                } else {
                    output.putShort(outputPosition, (left * 32768f).roundToInt().coerceIn(-32768, 32767).toShort())
                    output.putShort(outputPosition + 2, (right * 32768f).roundToInt().coerceIn(-32768, 32767).toShort())
                }
                inputPosition += bytesPerFrame
                outputPosition += bytesPerFrame
            }
            inputBuffer.position(ending)
            output.position(outputPosition)
        }
        output.flip()
    }

    companion object {
        internal const val OUTPUT_CAPACITY_BYTES = 32768
    }
}
