package com.codetrio.spatialflow.data.spotify

import com.google.gson.JsonParser
import kotlinx.coroutines.CancellationException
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
    suspend fun exchange(spDc: String, spKey: String?): SpotifyTransportToken = exchange(spDc)
}

class SpotifyTotpParameters(val secret: ByteArray, val version: Int) {
    init { require(secret.isNotEmpty() && version > 0) }
    override fun toString(): String = "SpotifyTotpParameters(redacted)"
}

class SpotifyWebTokenExchange(
    private val http: SpotifyHttpTransport = SpotifyHttp,
    private val clock: () -> Long = System::currentTimeMillis,
    private val onTotpRejected: (() -> Unit)? = null,
    private val parameters: suspend () -> SpotifyTotpParameters? = { null },
) : SpotifyTokenExchange {
    override suspend fun exchange(spDc: String): SpotifyTransportToken = exchange(spDc, null)

    override suspend fun exchange(spDc: String, spKey: String?): SpotifyTransportToken {
        SpotifyCredential.extractCookie("sp_dc=$spDc")
        val validatedSpKey = spKey?.takeIf { it.isNotBlank() }?.let(SpotifyCredential::validateCookieValue)
        val serverTime = try {
            val timeResponse = http.execute(
                Request.Builder()
                    .url(SERVER_TIME_URL)
                    .header("User-Agent", WEB_PLAYER_USER_AGENT)
                    .header("Accept", ACCEPT_HEADER)
                    .header("Accept-Language", "en")
                    .build()
            )
            if (timeResponse.code in 200..299) {
                JsonParser.parseString(timeResponse.body).asJsonObject.get("serverTime")?.asLong?.takeIf { it > 0 }
            } else null
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            null
        } ?: (clock() / 1000L).coerceAtLeast(0L)
        val seconds = if (serverTime > 10_000_000_000L) serverTime / 1000 else serverTime
        val cookieHeader = if (validatedSpKey != null) "sp_dc=$spDc; sp_key=$validatedSpKey" else "sp_dc=$spDc"

        var finalResponse: SpotifyHttpResponse? = null
        for (attempt in 0..1) {
            val config = parameters()
            val url = TOKEN_URL.toHttpUrl().newBuilder().apply {
                if (config != null) {
                    val code = totp(config.secret, seconds)
                    addQueryParameter("totp", code)
                    addQueryParameter("totpServer", code)
                    addQueryParameter("totpVer", config.version.toString())
                    addQueryParameter("sTime", seconds.toString())
                }
            }.build()
            val response = http.execute(
                Request.Builder()
                    .url(url)
                    .header("Cookie", cookieHeader)
                    .header("User-Agent", WEB_PLAYER_USER_AGENT)
                    .header("Accept", ACCEPT_HEADER)
                    .header("Accept-Language", "en")
                    .build()
            )
            if (response.code in 200..299) {
                finalResponse = response
                break
            }
            if (attempt == 0 && config != null && onTotpRejected != null && response.body.contains("totp", ignoreCase = true)) {
                onTotpRejected.invoke()
                continue
            }
            throw SpotifyException(PARAMETERS_CHANGED, response.code)
        }

        val response = finalResponse ?: throw SpotifyException(PARAMETERS_CHANGED)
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
        const val WEB_PLAYER_USER_AGENT =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"
        private const val ACCEPT_HEADER = "application/json, text/plain, */*"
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
