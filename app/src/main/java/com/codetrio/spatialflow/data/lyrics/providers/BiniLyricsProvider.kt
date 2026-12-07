package com.codetrio.spatialflow.data.lyrics.providers

import com.codetrio.spatialflow.data.lyrics.LyricsResult
import com.codetrio.spatialflow.data.lyrics.LyricsNormalizer
import com.codetrio.spatialflow.data.lyrics.TrackMetadata
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

class BiniLyricsProvider : LyricsProvider {
    override fun getName(): String = "BiniLyrics"
    override fun getPriority(): Int = 8
    override fun search(track: TrackMetadata): LyricsResult? {
        val url = "https://lyrics-api.binimum.org/".toHttpUrl().newBuilder()
            .addQueryParameter("track", track.cleanedTitle)
            .addQueryParameter("artist", track.cleanedArtist)
            .addQueryParameter("album", track.album)
            .addQueryParameter("duration", (track.durationMs / 1000.0).toString())
            .build()
        val payload = PublicLyricsHttp.get(url) ?: return null
        parsePayload(payload, track)?.let { return it }
        for (candidate in parseCandidates(payload, track).take(3)) {
            val lyricsUrl = trustedLyricsUrl(PublicLyricsPayload.string(candidate, "lyricsUrl")) ?: continue
            val raw = PublicLyricsHttp.get(lyricsUrl) ?: continue
            parsePayload(raw, track)?.let { result ->
                result.matchedTitle = PublicLyricsPayload.string(candidate, "track_name")
                result.matchedArtist = PublicLyricsPayload.string(candidate, "artist_name")
                result.matchedAlbum = PublicLyricsPayload.string(candidate, "album_name")
                result.matchedDuration = PublicLyricsPayload.number(candidate, "duration")?.toFloat() ?: 0f
                return result
            }
        }
        return null
    }

    internal fun parseCandidates(raw: String, track: TrackMetadata): List<JsonObject> = runCatching {
        JsonParser.parseString(raw).asJsonObject.getAsJsonArray("results")?.mapNotNull { it.takeIf { item -> item.isJsonObject }?.asJsonObject }
            ?.sortedByDescending {
                LyricsNormalizer.similarity(PublicLyricsPayload.string(it, "track_name").orEmpty(), track.cleanedTitle) +
                    LyricsNormalizer.similarity(PublicLyricsPayload.string(it, "artist_name").orEmpty(), track.cleanedArtist)
            }.orEmpty()
    }.getOrDefault(emptyList())

    internal fun trustedLyricsUrl(raw: String?): HttpUrl? = raw?.toHttpUrlOrNull()?.takeIf {
        it.scheme == "https" && it.host == "lyrics-storage.binimum.org" && it.port == 443 &&
            it.username.isEmpty() && it.password.isEmpty() && it.encodedPath.endsWith(".ttml")
    }

    fun parsePayload(raw: String, track: TrackMetadata = TrackMetadata()): LyricsResult? = PublicLyricsPayload.parse(raw, getName(), track)
}
