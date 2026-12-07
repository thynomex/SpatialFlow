package com.codetrio.spatialflow.data.lyrics.providers

import com.codetrio.spatialflow.data.innertube.SharedHttpClients
import com.codetrio.spatialflow.data.lyrics.LyricsResult
import com.codetrio.spatialflow.data.lyrics.TrackMetadata
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.Request
import java.io.IOException
import java.util.concurrent.TimeUnit

class YouLyPlusProvider internal constructor(private val request: (HttpUrl) -> MirrorResponse) : LyricsProvider {
    constructor() : this(::fetch)
    internal data class MirrorResponse(val code: Int, val body: String?)
    override fun getName(): String = "YouLyPlus"
    override fun getPriority(): Int = 10
    override fun search(track: TrackMetadata): LyricsResult? {
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(4)
        for (mirror in MIRRORS) {
            if (Thread.currentThread().isInterrupted || System.nanoTime() >= deadline) return null
            val url = (mirror + "v1/lyrics/get").toHttpUrl().newBuilder()
                .addQueryParameter("title", track.cleanedTitle)
                .addQueryParameter("artist", track.cleanedArtist)
                .addQueryParameter("album", track.album)
                .addQueryParameter("duration", (track.durationMs / 1000.0).toString()).build()
            try {
                val response = request(url)
                if (response.code in 500..599) continue
                return if (response.code in 200..299) response.body?.let { parsePayload(it, track) } else null
            } catch (_: IOException) {
                if (Thread.currentThread().isInterrupted) return null
            }
        }
        return null
    }
    fun parsePayload(raw: String, track: TrackMetadata = TrackMetadata()): LyricsResult? = PublicLyricsPayload.parse(raw, getName(), track)
    companion object {
        internal val MIRRORS = listOf("https://lyricsplus.prjktla.workers.dev/", "https://lyricsplus.atomix.one/",
            "https://lyricsplus.binimum.org/", "https://lyricsplus.prjktla.my.id/")
        private fun fetch(url: HttpUrl): MirrorResponse {
            val call = SharedHttpClients.api.newCall(Request.Builder().url(url).build())
            call.timeout().timeout(900, TimeUnit.MILLISECONDS)
            return call.execute().use { response ->
                if (!response.isSuccessful) MirrorResponse(response.code, null) else {
                    val source = response.body.source()
                    MirrorResponse(response.code, if (source.request(1_048_577L)) null else source.readUtf8())
                }
            }
        }
    }
}
