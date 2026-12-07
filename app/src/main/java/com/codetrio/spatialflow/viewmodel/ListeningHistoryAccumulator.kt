package com.codetrio.spatialflow.viewmodel

/** Monotonic listening time excludes pauses, buffering and seeks. No database work on each tick. */
internal class ListeningHistoryAccumulator(
    private val minimumMs: Long = 2_000L,
    private val flushIntervalMs: Long = 30_000L
) {
    private var playingSince: Long? = null
    private var elapsedMs = 0L
    private var persistedMs = 0L

    fun setPlaying(playing: Boolean, nowMs: Long) {
        playingSince?.let { elapsedMs += (nowMs - it).coerceAtLeast(0L) }
        playingSince = nowMs.takeIf { playing }
    }

    fun totalElapsedMs(nowMs: Long): Long =
        elapsedMs + (playingSince?.let { (nowMs - it).coerceAtLeast(0L) } ?: 0L)

    fun pendingDuration(nowMs: Long, force: Boolean = false): Long? {
        val total = totalElapsedMs(nowMs)
        return total.takeIf {
            it >= minimumMs && it > persistedMs && (force || it - persistedMs >= flushIntervalMs)
        }
    }

    fun markPersisted(durationMs: Long) { persistedMs = durationMs }
}
