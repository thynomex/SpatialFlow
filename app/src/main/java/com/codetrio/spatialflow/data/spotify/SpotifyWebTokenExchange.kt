package com.codetrio.spatialflow.data.spotify

import com.google.gson.JsonParser
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.Request
import java.nio.ByteBuffer
import java.util.Locale
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

class SpotifyTransportToken(val accessToken: String, val expirationMs: Long, val clientId: String? = null) {
    override fun toString(): String = "SpotifyTransportToken(redacted)"
}

fun interface SpotifyTokenExchange {
    suspend fun exchange(spDc: String): SpotifyTransportToken
}

class SpotifyTotpParameters(val secret: ByteArray, val version: Int) {
    init { require(secret.isNotEmpty() && version > 0) }
    override fun toString(): String = "SpotifyTotpParameters(redacted)"
}

class SpotifyWebTokenExchange(
    private val http: SpotifyHttpTransport = SpotifyHttp,
    private val parameters: suspend () -> SpotifyTotpParameters? = { null },
) : SpotifyTokenExchange {
    override suspend fun exchange(spDc: String): SpotifyTransportToken {
        SpotifyCredential.extractCookie("sp_dc=$spDc")
        val timeResponse = http.execute(Request.Builder().url(SERVER_TIME_URL).build())
        if (timeResponse.code !in 200..299) throw SpotifyException("Spotify server time is unavailable. Try again or paste a bearer token.")
        val serverTime = try {
            JsonParser.parseString(timeResponse.body).asJsonObject.get("serverTime").asLong.takeIf { it > 0 }
        } catch (_: Exception) { null } ?: throw SpotifyException(PARAMETERS_CHANGED)
        val config = parameters()
        val url = TOKEN_URL.toHttpUrl().newBuilder().apply {
            if (config != null) {
                val seconds = if (serverTime > 10_000_000_000L) serverTime / 1000 else serverTime
                val code = totp(config.secret, seconds)
                addQueryParameter("totp", code)
                addQueryParameter("totpServer", code)
                addQueryParameter("totpVer", config.version.toString())
                addQueryParameter("sTime", seconds.toString())
            }
        }.build()
        val response = http.execute(Request.Builder().url(url).header("Cookie", "sp_dc=$spDc")
            .header("Accept", "application/json").build())
        if (response.code !in 200..299) throw SpotifyException(PARAMETERS_CHANGED, response.code)
        return try {
            val root = JsonParser.parseString(response.body).asJsonObject
            if (root.get("isAnonymous")?.asBoolean == true) throw IllegalArgumentException()
            SpotifyTransportToken(
                SpotifyCredential.validateBearer(root.get("accessToken").asString),
                root.get("accessTokenExpirationTimestampMs").asLong.also { require(it > 0) },
                root.get("clientId")?.takeUnless { it.isJsonNull }?.asString,
            )
        } catch (_: Exception) {
            throw SpotifyException(PARAMETERS_CHANGED, 401)
        }
    }

    companion object {
        const val LOGIN_URL = "https://accounts.spotify.com/login?continue=https%3A%2F%2Fopen.spotify.com%2F"
        const val SERVER_TIME_URL = "https://open.spotify.com/api/server-time"
        const val TOKEN_URL = "https://open.spotify.com/api/token?reason=transport&productType=web-player"
        const val PARAMETERS_CHANGED = "Spotify web login needs updated transport parameters. Paste a current bearer token in Manual login, or try signing in again."

        fun totp(secret: ByteArray, serverTimeSeconds: Long): String {
            require(secret.isNotEmpty() && serverTimeSeconds >= 0)
            val mac = Mac.getInstance("HmacSHA1").apply { init(SecretKeySpec(secret, "HmacSHA1")) }
            val digest = mac.doFinal(ByteBuffer.allocate(8).putLong(serverTimeSeconds / 30).array())
            val offset = digest.last().toInt() and 15
            val binary = ((digest[offset].toInt() and 127) shl 24) or
                ((digest[offset + 1].toInt() and 255) shl 16) or
                ((digest[offset + 2].toInt() and 255) shl 8) or (digest[offset + 3].toInt() and 255)
            return String.format(Locale.ROOT, "%06d", binary % 1_000_000)
        }
    }
}
