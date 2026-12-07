package com.codetrio.spatialflow.data.lyrics.engine

import org.junit.Assert.*
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

class ProviderStatsTest {
    @Test fun parallelCompletionsUpdateMemoryAndPersistOneBatch() {
        val writes = mutableListOf<Map<String, Number>>()
        val stats = ProviderStats(persist = { writes.add(it) }, debounceMillis = 60_000)
        val executor = Executors.newFixedThreadPool(8)
        try {
            val jobs = (0 until 80).map { index -> executor.submit {
                if (index % 2 == 0) stats.recordSuccess("Provider", "en", 0.8f)
                else stats.recordFailure("Provider", "en")
            } }
            jobs.forEach { it.get(2, TimeUnit.SECONDS) }
            assertEquals(0.5f, stats.getSuccessRate("Provider", "en"), 0f)
            assertTrue(writes.isEmpty())
            stats.flush()
            assertEquals(1, writes.size)
            assertEquals(80, writes.single()["Provider_en_total"])
            assertEquals(40, writes.single()["Provider_en_success"])
            assertEquals(0.8f, writes.single()["Provider_en_avgconf"]!!.toFloat(), 0.0001f)
            stats.flush()
            assertEquals(1, writes.size)
            stats.resetAll()
            stats.flush()
            assertTrue(writes.last().isEmpty())
        } finally { executor.shutdownNow() }
    }

    @Test fun scheduledDebounceFlushesWithoutAUiOrAnotherProviderResult() {
        val persisted = CountDownLatch(1)
        val count = AtomicInteger()
        val stats = ProviderStats(persist = { count.incrementAndGet(); persisted.countDown() }, debounceMillis = 100)
        repeat(8) { stats.recordFailure("Provider", "en") }
        assertTrue(persisted.await(2, TimeUnit.SECONDS))
        assertEquals(1, count.get())
    }
}
