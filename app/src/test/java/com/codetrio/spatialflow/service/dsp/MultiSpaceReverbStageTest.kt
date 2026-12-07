package com.codetrio.spatialflow.service.dsp

import org.junit.Assert.*
import org.junit.Test
import kotlin.math.abs

class MultiSpaceReverbStageTest {
    @Test fun offAndZeroWetBypassExactly() {
        val stage = MultiSpaceReverbStage(); stage.configure(48000)
        for (parameters in listOf(ReverbParameters(), ReverbParameters(ReverbSpace.HALL, 0f), ReverbParameters(ReverbSpace.HALL, 0.001f))) {
            stage.update(parameters)
            repeat(200) { stage.processSample(0.123f, -0.43f); assertEquals(0.123f, stage.left, 0f); assertEquals(-0.43f, stage.right, 0f) }
            assertFalse(DspConfig(reverb = parameters).processingRequested)
        }
    }
    @Test fun allSpacesHaveFiniteStereoTailsThatDecayAtEverySupportedRate() {
        for (rate in listOf(8000, 11025, 16000, 22050, 32000, 44100, 48000, 88200, 96000, 176400, 192000)) {
            for (space in ReverbSpace.entries.filter { it != ReverbSpace.OFF }) {
                val stage = MultiSpaceReverbStage(); stage.configure(rate)
                stage.update(ReverbParameters(space, 0.75f, 1f)); stage.processSample(1f, 0f)
                var early = 0.0; var late = 0.0; var rightEnergy = 0.0
                repeat(rate * 4) { frame ->
                    stage.processSample(0f, 0f)
                    assertTrue("$space at $rate", stage.left.isFinite() && stage.right.isFinite())
                    val energy = abs(stage.left) + abs(stage.right)
                    if (frame < rate) early += energy else if (frame >= rate * 3) late += energy
                    rightEnergy += abs(stage.right)
                }
                assertTrue("$space at $rate has tail", early > 0.01)
                assertTrue("$space at $rate decays: $early / $late", late < early * 0.1)
                if (space.width < 1f) assertTrue(rightEnergy > 0.0)
                stage.reset(); repeat(rate / 10) { stage.processSample(0f, 0f); assertEquals(0f, stage.left, 0f); assertEquals(0f, stage.right, 0f) }
            }
        }
    }
    @Test fun preferencesRoundTripAndClampReverb() {
        val memory = MemoryPreferences()
        val config = DspConfig(reverb = ReverbParameters(ReverbSpace.SPRING, 0.63f, 0.84f))
        DspPreferences.save(memory.api, config); assertEquals(config, DspPreferences.load(memory.api))
        memory.values[DspPreferences.PREFIX + "reverb_space"] = "UNKNOWN"
        memory.values[DspPreferences.PREFIX + "reverb_wet"] = Float.NaN
        memory.values[DspPreferences.PREFIX + "reverb_decay"] = 40f
        val loaded = DspPreferences.load(memory.api).reverb
        assertEquals(ReverbSpace.OFF, loaded.space); assertEquals(0.25f, loaded.wet, 0f); assertEquals(1f, loaded.decay, 0f)
    }
    @Test fun reverbAloneExceedsOneHundredTimesRealtimeWithoutAllocating() {
        val stage = MultiSpaceReverbStage(); stage.configure(48000); stage.update(ReverbParameters(ReverbSpace.STADIUM, 0.5f, 0.8f))
        repeat(5) { repeat(480000) { stage.processSample(0.01f, -0.01f) } }
        val times = LongArray(5)
        repeat(5) { trial ->
            val start = System.nanoTime(); repeat(480000) { stage.processSample(0.01f, -0.01f) }; times[trial] = System.nanoTime() - start
        }
        times.sort(); val realtime = 10_000_000_000.0 / times[2]
        println("REVERB_BENCHMARK realtime=$realtime x")
        assertTrue("Reverb throughput $realtime", realtime > 100.0)
        val bean = java.lang.management.ManagementFactory.getThreadMXBean() as com.sun.management.ThreadMXBean
        bean.isThreadAllocatedMemoryEnabled = true
        val id = Thread.currentThread().id
        val before = bean.getThreadAllocatedBytes(id)
        repeat(480000) { stage.processSample(0.01f, -0.01f) }
        assertEquals(0L, bean.getThreadAllocatedBytes(id) - before)
    }
}
