package com.codetrio.spatialflow.service

import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.AudioProcessingPipeline
import androidx.media3.common.util.UnstableApi
import com.google.common.collect.ImmutableList
import org.junit.Assert.*
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder

@androidx.annotation.OptIn(UnstableApi::class)
class StereoBalanceProcessorTest {
    private val stereo = AudioProcessor.AudioFormat(48_000, 2, C.ENCODING_PCM_16BIT)

    @Test fun sinkFlushCanActivateAndBypassTheProcessorWithoutChangingFormat() {
        val processor = StereoBalanceProcessor()
        val pipeline = AudioProcessingPipeline(ImmutableList.of<AudioProcessor>(processor))
        pipeline.configure(stereo)
        pipeline.flush(AudioProcessor.StreamMetadata.DEFAULT)
        assertFalse(pipeline.isOperational)
        processor.setBalance(0.5f)
        pipeline.flush(AudioProcessor.StreamMetadata.DEFAULT)
        assertTrue(pipeline.isOperational)
        processor.setBalance(0f)
        pipeline.flush(AudioProcessor.StreamMetadata.DEFAULT)
        assertFalse(pipeline.isOperational)
    }

    @Test fun centeredBalanceWithoutHapticsIsInactive() {
        val processor = StereoBalanceProcessor()
        processor.configure(stereo)
        processor.flush(AudioProcessor.StreamMetadata.DEFAULT)
        assertFalse(processor.processingRequested)
        assertFalse(processor.isActive)
        processor.setBalance(0.5f)
        assertTrue(processor.isActive)
        processor.setBalance(0f)
        assertFalse(processor.isActive)
    }

    @Test fun hapticsActivateProcessingEvenWithCenteredBalance() {
        val processor = StereoBalanceProcessor()
        processor.configure(stereo)
        processor.flush(AudioProcessor.StreamMetadata.DEFAULT)
        processor.setHapticsEnabled(true)
        assertTrue(processor.isActive)
        processor.setHapticsEnabled(false)
        assertFalse(processor.isActive)
    }

    @Test fun activeBalancePreservesChannelLayoutAndScalesOnlyTheRequestedSide() {
        val processor = StereoBalanceProcessor()
        processor.setBalance(0.5f)
        assertEquals(stereo, processor.configure(stereo))
        processor.flush(AudioProcessor.StreamMetadata.DEFAULT)
        val samples = ByteBuffer.allocateDirect(8).order(ByteOrder.nativeOrder())
            .putShort(10_000).putShort(20_000).putShort(-10_000).putShort(-20_000).apply { flip() }
        processor.queueInput(samples)
        val output = processor.output.order(ByteOrder.nativeOrder())
        assertEquals(8, output.remaining())
        assertEquals(5000, output.short.toInt()); assertEquals(20_000, output.short.toInt())
        assertEquals(-5000, output.short.toInt()); assertEquals(-20_000, output.short.toInt())
        assertFalse(samples.hasRemaining())
    }

    @Test fun monoAudioKeepsItsSingleChannelWhenHapticsAreEnabled() {
        val processor = StereoBalanceProcessor()
        processor.setHapticsEnabled(true)
        val mono = AudioProcessor.AudioFormat(16_000, 1, C.ENCODING_PCM_16BIT)
        assertEquals(mono, processor.configure(mono))
        processor.flush(AudioProcessor.StreamMetadata.DEFAULT)
        val samples = ByteBuffer.allocateDirect(4).order(ByteOrder.nativeOrder()).putShort(3000).putShort(-4000).apply { flip() }
        processor.queueInput(samples)
        val output = processor.output.order(ByteOrder.nativeOrder())
        assertEquals(4, output.remaining())
        assertEquals(3000, output.short.toInt()); assertEquals(-4000, output.short.toInt())
    }

    @Test fun disabledHapticsDoNotAnalyzePcm() {
        var frames = 0
        val processor = StereoBalanceProcessor { _, _, _, _ -> frames++ }
        processor.setBalance(-0.3f)
        processor.configure(stereo); processor.flush(AudioProcessor.StreamMetadata.DEFAULT)
        processor.queueInput(ByteBuffer.allocateDirect(64).order(ByteOrder.nativeOrder()))
        assertEquals(0, frames)
        processor.setHapticsEnabled(true)
        processor.queueInput(ByteBuffer.allocateDirect(64).order(ByteOrder.nativeOrder()))
        assertEquals(1, frames)
    }

    @Test fun emptyInputBufferWithCenteredHapticsDoesNotThrowSameBufferException() {
        val processor = StereoBalanceProcessor()
        processor.setHapticsEnabled(true)
        processor.configure(stereo)
        processor.flush(AudioProcessor.StreamMetadata.DEFAULT)
        processor.queueInput(AudioProcessor.EMPTY_BUFFER)
        assertEquals(0, processor.output.remaining())
    }
}
