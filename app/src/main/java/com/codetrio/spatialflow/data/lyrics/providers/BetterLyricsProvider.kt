package com.codetrio.spatialflow.data.lyrics.providers

import com.codetrio.spatialflow.data.lyrics.LyricsResult
import com.codetrio.spatialflow.data.lyrics.TrackMetadata
import okhttp3.HttpUrl.Companion.toHttpUrl

class BetterLyricsProvider : LyricsProvider {
    override fun getName(): String = "BetterLyrics"
    override fun getPriority(): Int = 8
    override fun search(track: TrackMetadata): LyricsResult? {
        val url = "https://lyrics-api.boidu.dev/getLyrics".toHttpUrl().newBuilder()
            .addQueryParameter("s", track.cleanedTitle)
            .addQueryParameter("a", track.cleanedArtist)
            .addQueryParameter("al", track.album)
            .addQueryParameter("d", (track.durationMs / 1000.0).toString())
            .build()
        return PublicLyricsHttp.get(url)?.let { parsePayload(it, track) }
    }
    fun parsePayload(raw: String, track: TrackMetadata = TrackMetadata()): LyricsResult? = PublicLyricsPayload.parse(raw, getName(), track)
}

