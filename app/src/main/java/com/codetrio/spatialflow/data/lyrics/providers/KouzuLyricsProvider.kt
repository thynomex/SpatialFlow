package com.codetrio.spatialflow.data.lyrics.providers

import com.codetrio.spatialflow.data.lyrics.LyricsResult
import com.codetrio.spatialflow.data.lyrics.TrackMetadata
import com.google.gson.JsonParser
import okhttp3.HttpUrl.Companion.toHttpUrl
import java.util.Locale

internal class KouzuLyricsProvider : LyricsProvider {
    private val api = "https://mlc.kouzu.in/api/".toHttpUrl()
    override fun getName() = "Kouzu"
    override fun getPriority() = 4

    override fun search(track: TrackMetadata): LyricsResult? {
        fun fetch(id: String): LyricsResult? {
            val url = api.newBuilder().addPathSegment("lyrics").addPathSegment(id).build()
            val raw = PublicLyricsHttp.get(url) ?: return null
            return parse(raw, track)
        }
        track.videoId?.takeIf(String::isNotBlank)?.let { fetch(it)?.let { result -> return result } }
        if (track.cleanedTitle.isBlank()) return null
        val url = api.newBuilder().addPathSegment("search").addQueryParameter("q", "${track.cleanedTitle} ${track.cleanedArtist}")
            .addQueryParameter("limit", "3").build()
        val hits = PublicLyricsHttp.get(url)?.let { JsonParser.parseString(it).asJsonArray } ?: return null
        return hits.asSequence().take(3).mapNotNull { PublicLyricsPayload.string(it.asJsonObject, "id") }
            .filter { it != track.videoId }.firstNotNullOfOrNull(::fetch)
    }

    internal fun parse(raw: String, track: TrackMetadata): LyricsResult? {
        fun timestamp(ms: Long) = "%02d:%02d.%03d".format(Locale.ROOT, ms / 60_000, ms / 1000 % 60, ms % 1000)
        val root = JsonParser.parseString(raw).asJsonObject
        val lyrics = root.getAsJsonArray("lyrics") ?: return null
        val lrc = lyrics.mapNotNull { item ->
            val line = item.asJsonObject
            val start = PublicLyricsPayload.number(line, "time")?.toLong() ?: return@mapNotNull null
            val syllables = line.getAsJsonArray("syllabus")?.mapNotNull { element ->
                val word = element.asJsonObject
                val time = PublicLyricsPayload.number(word, "time")?.toLong() ?: return@mapNotNull null
                val text = word.get("text")?.asString ?: return@mapNotNull null
                "<${timestamp(time)}>$text"
            }?.joinToString("")
            val text = syllables?.takeIf(String::isNotBlank) ?: PublicLyricsPayload.string(line, "text") ?: return@mapNotNull null
            "[${timestamp(start)}]$text"
        }.joinToString("\n")
        return lrc.takeIf(String::isNotBlank)?.let { LyricsResult(syncedLyrics = it, providerName = getName(), matchedTitle = track.cleanedTitle, matchedArtist = track.cleanedArtist).prepareParsedLines() }
    }
}
