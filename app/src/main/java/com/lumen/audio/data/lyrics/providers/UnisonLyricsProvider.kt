package com.lumen.audio.data.lyrics.providers

import com.lumen.audio.data.lyrics.LyricsResult
import com.lumen.audio.data.lyrics.TrackMetadata
import okhttp3.HttpUrl.Companion.toHttpUrl

class UnisonLyricsProvider : LyricsProvider {
    override fun getName() = "Unison"
    override fun getPriority() = 9
    override fun search(track: TrackMetadata): LyricsResult? {
        val id = track.videoId?.takeIf { it.isNotBlank() } ?: return null
        val url = "https://unison.betterlyrics.org/lyrics".toHttpUrl().newBuilder()
            .addQueryParameter("v", id).build()
        return PublicLyricsHttp.get(url)?.let { parsePayload(it, track) }
    }
    fun parsePayload(raw: String, track: TrackMetadata = TrackMetadata()): LyricsResult? =
        PublicLyricsPayload.parse(raw, getName(), track)
}
