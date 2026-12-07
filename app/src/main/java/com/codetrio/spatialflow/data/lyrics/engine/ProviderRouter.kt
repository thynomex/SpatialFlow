@file:Suppress("PLATFORM_CLASS_MAPPED_TO_KOTLIN")

package com.codetrio.spatialflow.data.lyrics.engine

import com.codetrio.spatialflow.data.lyrics.ConfidenceScorer
import com.codetrio.spatialflow.data.lyrics.LyricsResult
import com.codetrio.spatialflow.data.lyrics.TrackMetadata
import com.codetrio.spatialflow.data.lyrics.providers.LyricsProvider
import java.util.ArrayList
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.Future
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

/**
 * Dispatches lyrics search to all providers in parallel.
 * Races at most eight workers. A usable karaoke result wins once Apple Music
 * finishes; otherwise return the best result as soon as every provider completes.
 */
class ProviderRouter(
    providers: List<LyricsProvider>,
    private val scorer: ConfidenceScorer,
    private val stats: ProviderStats
) {

    private val providers: List<LyricsProvider>
    private val executor: ExecutorService

    companion object {
        private const val TIMEOUT_SECONDS = 12L
    }

    init {
        // Sort providers by dynamic priority (stats-influenced)
        val sortedProviders = ArrayList(providers)
        sortedProviders.sortBy { it.getPriority() }
        this.providers = sortedProviders

        this.executor = Executors.newFixedThreadPool(providers.size.coerceIn(1, 8)) { r ->
            val t = Thread(r, "LyricsProvider")
            t.isDaemon = true
            t
        }
    }

    /**
     * Search all providers in parallel and return the best result.
     * This method blocks until a high-confidence result is found or all providers
     * finish.
     *
     * @param track    Normalized track metadata
     * @param language Detected language for stats tracking
     * @return Best LyricsResult, or null if nothing found
     */
    fun searchAll(
        track: TrackMetadata?,
        language: String,
        cancelOnEarlyWin: Boolean = true,
        onProviderResult: (String, LyricsResult?) -> Unit = { _, _ -> }
    ): LyricsResult? {
        if (providers.isEmpty() || track == null) return null

        val orderedProviders = stats.getOrderedProviders(providers, language)
        val bestResult = AtomicReference<LyricsResult>(null)
        val earlyWin = AtomicBoolean(false)
        val acceptingResults = AtomicBoolean(true)
        val remainingProviders = AtomicInteger(orderedProviders.size)
        val lock = Object()
        val futures = ArrayList<Future<*>>()
        val appleMusicFinished = AtomicBoolean(
            orderedProviders.none { it.getName().contains("Apple Music", ignoreCase = true) }
        )

        try {
            for (provider in orderedProviders) {
                if (Thread.currentThread().isInterrupted) break
                val future = executor.submit {
                    val isAppleMusic = provider.getName().contains("Apple Music", ignoreCase = true)
                    try {
                        if (!acceptingResults.get() || Thread.currentThread().isInterrupted ||
                            (earlyWin.get() && cancelOnEarlyWin)) return@submit

                        val result = provider.search(track)
                        if (!acceptingResults.get() || Thread.currentThread().isInterrupted) return@submit
                        val usable = result?.takeIf { it.hasLyrics() || it.isInstrumental }
                        if (usable != null) {
                            usable.prepareParsedLines()
                            usable.confidence = scorer.score(usable, track)
                        }
                        synchronized(lock) {
                            if (!acceptingResults.get() || Thread.currentThread().isInterrupted) return@submit
                            if (usable != null) {
                                stats.recordSuccess(provider.getName(), language, usable.confidence)
                                val current = bestResult.get()
                                if (current == null || isBetterResult(usable, usable.confidence, current)) {
                                    bestResult.set(usable)
                                }
                            } else {
                                stats.recordFailure(provider.getName(), language)
                            }
                            onProviderResult(provider.getName(), usable)
                        }
                    } catch (e: Exception) {
                        if (e is InterruptedException) Thread.currentThread().interrupt()
                        synchronized(lock) {
                            if (acceptingResults.get() && !Thread.currentThread().isInterrupted) {
                                stats.recordFailure(provider.getName(), language)
                                onProviderResult(provider.getName(), null)
                            }
                        }
                    } finally {
                        synchronized(lock) {
                            if (isAppleMusic) appleMusicFinished.set(true)
                            val best = bestResult.get()
                            if (best?.isWordByWord == true &&
                                best.confidence >= ConfidenceScorer.THRESHOLD_SHOW &&
                                appleMusicFinished.get()) {
                                earlyWin.set(true)
                                lock.notifyAll()
                            }
                            // Future.isDone is set after this block. Count every completion here.
                            if (remainingProviders.decrementAndGet() == 0) lock.notifyAll()
                        }
                    }
                }
                futures.add(future)
            }

            synchronized(lock) {
                val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(TIMEOUT_SECONDS)
                while (remainingProviders.get() > 0 && !(cancelOnEarlyWin && earlyWin.get()) &&
                    !Thread.currentThread().isInterrupted) {
                    val remaining = deadline - System.nanoTime()
                    if (remaining <= 0) break
                    try {
                        TimeUnit.NANOSECONDS.timedWait(lock, remaining)
                    } catch (_: InterruptedException) {
                        Thread.currentThread().interrupt()
                        break
                    }
                }
                acceptingResults.set(false)
            }
        } finally {
            synchronized(lock) { acceptingResults.set(false) }
            futures.forEach { if (!it.isDone) it.cancel(true) }
            (executor as? ThreadPoolExecutor)?.purge()
        }
        return bestResult.get()
    }

    private fun isBetterResult(newResult: LyricsResult, newConfidence: Float, current: LyricsResult): Boolean {
        // Instrumental markers must never displace usable vocals.
        if (newResult.hasLyrics() != current.hasLyrics()) return newResult.hasLyrics()
        val currentConfidence = current.confidence
        
        val isNewAppleMusic = newResult.providerName?.contains("Apple Music", ignoreCase = true) == true
        val isCurrentAppleMusic = current.providerName?.contains("Apple Music", ignoreCase = true) == true

        // ✨ Apple Music Word-by-Word is the absolute gold standard
        if (isNewAppleMusic && newResult.isWordByWord) {
            return true
        }
        if (isCurrentAppleMusic && current.isWordByWord) {
            return false
        }

        // Word-by-word always beats non-word-by-word
        if (newResult.isWordByWord && !current.isWordByWord) {
            return true
        }
        if (!newResult.isWordByWord && current.isWordByWord) {
            return false
        }

        // Synced beats unsynced
        if (newResult.isSynced && !current.isSynced) {
            return true
        }
        if (!newResult.isSynced && current.isSynced) {
            return currentConfidence < 0.45f && newConfidence > currentConfidence + 0.2f
        }

        // Same tier: higher confidence wins
        return newConfidence > currentConfidence
    }

    fun shutdown() {
        executor.shutdownNow()
    }
}
