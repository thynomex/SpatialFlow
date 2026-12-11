package com.lumen.audio.service.sponsorblock

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

enum class SponsorCategory(val apiName: String, val label: String) {
    MUSIC_OFFTOPIC("music_offtopic", "Non-Music"),
    INTRO("intro", "Intro"),
    OUTRO("outro", "Outro"),
    SPONSOR("sponsor", "Sponsor"),
    INTERACTION("interaction", "Interaction")
}

data class SponsorSegment(val startMs: Long, val endMs: Long, val category: SponsorCategory, val uuid: String)

data class SponsorSegmentFraction(val startFraction: Float, val endFraction: Float, val category: SponsorCategory)

object SponsorBlockUiState {
    private val markers = MutableStateFlow<List<SponsorSegmentFraction>>(emptyList())
    val segments: StateFlow<List<SponsorSegmentFraction>> = markers.asStateFlow()

    internal fun publish(segments: List<SponsorSegment>, durationMs: Long) {
        markers.value = if (durationMs <= 0 || segments.isEmpty()) emptyList() else segments.mapNotNull {
            if (it.startMs >= durationMs) null else SponsorSegmentFraction(
                it.startMs.toFloat() / durationMs, it.endMs.coerceAtMost(durationMs).toFloat() / durationMs, it.category
            )
        }
    }
}
