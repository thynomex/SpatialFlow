package com.codetrio.spatialflow.util

/** No periodic widget work without widgets, and no Binder patch for identical rendered content. */
class WidgetProgressGate(private val intervalMs: Long = 1_000L) {
    private var lastCheckMs = Long.MIN_VALUE
    private var lastPercent = -1
    private var lastLyricIndex = Int.MIN_VALUE

    fun shouldCheck(hasWidgets: Boolean, nowMs: Long): Boolean {
        if (!hasWidgets || (lastCheckMs != Long.MIN_VALUE && nowMs - lastCheckMs < intervalMs)) return false
        lastCheckMs = nowMs
        return true
    }

    fun contentChanged(positionMs: Long, durationMs: Long, lyricIndex: Int): Boolean {
        val percent = if (durationMs > 0) ((positionMs.coerceAtLeast(0L).toDouble() / durationMs) * 100).toInt().coerceIn(0, 100) else 0
        if (percent == lastPercent && lyricIndex == lastLyricIndex) return false
        lastPercent = percent
        lastLyricIndex = lyricIndex
        return true
    }

    fun reset() { lastCheckMs = Long.MIN_VALUE; lastPercent = -1; lastLyricIndex = Int.MIN_VALUE }
}

/** Lyrics are sorted by start time. Preserve the first-line behavior before the first timestamp. */
internal fun currentLyricIndex(size: Int, positionMs: Long, startTimeMs: (Int) -> Long): Int {
    if (size == 0) return -1
    var low = 0
    var high = size
    while (low < high) {
        val middle = (low + high) ushr 1
        if (startTimeMs(middle) <= positionMs) low = middle + 1 else high = middle
    }
    return (low - 1).coerceAtLeast(0)
}
