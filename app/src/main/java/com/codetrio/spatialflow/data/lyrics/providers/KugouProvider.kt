package com.codetrio.spatialflow.data.lyrics.providers

import com.codetrio.spatialflow.data.lyrics.LyricsResult
import com.codetrio.spatialflow.data.lyrics.TrackMetadata
import com.google.gson.JsonParser
import okhttp3.HttpUrl.Companion.toHttpUrl
import okio.ByteString.Companion.decodeBase64
import java.io.ByteArrayInputStream
import java.util.zip.InflaterInputStream

class KugouProvider : LyricsProvider {
    override fun getName(): String = "Kugou"
    override fun getPriority(): Int = 15
    override fun search(track: TrackMetadata): LyricsResult? {
        val search = "https://msearchcdn.kugou.com/api/v3/search/song".toHttpUrl().newBuilder()
            .addQueryParameter("keyword", track.cleanedArtist + " " + track.cleanedTitle)
            .addQueryParameter("page", "1").addQueryParameter("pagesize", "3").build()
        val payload = PublicLyricsHttp.get(search) ?: return null
        val songs = runCatching { JsonParser.parseString(payload).asJsonObject.getAsJsonObject("data").getAsJsonArray("info") }.getOrNull() ?: return null
        for (item in songs.take(3)) {
            val song = item.asJsonObject
            val hash = PublicLyricsPayload.string(song, "hash") ?: continue
            val candidatesUrl = "https://lyrics.kugou.com/search".toHttpUrl().newBuilder().addQueryParameter("ver", "1")
                .addQueryParameter("man", "yes").addQueryParameter("client", "pc").addQueryParameter("hash", hash)
                .addQueryParameter("keyword", track.cleanedTitle).addQueryParameter("duration", track.durationMs.toString()).build()
            val candidates = PublicLyricsHttp.get(candidatesUrl)?.let { runCatching { JsonParser.parseString(it).asJsonObject.getAsJsonArray("candidates") }.getOrNull() } ?: continue
            for (candidateElement in candidates.take(2)) {
                val candidate = candidateElement.asJsonObject
                val id = PublicLyricsPayload.string(candidate, "id") ?: continue
                val accessKey = PublicLyricsPayload.string(candidate, "accesskey") ?: continue
                val url = "https://lyrics.kugou.com/download".toHttpUrl().newBuilder()
                    .addQueryParameter("ver", "1").addQueryParameter("client", "pc").addQueryParameter("id", id)
                    .addQueryParameter("accesskey", accessKey).addQueryParameter("fmt", "krc").addQueryParameter("charset", "utf8").build()
                PublicLyricsHttp.get(url)?.let { parsePayload(it, track) }?.let {
                    it.matchedTitle = PublicLyricsPayload.string(candidate, "song") ?: PublicLyricsPayload.string(song, "songname")
                    it.matchedArtist = PublicLyricsPayload.string(candidate, "singer") ?: PublicLyricsPayload.string(song, "singername")
                    it.matchedDuration = PublicLyricsPayload.number(song, "duration")?.toFloat() ?: 0f
                    return it
                }
            }
        }
        return null
    }

    fun parsePayload(raw: String, track: TrackMetadata = TrackMetadata()): LyricsResult? = runCatching {
        val value = JsonParser.parseString(raw).asJsonObject
        val encoded = PublicLyricsPayload.string(value, "content") ?: return null
        val decoded = decodeContent(encoded) ?: return null
        LyricsResult(syncedLyrics = decoded, providerName = getName(), matchedTitle = track.cleanedTitle, matchedArtist = track.cleanedArtist).prepareParsedLines().takeIf { it.parsedLines?.isNotEmpty() == true }
    }.getOrNull()

    internal fun decodeContent(encoded: String): String? = runCatching {
        if (encoded.length > 1_400_000) return null
        val bytes = encoded.decodeBase64()?.toByteArray() ?: return null
        if (bytes.size < 4 || String(bytes, 0, 4, Charsets.US_ASCII) != "krc1") return String(bytes, Charsets.UTF_8)
        val key = intArrayOf(0x40, 0x47, 0x61, 0x77, 0x5E, 0x32, 0x74, 0x47, 0x51, 0x36, 0x31, 0x2D, 0xCE, 0xD2, 0x6E, 0x69)
        val compressed = ByteArray(bytes.size - 4) { index -> (bytes[index + 4].toInt() xor key[index % key.size]).toByte() }
        val decoded = InflaterInputStream(ByteArrayInputStream(compressed)).use { input ->
            val output = java.io.ByteArrayOutputStream()
            val buffer = ByteArray(4096)
            var count = input.read(buffer)
            while (count >= 0) {
                require(output.size() + count <= 1_048_576)
                output.write(buffer, 0, count)
                count = input.read(buffer)
            }
            output.toString("UTF-8")
        }
        val linePattern = Regex("\\[(\\d+),(\\d+)]([^\\r\\n]*)")
        val wordPattern = Regex("<(\\d+),(\\d+),\\d+>([^<]*)")
        linePattern.replace(decoded) { line ->
            val start = line.groupValues[1].toLong()
            "[" + start + "," + line.groupValues[2] + "]" + wordPattern.replace(line.groupValues[3]) { word ->
                word.groupValues[3] + "(" + (start + word.groupValues[1].toLong()) + "," + word.groupValues[2] + ")"
            }
        }
    }.getOrNull()
}
