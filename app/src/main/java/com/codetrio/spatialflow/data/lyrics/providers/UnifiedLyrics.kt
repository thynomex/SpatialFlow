package com.codetrio.spatialflow.data.lyrics.providers

import android.content.Context
import android.util.AtomicFile
import com.codetrio.spatialflow.data.lastfm.AndroidCredentialCipher
import com.codetrio.spatialflow.data.lyrics.LyricsFileFormat
import com.codetrio.spatialflow.data.lyrics.LyricsResult
import com.codetrio.spatialflow.data.lyrics.TrackMetadata
import com.google.gson.JsonParser
import okhttp3.FormBody
import okhttp3.Request
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.FutureTask

internal object UnifiedLyricsAccess {
    private val cipher = AndroidCredentialCipher("spatialflow.betterlyrics.v1", "betterlyrics.api.v2")
    private fun file(context: Context) = AtomicFile(File(context.noBackupFilesDir, "betterlyrics_token.v1"))

    @Synchronized fun read(context: Context): String? = runCatching {
        val file = file(context)
        if (file.baseFile.exists()) cipher.decrypt(file.readFully()).decodeToString() else null
    }.getOrNull()

    @Synchronized fun write(context: Context, token: String) {
        val file = file(context)
        if (token.isBlank()) { file.delete(); return }
        val trimmed = token.trim()
        require(trimmed.length in 1..8192 && trimmed.none(Char::isWhitespace)) { "Enter a valid BetterLyrics token" }
        val bytes = cipher.encrypt(trimmed.encodeToByteArray())
        val out = file.startWrite()
        try { out.write(bytes); file.finishWrite(out) }
        catch (failure: Throwable) { file.failWrite(out); throw failure }
    }
}

/** One SSE query supplies all four sources. Worker threads share both the HTTP call and the parsed response. */
internal class UnifiedLyrics(private val context: Context) {
    enum class Source(val label: String, val order: Int) {
        PORTATO("Better Lyrics Portato", 4), MUSIXMATCH("Musixmatch", 5),
        GOLYRICS("Better Lyrics", 6), LEGATO("Better Lyrics Legato", 7)
    }
    private val requests = ConcurrentHashMap<String, FutureTask<Map<Source, String>>>()
    private val cache = object : LinkedHashMap<String, Map<Source, String>>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Map<Source, String>>?) = size > 24
    }

    fun provider(source: Source): LyricsProvider = object : LyricsProvider {
        override fun getName() = source.label
        override fun getPriority() = source.order
        override fun search(track: TrackMetadata): LyricsResult? {
            val key = track.videoId?.takeIf(String::isNotBlank) ?: track.getCacheKey()
            val text = synchronized(cache) { cache[key] } ?: fetch(key, track)
            return text[source]?.let {
                LyricsResult(syncedLyrics = it, providerName = source.label, matchedTitle = track.cleanedTitle, matchedArtist = track.cleanedArtist)
                    .prepareParsedLines()
            }
        }
    }

    private fun fetch(key: String, track: TrackMetadata): Map<Source, String> {
        val task = FutureTask {
            val token = UnifiedLyricsAccess.read(context) ?: return@FutureTask emptyMap()
            val body = FormBody.Builder().add("token", token).add("song", track.cleanedTitle).add("artist", track.cleanedArtist)
                .add("videoId", track.videoId.orEmpty()).add("duration", (track.durationMs / 1000).toString())
                .add("alwaysFetchMetadata", "false").apply { if (track.album.isNotBlank()) add("album", track.album) }.build()
            val request = Request.Builder().url("https://lyrics.api.dacubeking.com/v2/lyrics")
                .header("Accept", "text/event-stream").post(body).build()
            PublicLyricsHttp.execute(request)?.let(::parseStream).orEmpty().also {
                if (it.isNotEmpty()) synchronized(cache) { cache[key] = it }
            }
        }
        val shared = requests.putIfAbsent(key, task)
        if (shared != null) return shared.get()
        return try { task.run(); task.get() } finally { requests.remove(key, task) }
    }

    internal fun parseStream(raw: String): Map<Source, String> = buildMap {
        for (block in raw.replace("\r\n", "\n").split("\n\n")) {
            val lines = block.lines()
            if (lines.none { it.startsWith("event:") && it.substringAfter(':').trim() == "provider" }) continue
            val data = lines.filter { it.startsWith("data:") }.joinToString("\n") { it.substringAfter(':').trimStart() }
            val envelope = runCatching { JsonParser.parseString(data).asJsonObject }.getOrNull() ?: continue
            val results = envelope.get("results")?.takeIf { it.isJsonObject }?.asJsonObject ?: continue
            val source = when (PublicLyricsPayload.string(envelope, "provider")) {
                "qq" -> Source.PORTATO
                "musixmatch" -> Source.MUSIXMATCH
                "golyrics" -> Source.GOLYRICS
                "kugou" -> Source.LEGATO
                else -> continue
            }
            val lyrics = PublicLyricsPayload.string(results, "wordByWord", "synced", "lyrics") ?: continue
            put(source, if (lyrics.trimStart().startsWith("{")) LyricsFileFormat.unwrapJson(lyrics) ?: continue else lyrics)
        }
    }
}
