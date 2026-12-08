package com.codetrio.spatialflow.data.lastfm

import android.util.LruCache
import com.codetrio.spatialflow.data.innertube.SharedHttpClients
import com.google.gson.JsonParser
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.Request
import java.io.IOException

internal object LastFmArtwork {
    private val cache = LruCache<String, String>(256)
    private val slots = Semaphore(3)
    suspend fun resolve(track: LastFmTrack): String? = withContext(Dispatchers.IO) {
        val key = "${track.artist}\n${track.name}"
        slots.withPermit {
            cache.get(key)?.let { return@withPermit it.ifEmpty { null } }
            val url = "https://itunes.apple.com/search".toHttpUrl().newBuilder().addQueryParameter("entity", "song")
                .addQueryParameter("limit", "1").addQueryParameter("term", "${track.artist} ${track.name}").build()
            try {
                SharedHttpClients.api.newCall(Request.Builder().url(url).build()).execute().use { response ->
                    if (!response.isSuccessful) return@withPermit null
                    val result = response.body.charStream().use(JsonParser::parseReader).asJsonObject.getAsJsonArray("results")?.firstOrNull()
                    val image = result?.asJsonObject?.get("artworkUrl100")?.asString?.takeIf { it.startsWith("https://") }?.replace("100x100", "600x600")
                    cache.put(key, image.orEmpty())
                    image
                }
            } catch (_: IOException) { null }
            catch (_: RuntimeException) { null }
        }
    }
}
