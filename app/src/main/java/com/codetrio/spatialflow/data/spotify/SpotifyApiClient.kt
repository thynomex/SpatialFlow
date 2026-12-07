package com.codetrio.spatialflow.data.spotify

import com.google.gson.JsonElement
import com.google.gson.JsonObject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody

@androidx.annotation.Keep
data class SpotifyApiResult<T>(
    @com.google.gson.annotations.SerializedName("value") val value: T?,
    @com.google.gson.annotations.SerializedName("etag") val etag: String? = null,
    @com.google.gson.annotations.SerializedName("notModified") val notModified: Boolean = false,
)

interface SpotifyDataSource {
    suspend fun profile(): SpotifyProfile
    suspend fun home(etag: String? = null): SpotifyApiResult<List<SpotifyHomeSection>>
    suspend fun playlists(etag: String? = null): SpotifyApiResult<List<SpotifyPlaylist>>
    suspend fun likedTracks(etag: String? = null): SpotifyApiResult<List<SpotifyTrack>>
    suspend fun playlist(id: String): SpotifyPlaylist
    suspend fun playlistTracks(id: String): List<SpotifyTrack>
    suspend fun search(query: String): List<SpotifyTrack>
}

class SpotifyApiClient(
    private val auth: SpotifyAuthManager,
    private val http: SpotifyHttpTransport = SpotifyHttp,
    private val homeQueryHash: () -> String? = { null },
) : SpotifyDataSource {
    override suspend fun profile(): SpotifyProfile = SpotifyJson.profile(request("$API/me").json())
        ?: throw SpotifyException("Spotify account details are unavailable.")

    override suspend fun playlists(etag: String?): SpotifyApiResult<List<SpotifyPlaylist>> =
        pages("$API/me/playlists?limit=50", etag, SpotifyJson::playlists)

    override suspend fun likedTracks(etag: String?): SpotifyApiResult<List<SpotifyTrack>> =
        pages("$API/me/tracks?limit=50", etag, SpotifyJson::tracks)

    override suspend fun playlist(id: String): SpotifyPlaylist {
        requireId(id)
        return SpotifyJson.playlist(request("$API/playlists/$id").json())
            ?: throw SpotifyException("This Spotify playlist is unavailable.")
    }

    override suspend fun playlistTracks(id: String): List<SpotifyTrack> {
        requireId(id)
        return pages("$API/playlists/$id/tracks?limit=100", null, SpotifyJson::tracks).value.orEmpty()
    }

    override suspend fun search(query: String): List<SpotifyTrack> {
        val url = "$API/search".toHttpUrl().newBuilder().addQueryParameter("q", query.take(250))
            .addQueryParameter("type", "track").addQueryParameter("limit", "50").build()
        return SpotifyJson.tracks(request(url.toString()).json()?.asObject()?.get("tracks")).items
    }

    override suspend fun home(etag: String?): SpotifyApiResult<List<SpotifyHomeSection>> {
        try {
            val query = JsonObject().apply {
                addProperty("operationName", "home")
                add("variables", JsonObject().apply {
                    addProperty("timeZone", java.util.TimeZone.getDefault().id)
                    addProperty("sp_t", "")
                    addProperty("facet", "")
                    addProperty("sectionItemsLimit", 12)
                })
                val hash = homeQueryHash()?.takeIf { Regex("[a-fA-F0-9]{64}").matches(it) }
                if (hash != null) add("extensions", JsonObject().apply {
                    add("persistedQuery", JsonObject().apply { addProperty("version", 1); addProperty("sha256Hash", hash) })
                })
            }
            val response = request(PATHFINDER, etag, query.toString())
            if (response.code == 304) return SpotifyApiResult(null, response.etag, true)
            val sections = SpotifyJson.home(response.json())
            if (sections.isNotEmpty()) return SpotifyApiResult(sections, response.etag)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: SpotifyException) {
            if (error.statusCode == 401) throw error
        }
        return fallbackHome()
    }

    private suspend fun fallbackHome(): SpotifyApiResult<List<SpotifyHomeSection>> = coroutineScope {
        suspend fun <T> optional(block: suspend () -> T): T? = try { block() } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            if ((error as? SpotifyException)?.statusCode == 401) throw error
            null
        }
        val userPlaylists = async { optional { playlists().value.orEmpty() } }
        val liked = async { optional { likedTracks().value.orEmpty() } }
        val featured = async { optional {
            val url = "$API/search".toHttpUrl().newBuilder().addQueryParameter("q", "chill focus")
                .addQueryParameter("type", "playlist").addQueryParameter("limit", "12").build()
            SpotifyJson.playlists(request(url.toString()).json()?.asObject()?.get("playlists")).items
        } }
        val sections = buildList {
            liked.await()?.takeIf { it.isNotEmpty() }?.let { add(SpotifyHomeSection("liked", "Your liked songs", tracks = it.take(20))) }
            userPlaylists.await()?.takeIf { it.isNotEmpty() }?.let { add(SpotifyHomeSection("library", "Your playlists", playlists = it)) }
            featured.await()?.takeIf { it.isNotEmpty() }?.let { add(SpotifyHomeSection("discover", "Focus and unwind", playlists = it)) }
        }
        if (sections.isEmpty() && userPlaylists.await() == null && liked.await() == null) {
            throw SpotifyException("Spotify home is unavailable. Your cached library is still available.")
        }
        SpotifyApiResult(sections)
    }

    private suspend fun <T> pages(url: String, etag: String?, parse: (JsonElement?) -> SpotifyPage<T>): SpotifyApiResult<List<T>> {
        val initial = request(url, etag)
        if (initial.code == 304) return SpotifyApiResult(null, initial.etag, true)
        var page = parse(initial.json())
        val items = page.items.toMutableList()
        val visited = hashSetOf(url)
        val expectedPath = url.toHttpUrl().encodedPath
        while (page.next != null && visited.size < 200) {
            val next = page.next
            val parsed = next.toHttpUrl()
            if (parsed.host != "api.spotify.com" || parsed.encodedPath != expectedPath || !visited.add(next)) break
            SpotifyHttp.requireAllowedUrl(next)
            page = parse(request(next).json())
            items.addAll(page.items)
        }
        return SpotifyApiResult(items.toList(), if (visited.size == 1) initial.etag else null)
    }

    private suspend fun request(url: String, etag: String? = null, body: String? = null): SpotifyHttpResponse {
        SpotifyHttp.requireAllowedUrl(url)
        val revision = auth.sessionRevision
        var token = auth.requireAccessToken()
        repeat(2) { attempt ->
            if (revision != auth.sessionRevision) throw CancellationException("Spotify session changed")
            val request = Request.Builder().url(url).header("Authorization", "Bearer $token")
                .header("Accept", "application/json").apply {
                    if (etag != null) header("If-None-Match", etag)
                    if (body != null) post(body.toRequestBody("application/json".toMediaType()))
                }.build()
            val response = http.execute(request)
            if (response.code == 401 && attempt == 0) {
                token = if (auth.peekSession()?.accessToken != token) auth.requireAccessToken() else auth.requireAccessToken(true)
            } else {
                when (response.code) {
                    in 200..299, 304 -> return response
                    401 -> throw SpotifyException("Spotify login expired. Sign in again.", 401)
                    403 -> throw SpotifyException("Spotify denied access to this library. Try a new bearer token with library access.", 403)
                    429 -> throw SpotifyException("Spotify is rate limiting requests. Please try again later.", 429)
                    else -> throw SpotifyException("Spotify is temporarily unavailable. Try again.", response.code)
                }
            }
        }
        throw SpotifyException("Spotify login expired. Sign in again.", 401)
    }

    private fun SpotifyHttpResponse.json(): JsonElement? = SpotifyJson.parse(body)
        ?: throw SpotifyException("Spotify returned an unreadable response.")
    private fun JsonElement.asObject(): JsonObject? = takeIf { isJsonObject }?.asJsonObject
    private fun requireId(id: String) { require(Regex("[A-Za-z0-9]{1,128}").matches(id)) }

    companion object {
        const val API = "https://api.spotify.com/v1"
        const val PATHFINDER = "https://api-partner.spotify.com/pathfinder/v2/query"
    }
}
