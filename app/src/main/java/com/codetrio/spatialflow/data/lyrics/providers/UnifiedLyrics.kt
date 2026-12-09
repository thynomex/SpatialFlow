package com.codetrio.spatialflow.data.lyrics.providers

import android.content.Context
import android.content.SharedPreferences
import android.os.Looper
import android.util.AtomicFile
import android.util.Log
import com.codetrio.spatialflow.data.lastfm.AndroidCredentialCipher
import com.codetrio.spatialflow.data.lyrics.LyricsFileFormat
import com.codetrio.spatialflow.data.lyrics.LyricsResult
import com.codetrio.spatialflow.data.lyrics.TrackMetadata
import com.codetrio.spatialflow.data.lyrics.security.BetterLyricsTokenManager
import com.google.gson.JsonParser
import okhttp3.FormBody
import okhttp3.Request
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.FutureTask

internal object UnifiedLyricsAccess {
    private const val TAG = "UnifiedLyricsAccess"
    private const val LEGACY_PREFS = "BetterLyricsSecurity"
    private const val LEGACY_JWT = "unified_jwt_token"
    private const val LEGACY_EXPIRY = "unified_jwt_expires_at"
    private val cipher = AndroidCredentialCipher("spatialflow.betterlyrics.v1", "betterlyrics.api.v2")
    private fun file(context: Context) = AtomicFile(File(context.noBackupFilesDir, "betterlyrics_token.v1"))

    private fun readVault(file: AtomicFile): String? = try {
        cipher.decrypt(file.readFully()).decodeToString()
    } catch (_: Exception) {
        null
    }

    @Synchronized fun migrate(context: Context) {
        try {
            val prefs = context.getSharedPreferences(LEGACY_PREFS, Context.MODE_PRIVATE)
            val legacy = prefs.all
            if (LEGACY_JWT !in legacy && LEGACY_EXPIRY !in legacy) return
            try {
                val token = legacy[LEGACY_JWT] as? String
                val now = System.currentTimeMillis() / 1000
                if (token != null && (legacy[LEGACY_EXPIRY] as? Long ?: 0L) > now &&
                    BetterLyricsTokenManager.isCurrentJwt(token, now)) {
                    val vault = file(context)
                    if (readVault(vault)?.let { BetterLyricsTokenManager.isUsable(it, now) } != true) writeVault(vault, token)
                }
            } catch (_: Exception) {
                Log.w(TAG, "Could not migrate the BetterLyrics token into secure storage")
            }
            clearLegacy(prefs)
        } catch (_: Exception) {
            val removed = try { context.deleteSharedPreferences(LEGACY_PREFS) } catch (_: Exception) { false }
            if (!removed) Log.w(TAG, "Could not remove old BetterLyrics preferences")
        }
    }

    @Synchronized fun read(context: Context): String? = runCatching {
        migrate(context)
        readVault(file(context))?.takeIf { BetterLyricsTokenManager.isUsable(it) }
    }.getOrNull()

    @Synchronized fun write(context: Context, token: String) {
        val trimmed = token.trim()
        require(trimmed.isEmpty() || BetterLyricsTokenManager.isUsable(trimmed)) { "Enter a valid, unexpired BetterLyrics token" }
        val legacy = context.getSharedPreferences(LEGACY_PREFS, Context.MODE_PRIVATE)
        val vault = file(context)
        if (trimmed.isNotEmpty()) writeVault(vault, trimmed)
        clearLegacy(legacy)
        if (trimmed.isEmpty()) vault.delete()
    }

    private fun clearLegacy(prefs: SharedPreferences) {
        if (prefs.contains(LEGACY_JWT) || prefs.contains(LEGACY_EXPIRY)) {
            check(prefs.edit().remove(LEGACY_JWT).remove(LEGACY_EXPIRY).commit()) { "Could not clear old BetterLyrics credentials" }
        }
    }

    private fun writeVault(file: AtomicFile, token: String) {
        val bytes = cipher.encrypt(token.encodeToByteArray())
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
        if (Looper.myLooper() == Looper.getMainLooper()) return emptyMap()
        val task = FutureTask {
            val token = UnifiedLyricsAccess.read(context) ?: return@FutureTask emptyMap()
            val body = FormBody.Builder().add("token", token).add("song", track.cleanedTitle).add("artist", track.cleanedArtist)
                .add("videoId", track.videoId.orEmpty()).add("duration", (track.durationMs / 1000).toString())
                .add("alwaysFetchMetadata", "false").apply { if (track.album.isNotBlank()) add("album", track.album) }.build()
            val request = Request.Builder().url("${BetterLyricsTokenManager.ORIGIN}/v2/lyrics")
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
