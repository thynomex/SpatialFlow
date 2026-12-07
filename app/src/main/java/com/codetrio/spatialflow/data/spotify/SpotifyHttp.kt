package com.codetrio.spatialflow.data.spotify

import com.codetrio.spatialflow.data.innertube.SharedHttpClients
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.suspendCancellableCoroutine
import okhttp3.Call
import okhttp3.Callback
import okhttp3.Request
import okhttp3.Response
import java.io.ByteArrayOutputStream
import java.io.IOException

@androidx.annotation.Keep
data class SpotifyHttpResponse(
    @com.google.gson.annotations.SerializedName("code") val code: Int,
    @com.google.gson.annotations.SerializedName("body") val body: String,
    @com.google.gson.annotations.SerializedName("etag") val etag: String? = null,
) {
    override fun toString(): String = "SpotifyHttpResponse(code=$code, body=redacted)"
}

fun interface SpotifyHttpTransport {
    suspend fun execute(request: Request): SpotifyHttpResponse
}

object SpotifyHttp : SpotifyHttpTransport {
    internal val client by lazy {
        SharedHttpClients.api.newBuilder().followRedirects(false).followSslRedirects(false).build()
    }

    override suspend fun execute(request: Request): SpotifyHttpResponse {
        requireAllowedUrl(request.url.toString())
        return client.newCall(request).awaitSpotifyResponse()
    }

    fun requireAllowedUrl(value: String) {
        val url = okhttp3.HttpUrl.Companion.run { value.toHttpUrl() }
        require(url.scheme == "https" && url.port == 443 && url.username.isEmpty() && url.password.isEmpty())
        val allowed = when (url.host) {
            "open.spotify.com" -> url.encodedPath in setOf("/api/token", "/api/server-time")
            "api-partner.spotify.com" -> url.encodedPath == "/pathfinder/v2/query"
            "api.spotify.com" -> url.encodedPath in setOf("/v1/me", "/v1/me/playlists", "/v1/me/tracks", "/v1/search") ||
                Regex("/v1/playlists/[A-Za-z0-9]+(/tracks)?").matches(url.encodedPath)
            else -> false
        }
        require(allowed) { "Unsupported Spotify endpoint" }
    }
}

internal suspend fun Call.awaitSpotifyResponse(): SpotifyHttpResponse = suspendCancellableCoroutine { continuation ->
    continuation.invokeOnCancellation { cancel() }
    enqueue(object : Callback {
        @Suppress("PARAMETER_NAME_CHANGED_ON_OVERRIDE")
        override fun onFailure(call: Call, error: IOException) {
            if (continuation.isActive) continuation.resumeWith(Result.failure(error))
        }

        override fun onResponse(call: Call, response: Response) {
            val result = runCatching {
                response.use { current ->
                    val output = ByteArrayOutputStream()
                    current.body.byteStream().use { input ->
                        val buffer = ByteArray(8192)
                        while (continuation.isActive) {
                            val count = input.read(buffer)
                            if (count < 0) break
                            if (output.size() + count > 4 * 1024 * 1024) throw IOException("Spotify response is too large")
                            output.write(buffer, 0, count)
                        }
                    }
                    SpotifyHttpResponse(current.code, output.toString(Charsets.UTF_8.name()), current.header("ETag"))
                }
            }
            if (continuation.isActive) continuation.resumeWith(result)
        }
    })
}

class SpotifyException(message: String, val statusCode: Int? = null) : IOException(message)

internal fun spotifyError(error: Throwable): String = when (error) {
    is SpotifyException -> error.message ?: "Spotify is unavailable. Try again."
    is IllegalArgumentException -> "Check the Spotify cookie or bearer token and try again."
    else -> "Spotify could not be reached. Check your connection and try again."
}

internal suspend fun <T> spotifyResult(block: suspend () -> T): Result<T> = try {
    Result.success(block())
} catch (cancelled: CancellationException) {
    throw cancelled
} catch (error: Exception) {
    Result.failure(error)
}
