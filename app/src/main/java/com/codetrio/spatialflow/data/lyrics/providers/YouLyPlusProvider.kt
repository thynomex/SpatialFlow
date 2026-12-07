package com.codetrio.spatialflow.data.lyrics.providers

import com.codetrio.spatialflow.data.lyrics.LyricsResult
import com.codetrio.spatialflow.data.lyrics.TrackMetadata
import okhttp3.HttpUrl.Companion.toHttpUrl

class YouLyPlusProvider : LyricsProvider {
    override fun getName(): String = "YouLyPlus"
    override fun getPriority(): Int = 10
    override fun search(track: TrackMetadata): LyricsResult? {
        val url = "https://lyricsplus.prjktla.workers.dev/v1/lyrics/get".toHttpUrl().newBuilder()
            .addQueryParameter("title", track.cleanedTitle)
            .addQueryParameter("artist", track.cleanedArtist)
            .addQueryParameter("album", track.album)
            .addQueryParameter("duration", (track.durationMs / 1000.0).toString())
            .build()
        return PublicLyricsHttp.get(url)?.let { parsePayload(it, track) }
    }
    fun parsePayload(raw: String, track: TrackMetadata = TrackMetadata()): LyricsResult? = PublicLyricsPayload.parse(raw, getName(), track)
}

