package com.codetrio.spatialflow.data.innertube

/** Playback, metadata, and downloads share the same selected source and quality. */
internal object PlayerStreamSelection {
    suspend fun resolve(
        quality: StreamQuality,
        primary: suspend () -> PlayerResult?,
        fallback: suspend () -> PlayerResult?
    ): PlayerResult? = select(primary(), quality) ?: select(fallback(), quality)

    private fun select(result: PlayerResult?, quality: StreamQuality): PlayerResult? {
        if (result == null) return null
        val usable = result.streams.filter { it.url.isNotBlank() }
        val audio = usable.filter { it.mimeType.startsWith("audio/", ignoreCase = true) }
        val chosen = StreamCachePolicy.select(audio, quality) { it.bitrate }
            ?: usable.firstOrNull {
                it.mimeType.substringBefore(';').trim().lowercase(java.util.Locale.ROOT) in setOf("video/mp4", "video/webm")
            } ?: return null
        return result.copy(streams = listOf(chosen))
    }
}
