package com.codetrio.spatialflow.data.spotify

import com.google.gson.JsonParser
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import okhttp3.Request
import java.io.ByteArrayOutputStream
import java.util.Locale

class SpotifyTotpProvider(
    private val fetchJson: suspend (String) -> String = ::defaultFetchJson,
    private val nanoClock: () -> Long = System::nanoTime,
    private val cacheTtlNanos: Long = CACHE_TTL_NANOS,
) {
    private val mutex = Mutex()
    @Volatile private var cached: CachedParameters? = null

    private class CachedParameters(
        val parameters: SpotifyTotpParameters,
        val fetchedAtNanos: Long,
    )

    suspend fun getParameters(): SpotifyTotpParameters = mutex.withLock {
        val now = nanoClock()
        val current = cached
        if (current != null && now - current.fetchedAtNanos in 0 until cacheTtlNanos) {
            return@withLock current.parameters
        }
        val fetched = try {
            parseNuances(fetchJson(NUANCES_URL))
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            null
        }
        if (fetched != null) {
            cached = CachedParameters(fetched, now)
            return@withLock fetched
        }
        current?.parameters ?: fallbackParameters()
    }

    fun invalidate() {
        cached = null
    }

    companion object {
        const val NUANCES_URL =
            "https://gist.githubusercontent.com/sonic-liberation/22ed9c6ba463899e933427f7de1f0eef/raw/nuances.json"
        const val CACHE_TTL_NANOS = 5L * 60L * 1_000_000_000L
        private const val FALLBACK_SECRET_BASE32 =
            "GM3TMMJTGYZTQNZVGM4DINJZHA4TGOBYGMZTCMRTGEYDSMJRHE4TEOBUG4YTCMRUGQ4DQOJUGQYTAMRRGA2TCMJSHE3TCMBY"
        private const val FALLBACK_VERSION = 61
        private const val BASE32_ALPHABET = "ABCDEFGHIJKLMNOPQRSTUVWXYZ234567"

        fun fallbackParameters(): SpotifyTotpParameters =
            SpotifyTotpParameters(decodeBase32(FALLBACK_SECRET_BASE32), FALLBACK_VERSION)

        fun parseNuances(json: String): SpotifyTotpParameters? {
            val root = try {
                JsonParser.parseString(json)
            } catch (_: Exception) {
                return null
            }
            if (!root.isJsonArray) return null
            return root.asJsonArray.mapNotNull { element ->
                val obj = element.takeIf { it.isJsonObject }?.asJsonObject ?: return@mapNotNull null
                val secretBase32 = obj.get("s")?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isString }?.asString
                    ?: return@mapNotNull null
                val version = try {
                    obj.get("v")?.takeIf { it.isJsonPrimitive }?.asInt
                } catch (_: Exception) {
                    null
                } ?: return@mapNotNull null
                if (version <= 0) return@mapNotNull null
                val secret = try {
                    decodeBase32(secretBase32)
                } catch (_: IllegalArgumentException) {
                    return@mapNotNull null
                }
                if (secret.isEmpty()) return@mapNotNull null
                SpotifyTotpParameters(secret, version)
            }.maxByOrNull { it.version }
        }

        fun decodeBase32(input: String): ByteArray {
            val cleaned = input.trim().uppercase(Locale.ROOT).replace("=", "").replace(Regex("\\s+"), "")
            require(cleaned.isNotEmpty()) { "Empty Base32 secret" }
            val output = ByteArrayOutputStream((cleaned.length * 5) / 8)
            var buffer = 0
            var bitsLeft = 0
            for (ch in cleaned) {
                val value = BASE32_ALPHABET.indexOf(ch)
                require(value >= 0) { "Invalid Base32 character" }
                buffer = (buffer shl 5) or value
                bitsLeft += 5
                if (bitsLeft >= 8) {
                    bitsLeft -= 8
                    output.write((buffer shr bitsLeft) and 0xFF)
                }
            }
            val bytes = output.toByteArray()
            require(bytes.isNotEmpty()) { "Decoded Base32 secret is empty" }
            return bytes
        }

        private suspend fun defaultFetchJson(url: String): String {
            require(url == NUANCES_URL) { "Unsupported TOTP nuances URL" }
            val request = Request.Builder()
                .url(url)
                .header("User-Agent", SpotifyWebTokenExchange.WEB_PLAYER_USER_AGENT)
                .header("Accept", "application/json, text/plain, */*")
                .header("Accept-Language", "en")
                .build()
            val response = SpotifyHttp.client.newCall(request).awaitSpotifyResponse()
            if (response.code !in 200..299) {
                throw SpotifyException("Failed to fetch Spotify TOTP parameters", response.code)
            }
            return response.body
        }
    }
}
