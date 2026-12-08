package com.codetrio.spatialflow.service

import com.codetrio.spatialflow.service.automix.CrossfadePolicy
import kotlinx.coroutines.delay

internal data class FadeDeckState(
    val ready: Boolean,
    val playing: Boolean,
    val ended: Boolean,
    val failed: Boolean,
    val positionMs: Long,
    val durationMs: Long,
    val bufferedMs: Long,
) {
    val remainingMs: Long
        get() = if (durationMs > 0L) (durationMs - positionMs).coerceAtLeast(0L) else -1L
}

internal suspend fun playCrossfade(
    requestedMs: Long,
    intelligent: Boolean,
    manual: () -> Boolean,
    outgoing: () -> FadeDeckState,
    incoming: () -> FadeDeckState,
    startMuted: () -> Unit,
    applyProgress: (Float) -> Unit,
    nowMs: () -> Long,
): Boolean {
    var fadeMs = requestedMs.coerceAtLeast(1_000L)
    val readyDeadline = nowMs() + 5_000L
    while (true) {
        val standby = incoming()
        if (standby.ended || standby.failed) return false
        val current = outgoing()
        if ((current.ended || current.failed) && standby.ready) break
        val overlapMs = if (current.remainingMs >= 0L) minOf(fadeMs, current.remainingMs.coerceAtLeast(1L)) else fadeMs
        if (PlaybackPolicy.canCrossfade(standby.ready, standby.bufferedMs, overlapMs, standby.remainingMs)) break
        if (nowMs() >= readyDeadline) {
            if (!manual() || !standby.ready || standby.bufferedMs < 1_000L) return false
            fadeMs = minOf(fadeMs, standby.bufferedMs / 2)
            break
        }
        delay(50L)
    }

    var lastPosition = incoming().positionMs
    startMuted()
    val advanceDeadline = nowMs() + 2_000L
    while (true) {
        delay(80L)
        val standby = incoming()
        if (standby.failed || standby.ended) return false
        if (CrossfadePolicy.hasAudioAdvanced(CrossfadePolicy.AudioAdvancementSnapshot(
                standby.ready, standby.playing, standby.failed, standby.positionMs, lastPosition))) {
            lastPosition = standby.positionMs
            break
        }
        if (nowMs() >= advanceDeadline) return false
        lastPosition = standby.positionMs
    }

    val start = outgoing()
    if (start.remainingMs >= 0) {
        val guardMs = if (intelligent) 0L else 150L
        fadeMs = minOf(fadeMs, (start.remainingMs - guardMs).coerceAtLeast(1L))
    }
    val incomingRemaining = incoming().remainingMs
    if (incomingRemaining >= 0) fadeMs = minOf(fadeMs, (incomingRemaining - 150L).coerceAtLeast(1L))
    val startMs = nowMs()
    var lastAdvanceMs = startMs
    var outgoingPosition = start.positionMs
    var outgoingAdvancedAt = startMs
    while (true) {
        val standby = incoming()
        if (!standby.ready || !standby.playing || standby.failed || standby.ended) return false
        val current = outgoing()
        if (current.ended || current.failed || !current.playing) break
        val now = nowMs()
        if (current.positionMs != outgoingPosition) {
            outgoingPosition = current.positionMs
            outgoingAdvancedAt = now
        }
        if (standby.positionMs > lastPosition) {
            lastPosition = standby.positionMs
            lastAdvanceMs = now
            if (intelligent && now - outgoingAdvancedAt >= 2_000L) break
            val elapsed = if (intelligent) current.positionMs - start.positionMs else now - startMs
            if (elapsed >= fadeMs) break
            applyProgress((elapsed.toFloat() / fadeMs).coerceIn(0f, 1f))
        } else if (now - lastAdvanceMs >= 2_000L) {
            return false
        }
        delay(32L)
    }
    applyProgress(1f)
    if (intelligent && !manual()) {
        val deadline = nowMs() + 2_000L
        while (!manual() && nowMs() < deadline) {
            val current = outgoing()
            if (current.ended || !current.playing || current.remainingMs <= 8L) break
            val standby = incoming()
            if (standby.failed || !standby.playing) return false
            if (standby.remainingMs in 0L..150L) break
            delay(32L)
        }
    }
    return true
}
