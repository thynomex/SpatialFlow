package com.codetrio.spatialflow.service

import com.codetrio.spatialflow.model.SongItem

internal class QueueTransitionTarget(val song: SongItem, private val index: Int) {
    fun indexIn(queue: List<SongItem>): Int {
        if (queue.getOrNull(index) === song) return index
        val moved = queue.indexOfFirst { it === song }
        if (moved >= 0) return moved
        val replacement = queue.getOrNull(index)
        return if (replacement?.id == song.id && replacement.videoId == song.videoId) index else -1
    }
}

/** State shared by a selection and all of its asynchronous playback work. */
internal class PlaybackRequestState(
    private val recoveryDelaysMs: List<Long> = listOf(1_000L, 2_000L, 4_000L)
) {
    var generation: Long = 0L
        private set
    var playWhenReady: Boolean = false
        private set
    private var recoveryAttempts = 0

    fun begin(playWhenReady: Boolean): Long {
        generation += 1
        this.playWhenReady = playWhenReady
        resetRecoveryBudget()
        return generation
    }

    fun setPlaybackIntent(playWhenReady: Boolean) {
        this.playWhenReady = playWhenReady
    }

    fun isCurrent(generation: Long): Boolean = this.generation == generation

    fun nextRecoveryDelayMs(retryable: Boolean): Long? {
        if (!retryable || !playWhenReady) return null
        return recoveryDelaysMs.getOrNull(recoveryAttempts)?.also { recoveryAttempts += 1 }
    }

    fun resetRecoveryBudget() {
        recoveryAttempts = 0
    }
}

internal object PlaybackPolicy {
    fun isCurrentPreparation(
        requestGeneration: Long,
        currentGeneration: Long,
        requestQueueGeneration: Long,
        currentQueueGeneration: Long,
        requestSongId: Long,
        currentSongId: Long?,
        nextSongStillQueued: Boolean
    ): Boolean = requestGeneration == currentGeneration &&
        requestQueueGeneration == currentQueueGeneration && requestSongId == currentSongId &&
        nextSongStillQueued

    fun mayPrepareNext(
        remote: Boolean,
        ready: Boolean,
        playWhenReady: Boolean,
        bufferedDurationMs: Long,
        remainingDurationMs: Long
    ): Boolean {
        if (!ready || !playWhenReady) return false
        if (!remote) return true
        val reserve = if (remainingDurationMs > 0) {
            minOf(15_000L, remainingDurationMs)
        } else {
            15_000L
        }
        return bufferedDurationMs >= reserve
    }

    fun canCrossfade(
        incomingReady: Boolean,
        bufferedDurationMs: Long,
        fadeDurationMs: Long,
        remainingIncomingMs: Long
    ): Boolean {
        if (!incomingReady || fadeDurationMs <= 0 || remainingIncomingMs == 0L) return false
        val reserve = (fadeDurationMs + 5_000L).coerceIn(5_000L, 12_500L)
        if (remainingIncomingMs < 0L) return bufferedDurationMs >= reserve
        return bufferedDurationMs >= reserve || bufferedDurationMs >= (remainingIncomingMs - 150L).coerceAtLeast(1L)
    }
}
