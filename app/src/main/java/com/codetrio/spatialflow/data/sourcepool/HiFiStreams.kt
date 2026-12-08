package com.codetrio.spatialflow.data.sourcepool

import android.content.Context
import android.util.Base64
import com.codetrio.spatialflow.BuildConfig
import com.codetrio.spatialflow.data.deezer.DeezerAudioProvider
import com.codetrio.spatialflow.data.innertube.SharedHttpClients
import com.codetrio.spatialflow.data.innertube.InnerTubeHttpException
import com.codetrio.spatialflow.data.innertube.StreamData
import com.codetrio.spatialflow.data.innertube.awaitResponseText
import com.codetrio.spatialflow.model.SongItem
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.security.MessageDigest
import java.util.concurrent.TimeUnit

internal enum class HiFiProvider(val id: String, val label: String) {
    QOBUZ("qobuz", "Qobuz"), SAAVN("saavn", "JioSaavn"), TIDAL("tidal", "TIDAL"), DEEZER("deezer", "Deezer"), KOUZU("kouzu", "Kouzu MLS");

    companion object {
        fun ordered(raw: String?): List<HiFiProvider> {
            val saved = raw.orEmpty().split(',').mapNotNull { id ->
                entries.find { it.id == id.trim().lowercase() || id == "mls" && it == KOUZU }
            }
            return (saved + entries).distinct()
        }
    }
}

internal object HiFiStreams {
    private val client = SharedHttpClients.api.newBuilder().followRedirects(false).followSslRedirects(false)
        .callTimeout(4, TimeUnit.SECONDS).build()
    private val failed = object : LinkedHashMap<String, Long>(32, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Long>?) = size > 64
    }
    private val recent = object : LinkedHashMap<String, String>(32, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, String>?) = size > 64
    }
    private val mlsRequests = object : LinkedHashMap<String, Long>(64, .75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Long>?) = size > 256
    }
    @Synchronized fun providerFor(url: String): String? = recent[url]
    @Synchronized fun rejectIfResolved(url: String): Boolean {
        if (recent.remove(url) == null) return false
        failed[url] = System.currentTimeMillis() + 5 * 60_000L
        return true
    }
    @Synchronized private fun usable(url: String) = (failed[url] ?: 0) <= System.currentTimeMillis()

    /** Each provider checks the user's own entitlement. Only complete, directly playable media URLs leave this layer. */
    suspend fun resolve(context: Context, song: SongItem, losslessOnly: Boolean = false): StreamData? = withContext(Dispatchers.IO) {
        val prefs = context.getSharedPreferences("AppSettings", Context.MODE_PRIVATE)
        if (prefs.getBoolean("offline_only_mode", false) || prefs.getBoolean("data_saver", false) ||
            !losslessOnly && (!prefs.getBoolean("source_pool_lossless_streaming", true) || prefs.getBoolean("force_opus", false))) return@withContext null
        val disabled = prefs.getStringSet("lossless_disabled_providers", emptySet()).orEmpty()
        val order = HiFiProvider.ordered(prefs.getString("lossless_priority_order", null))
            .filter { it.id !in disabled && !(losslessOnly && it == HiFiProvider.SAAVN) }
        coroutineScope {
            val jobs = order.map { provider -> async {
                try {
                    withTimeoutOrNull(4_000L) {
                        when (provider) {
                            HiFiProvider.KOUZU -> mls(song)
                            HiFiProvider.SAAVN -> saavn(song)
                            HiFiProvider.TIDAL -> tidal(context, song)
                            HiFiProvider.QOBUZ -> qobuz(context, song)
                            HiFiProvider.DEEZER -> deezer(context, song)
                        }
                    }?.takeIf { usable(it.url) && (!losslessOnly || it.mimeType == "audio/flac") }
                } catch (cancelled: CancellationException) { throw cancelled } catch (_: Exception) { null }
            } }
            try {
                jobs.firstNotNullOfOrNull { it.await() }?.also { synchronized(this@HiFiStreams) { recent[it.url] = it.audioQuality.orEmpty() } }
            } finally { jobs.forEach { it.cancel() } }
        }
    }

    private suspend fun json(endpoint: String, params: Map<String, String>, headers: Map<String, String> = emptyMap()): JSONObject {
        val url = endpoint.toHttpUrl().newBuilder().apply { params.forEach { (key, value) -> addQueryParameter(key, value) } }.build()
        val request = Request.Builder().url(url).header("Accept", "application/json").apply { headers.forEach { (key, value) -> header(key, value) } }
        return JSONObject(client.newCall(request.build()).awaitResponseText())
    }

    private fun stream(value: String?, mime: String, codec: String, provider: String, rate: Int = 0, size: Long? = null): StreamData? {
        val url = value?.toHttpUrlOrNull() ?: return null
        if (!url.isHttps || url.username.isNotEmpty() || url.password.isNotEmpty() || !url.host.contains('.') ||
            url.encodedPath.endsWith(".mpd", true) || url.encodedPath.endsWith(".m3u8", true)) return null
        return StreamData(url.toString(), mime, rate, size, provider, codec = codec, isProgressive = true)
    }

    private data class Candidate(val json: JSONObject, val title: String, val artist: String, val durationSec: Long)
    private fun best(song: SongItem, items: JSONArray?, candidate: (JSONObject) -> Candidate?): JSONObject? {
        var bestScore = TrackMatching.MIN_MATCH_SCORE - 1
        var winner: JSONObject? = null
        for (index in 0 until minOf(items?.length() ?: 0, 30)) {
            val item = items?.optJSONObject(index)?.let(candidate) ?: continue
            val score = TrackMatching.score(song.title, listOf(song.artist), item.title, item.artist,
                song.duration.takeIf { it > 0 }, item.durationSec.takeIf { it > 0 }?.times(1000))
            if (score > bestScore) { winner = item.json; bestScore = score }
        }
        return winner
    }

    private suspend fun mls(song: SongItem): StreamData? {
        val id = song.videoId?.takeIf { it.isNotBlank() } ?: return null
        val response = try { json("https://mls.kouzu.in/api/stream", mapOf("id" to id)) }
        catch (e: InnerTubeHttpException) { if (e.statusCode == 404) null else throw e }
        stream(response?.optString("lossless"), "audio/flac", "flac", "Kouzu MLS")?.let { return it }
        val now = System.currentTimeMillis()
        val enqueue = synchronized(mlsRequests) {
            val eligible = (mlsRequests[id] ?: 0L) <= now
            if (eligible) mlsRequests[id] = now + 30 * 60_000L
            eligible
        }
        if (enqueue) {
            val url = "https://mls.kouzu.in/api/stream/add".toHttpUrl().newBuilder().addQueryParameter("id", id).build()
            client.newCall(Request.Builder().url(url).build()).awaitResponseText()
        }
        return null
    }

    private suspend fun saavn(song: SongItem): StreamData? {
        val endpoint = "https://www.jiosaavn.com/api.php"
        val base = mapOf("_format" to "json", "_marker" to "0", "api_version" to "4", "ctx" to "android")
        val results = json(endpoint, base + mapOf("__call" to "search.getResults", "q" to "${song.title} ${song.artist}", "n" to "10"))
        val track = best(song, results.optJSONArray("results")) { item ->
            val info = item.optJSONObject("more_info") ?: return@best null
            val rights = info.optJSONObject("rights")
            if (info.optString("drm") == "1" || info.optString("is_pro_only") == "1" ||
                rights?.optString("code") == "1" || rights?.optString("reason")?.contains("pro only", true) == true ||
                info.optString("encrypted_media_url").isBlank()) return@best null
            val artist = info.optJSONObject("artistMap")?.optJSONArray("primary_artists")?.optJSONObject(0)?.optString("name")
                ?: info.optString("singers").ifBlank { item.optString("subtitle") }
            Candidate(item, item.optString("title"), artist, info.optLong("duration"))
        }?.optJSONObject("more_info") ?: return null
        // Ask Saavn for a playback URL in the user's region and the bitrate it advertises.
        val rate = if (track.optString("320kbps") == "true" || track.optString("320kbps") == "1") 320 else 160
        val auth = json(endpoint, base + mapOf("__call" to "song.generateAuthToken",
            "url" to track.optString("encrypted_media_url"), "bitrate" to rate.toString()))
        return stream(auth.optString("auth_url"), "audio/mp4", "aac", "JioSaavn", rate * 1000)
    }

    private suspend fun tidal(context: Context, song: SongItem): StreamData? {
        val account = TidalDeviceAuth.current(context) ?: return null
        val api = "https://api.tidal.com/v1"
        val headers = mapOf("Authorization" to "Bearer " + account.getString("access_token"))
        val matches = json("$api/search/tracks", mapOf("countryCode" to account.optString("country", "US"),
            "query" to "${song.title} ${song.artist}", "limit" to "10"), headers)
        val track = best(song, matches.optJSONArray("items")) { Candidate(it, it.optString("title"),
            it.optJSONObject("artist")?.optString("name").orEmpty(), it.optLong("duration")) } ?: return null
        for (quality in listOf("HI_RES_LOSSLESS", "HI_RES", "LOSSLESS")) {
            val response = try { json("$api/tracks/${track.getLong("id")}/playbackinfopostpaywall",
                mapOf("audioquality" to quality, "playbackmode" to "STREAM", "assetpresentation" to "FULL"), headers)
            } catch (cancelled: CancellationException) { throw cancelled } catch (_: Exception) { continue }
            val manifest = response.optString("manifest").takeIf { it.length in 1..131072 }?.let {
                val text = String(Base64.decode(it, Base64.DEFAULT), Charsets.UTF_8)
                if (text.trimStart().startsWith("{")) JSONObject(text) else null
            }
            if (manifest != null && !manifest.optString("encryptionType", "NONE").equals("NONE", true)) continue
            val value = manifest?.optJSONArray("urls")?.optString(0) ?: response.optString("url")
            val actualQuality = response.optString("audioQuality", quality)
            val flac = manifest?.let { it.optString("codecs").contains("flac", true) || it.optString("mimeType").contains("flac", true) }
                ?: (actualQuality.contains("LOSSLESS") || actualQuality == "HI_RES")
            stream(value, if (flac) "audio/flac" else "audio/mp4", if (flac) "flac" else "aac", "TIDAL")?.let { return it }
        }
        return null
    }

    private suspend fun qobuz(context: Context, song: SongItem): StreamData? {
        if (BuildConfig.QOBUZ_APP_ID.isBlank() || BuildConfig.QOBUZ_APP_SECRET.isBlank()) return null
        val token = AudioProviderAccounts.read(context, "qobuz")?.optString("token") ?: return null
        val headers = mapOf("X-App-Id" to BuildConfig.QOBUZ_APP_ID, "X-User-Auth-Token" to token)
        val api = "https://www.qobuz.com/api.json/0.2"
        val matches = json("$api/track/search", mapOf("query" to "${song.title} ${song.artist}", "limit" to "10"), headers)
        val track = best(song, matches.optJSONObject("tracks")?.optJSONArray("items")) {
            if (!it.optBoolean("streamable", true)) null else Candidate(it, it.optString("title"),
                it.optJSONObject("performer")?.optString("name").orEmpty(), it.optLong("duration"))
        } ?: return null
        val id = track.getLong("id").toString()
        for (tier in listOf("27", "7", "6")) {
            val timestamp = (System.currentTimeMillis() / 1000).toString()
            val source = "trackgetFileUrlformat_id${tier}intentstreamtrack_id$id$timestamp${BuildConfig.QOBUZ_APP_SECRET}"
            val signature = MessageDigest.getInstance("MD5").digest(source.toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it) }
            val response = try { json("$api/track/getFileUrl", mapOf("format_id" to tier, "track_id" to id,
                "intent" to "stream", "request_ts" to timestamp, "request_sig" to signature), headers)
            } catch (cancelled: CancellationException) { throw cancelled } catch (_: Exception) { continue }
            if (response.optBoolean("sample", false) || !response.optString("mime_type", "audio/flac").contains("flac", true)) continue
            stream(response.optString("url"), "audio/flac", "flac", "Qobuz")?.let { return it }
        }
        return null
    }

    private fun deezer(context: Context, song: SongItem): StreamData? {
        val arl = AudioProviderAccounts.read(context, "deezer")?.optString("token") ?: return null
        val match = DeezerAudioProvider.resolve(song.title, song.artist, song.duration.takeIf { it > 0 }?.div(1000), arl) ?: return null
        return stream(match.uri, match.mimeType, match.codecs, "Deezer", size = match.contentLength)
    }
}
