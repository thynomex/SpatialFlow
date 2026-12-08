package com.codetrio.spatialflow.data.lyrics.providers

import com.codetrio.spatialflow.data.lyrics.LyricsResult
import com.codetrio.spatialflow.data.lyrics.TrackMetadata
import com.google.gson.JsonParser
import okhttp3.HttpUrl.Companion.toHttpUrl

internal enum class PaxsenixCaptionProvider(private val service: String, private val label: String, private val order: Int) : LyricsProvider {
    NETEASE("netease", "Paxsenix: Netease", 13),
    SUBTITLES("youtube", "YouTube Subtitle", 9);

    override fun getName() = label
    override fun getPriority() = order

    override fun search(track: TrackMetadata): LyricsResult? {
        val api = "https://lyrics.paxsenix.org/$service/".toHttpUrl()
        val query = "${track.cleanedTitle} ${track.cleanedArtist}".trim().takeIf(String::isNotBlank) ?: return null
        fun lookup(key: String, value: String): LyricsResult? {
            val url = api.newBuilder().addPathSegment("lyrics").addQueryParameter(key, value)
                .apply { if (this@PaxsenixCaptionProvider == NETEASE && key == "id") addQueryParameter("word", "true") }.build()
            val raw = PublicLyricsHttp.get(url) ?: return null
            PublicLyricsPayload.parse(raw, label, track)?.let { return it }
            val obj = runCatching { JsonParser.parseString(raw).asJsonObject }.getOrNull() ?: return null
            val text = listOf("klyric", "lrc").firstNotNullOfOrNull { key ->
                obj.get(key)?.takeIf { it.isJsonObject }?.asJsonObject?.let { PublicLyricsPayload.string(it, "lyric") }
            } ?: PublicLyricsPayload.string(obj, "content") ?: return null
            return LyricsResult(syncedLyrics = text, providerName = label, matchedTitle = track.cleanedTitle, matchedArtist = track.cleanedArtist).prepareParsedLines()
        }
        if (this == SUBTITLES && !track.videoId.isNullOrBlank()) lookup("id", track.videoId)?.let { return it }
        lookup("q", query)?.let { return it }
        val hits = PublicLyricsHttp.get(api.newBuilder().addPathSegment("search").addQueryParameter("q", query).build())
            ?.let(JsonParser::parseString) ?: return null
        val first = when {
            hits.isJsonArray -> hits.asJsonArray.firstOrNull()
            hits.isJsonObject -> hits.asJsonObject.getAsJsonArray("data")?.firstOrNull()
                ?: hits.asJsonObject.getAsJsonObject("tracks")?.getAsJsonArray("items")?.firstOrNull() ?: hits
            else -> null
        }?.takeIf { it.isJsonObject }?.asJsonObject ?: return null
        return PublicLyricsPayload.string(first, "id", "videoId")?.let { lookup("id", it) }
    }
}
