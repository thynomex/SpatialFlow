package com.lumen.audio.service.sponsorblock

/** The ID comes from the resolver of the media item's bytes, never from the queue's song metadata. */
internal fun sponsorBlockVideoId(
    enabled: Boolean, offlineOnly: Boolean, resolvedVideoId: String?, scheme: String?, hiFiProvider: String?
): String? = resolvedVideoId?.takeIf {
    enabled && !offlineOnly && it.isNotBlank() && (scheme == "https" || scheme == "http") && hiFiProvider == null
}

internal sealed interface SponsorBlockAction {
    class SkipTo(val segment: SponsorSegment) : SponsorBlockAction {
        val targetMs get() = segment.endMs
    }
    data object SkipToNext : SponsorBlockAction
}

/** Main-thread confined. Lookups install sorted, disjoint intervals. Evaluations allocate nothing. */
internal class SponsorBlockEngine {
    var playbackNumber = 0L
        private set
    var videoId: String? = null
        private set
    var segments: List<SponsorSegment> = emptyList()
        private set
    private var seeks = emptyArray<SponsorBlockAction.SkipTo>()
    private var handledAt = LongArray(0)
    private val previousPositions = mutableSetOf<Long>()

    fun reset(videoId: String? = null) {
        playbackNumber++
        this.videoId = videoId
        previousPositions.clear()
        segments = emptyList()
        seeks = emptyArray()
        handledAt = LongArray(0)
    }

    /** Reuse the current stream and intervals for repeat-one, including its zero-time intro. */
    fun restartForRepeat(durationMs: Long): Boolean {
        val first = segments.firstOrNull()
        if (first != null && first.startMs == 0L && reachesEnd(first, durationMs)) return false
        playbackNumber++
        previousPositions.clear()
        handledAt.fill(-1L)
        return true
    }

    fun setSegments(segments: List<SponsorSegment>) {
        if (videoId == null) return
        // A category change can split or merge intervals during the same playback.
        for (position in handledAt) if (position >= 0) previousPositions.add(position)
        this.segments = segments
        seeks = Array(segments.size) { SponsorBlockAction.SkipTo(segments[it]) }
        handledAt = LongArray(segments.size) { -1L }
        for (position in previousPositions) {
            val index = indexAt(position)
            if (index >= 0) handledAt[index] = position
        }
    }

    fun suppressAt(positionMs: Long) {
        if (videoId == null || positionMs < 0L) return
        val index = indexAt(positionMs)
        if (index >= 0) handledAt[index] = positionMs else previousPositions.add(positionMs)
    }

    fun evaluate(positionMs: Long, durationMs: Long): SponsorBlockAction? {
        val index = indexAt(positionMs)
        if (index < 0 || handledAt[index] >= 0L) return null
        // Consume before dispatching the action. Media3 may call back synchronously during a seek.
        handledAt[index] = positionMs
        return if (reachesEnd(segments[index], durationMs)) {
            SponsorBlockAction.SkipToNext
        } else seeks[index]
    }

    private fun reachesEnd(segment: SponsorSegment, durationMs: Long) =
        durationMs > 0L && segment.endMs >= durationMs - 1_000L

    private fun indexAt(positionMs: Long): Int {
        var low = 0
        var high = segments.lastIndex
        while (low <= high) {
            val mid = (low + high) ushr 1
            val segment = segments[mid]
            when {
                positionMs < segment.startMs -> high = mid - 1
                positionMs >= segment.endMs -> low = mid + 1
                else -> return mid
            }
        }
        return -1
    }
}
