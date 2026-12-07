package com.codetrio.spatialflow.data.lyrics.providers

import com.codetrio.spatialflow.data.lyrics.LyricsResult
import com.codetrio.spatialflow.data.lyrics.TrackMetadata
import okhttp3.HttpUrl.Companion.toHttpUrl

class SimpMusicProvider : LyricsProvider {
    override fun getName(): String = "SimpMusic"
    override fun getPriority(): Int = 12
    override fun search(track: TrackMetadata): LyricsResult? {
        val videoId = track.videoId?.takeIf { it.isNotBlank() } ?: return null
        val url = "https://api-lyrics.simpmusic.org/".toHttpUrl().newBuilder().addPathSegment("v1").addPathSegment(videoId).build()
        return PublicLyricsHttp.get(url)?.let { parsePayload(it, track) }
    }
    fun parsePayload(raw: String, track: TrackMetadata = TrackMetadata()): LyricsResult? = PublicLyricsPayload.parse(raw, getName(), track)
}

