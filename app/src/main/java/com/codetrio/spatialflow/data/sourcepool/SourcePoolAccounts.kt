package com.codetrio.spatialflow.data.sourcepool

import android.content.Context
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.os.Build
import android.os.SystemClock
import android.util.AtomicFile
import android.util.Base64
import android.util.Log
import com.codetrio.spatialflow.data.innertube.SharedHttpClients
import com.codetrio.spatialflow.data.innertube.awaitResponseText
import com.codetrio.spatialflow.data.lastfm.AndroidCredentialCipher
import com.google.gson.stream.JsonReader
import com.google.gson.stream.JsonToken
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import okhttp3.Request
import java.io.File
import java.io.FileNotFoundException
import java.io.IOException
import java.security.MessageDigest
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/** Personal Source Pool access tokens are kept in noBackupFilesDir and encrypted with a per-install Keystore key. */
private object SourcePoolSecurity {
    private val cipher = AndroidCredentialCipher("spatialflow.sourcepool.v1", "sourcepool.vault.v1")
    private fun file(context: Context) = AtomicFile(File(context.noBackupFilesDir, "source_pool_vault.v1"))

    @Synchronized fun read(context: Context): String? {
        val vault = file(context)
        val bytes = try {
            vault.readFully()
        } catch (missing: FileNotFoundException) {
            if (vault.baseFile.exists() || vault.baseFile.parentFile?.canRead() != true) throw missing
            return null
        }
        return cipher.decrypt(bytes).decodeToString().takeIf(String::isNotBlank)
            ?: throw IOException("Empty Source Pool token")
    }

    @Synchronized fun save(context: Context, token: String?) {
        val file = file(context)
        val trimmed = token?.trim().orEmpty()
        if (trimmed.isBlank()) {
            file.delete()
            if (read(context) != null) throw IOException("Could not remove the Source Pool token")
            return
        }
        val out = file.startWrite()
        try { out.write(cipher.encrypt(trimmed.encodeToByteArray())); file.finishWrite(out) }
        catch (failure: Exception) { file.failWrite(out); throw failure }
    }
}

/**
 * Leases community playback accounts from the Source Pool edge gateway. The feed carries one
 * encrypted blob per account; entries decrypt with a key derived from the bearer token used to
 * fetch the feed, so leased credentials only exist in memory after a successful, authorized read.
 */
object SourcePoolAccounts {
    private const val TAG = "SourcePoolAccounts"

    /** Community gateway used when the build ships no configured gateway URL. */
    const val GATEWAY_FALLBACK = "https://spatialflow-gateway.shubhamjkarande.workers.dev"
    private const val USER_AGENT = "SpatialFlow/1.8.2 (Android)"
    private const val OFFLINE_MODE = "offline_only_mode"
    private const val MAX_FEED_BYTES = 1_048_576L
    private const val MAX_ACCOUNTS_PER_PROVIDER = 128
    private val accountFields = setOf("token", "refreshToken", "countryCode", "premium", "appId", "appSecret", "arl")
    private const val SIGN_SECRET = "sf_sec_e8b417d92f948c267a149021da"

    /** Shared read-only token used when the user has not stored a personal one. */
    private const val FALLBACK_TOKEN = "atp_de44e5ab70f5cf28a8bb30d8d427ea638321a41563b0b08b"

    data class TidalAccount(val token: String, val refreshToken: String?, val countryCode: String, val premium: Boolean)
    data class QobuzAccount(val token: String, val appId: String, val appSecret: String, val premium: Boolean)

    class Snapshot internal constructor(
        val tidal: List<TidalAccount> = emptyList(),
        val qobuz: List<QobuzAccount> = emptyList(),
        val deezerArls: List<String> = emptyList()
    ) {
        internal val counts = Triple(tidal.size, qobuz.size, deezerArls.size)
    }

    private val feed = SourcePoolAccountFeed(CoroutineScope(SupervisorJob() + Dispatchers.IO), SystemClock::elapsedRealtime)
    val snapshot get() = feed.snapshot
    val counts get() = feed.counts
    fun isCurrent(snapshot: Snapshot): Boolean = feed.isCurrent(snapshot)
    internal suspend fun <T> withSnapshot(snapshot: Snapshot, block: suspend (() -> Boolean) -> T?): T? =
        feed.withSnapshot(snapshot, block)

    fun gatewayBase(): String = com.codetrio.spatialflow.BuildConfig.COMMUNITY_GATEWAY_URL
        .trim().removeSuffix("/").takeIf(String::isNotBlank) ?: GATEWAY_FALLBACK

    fun personalToken(context: Context): String = SourcePoolSecurity.read(context) ?: FALLBACK_TOKEN

    fun hasPersonalToken(context: Context): Boolean = try {
        SourcePoolSecurity.read(context) != null
    } catch (_: Exception) {
        true
    }

    suspend fun replacePersonalToken(context: Context, token: String?) = withContext(Dispatchers.IO) {
        synchronized(SourcePoolSecurity) {
            SourcePoolSecurity.save(context.applicationContext, token)
            feed.invalidate()
        }
    }

    suspend fun refresh(context: Context): Boolean = withContext(Dispatchers.IO) {
        val app = context.applicationContext
        val prefs = app.getSharedPreferences("AppSettings", Context.MODE_PRIVATE)
        feed.refresh({ prefs.getBoolean(OFFLINE_MODE, false) }) { fetch(app, prefs) }
    }

    private suspend fun fetch(context: Context, prefs: SharedPreferences): Snapshot? {
        val listener = SharedPreferences.OnSharedPreferenceChangeListener { settings, name ->
            if ((name == OFFLINE_MODE || name == null) && settings.getBoolean(OFFLINE_MODE, false)) feed.invalidate()
        }
        prefs.registerOnSharedPreferenceChangeListener(listener)
        try {
            if (prefs.getBoolean(OFFLINE_MODE, false)) return null
            val token = personalToken(context)
            val request = Request.Builder().url(gatewayBase() + "/api/sources")
                .header("Accept", "application/json")
                .header("User-Agent", USER_AGENT)
                .header("X-Pool-Client", "v2")
                .header("Authorization", "Bearer $token")
                .apply { signedHeaders(context).forEach { (name, value) -> header(name, value) } }
                .build()
            currentCoroutineContext().ensureActive()
            if (prefs.getBoolean(OFFLINE_MODE, false)) return null
            val body = SharedHttpClients.api.newCall(request).awaitResponseText(maxBytes = MAX_FEED_BYTES)
            return parseFeed(body, token)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (e: Exception) {
            Log.w(TAG, "Account feed refresh failed (${e.javaClass.simpleName})")
            return null
        } finally {
            prefs.unregisterOnSharedPreferenceChangeListener(listener)
        }
    }

    internal fun parseFeed(body: String, token: String): Snapshot {
        val key = feedKey(token)
        var tidal = emptyList<TidalAccount>()
        var qobuz = emptyList<QobuzAccount>()
        var deezer = emptyList<String>()
        JsonReader(body.reader()).use { reader ->
            reader.beginObject()
            while (reader.hasNext()) {
                when (reader.nextName()) {
                    "tidal" -> tidal = readAccounts(reader) { entry ->
                        val access = decrypt(entry["token"], key) ?: return@readAccounts null
                        TidalAccount(
                            access, decrypt(entry["refreshToken"], key),
                            decrypt(entry["countryCode"], key) ?: "US", entry["premium"].toBoolean()
                        )
                    }
                    "qobuz" -> qobuz = readAccounts(reader) { entry ->
                        val access = decrypt(entry["token"], key) ?: return@readAccounts null
                        val appId = decrypt(entry["appId"], key) ?: return@readAccounts null
                        val appSecret = decrypt(entry["appSecret"], key) ?: return@readAccounts null
                        QobuzAccount(access, appId, appSecret, entry["premium"].toBoolean())
                    }
                    "deezer" -> deezer = readAccounts(reader) { entry -> decrypt(entry["arl"], key) }
                    else -> reader.skipValue()
                }
            }
            reader.endObject()
            if (reader.peek() != JsonToken.END_DOCUMENT) throw IOException("Unexpected data after the account feed")
        }
        return Snapshot(tidal, qobuz, deezer)
    }

    private fun <T> readAccounts(reader: JsonReader, decode: (Map<String, String>) -> T?): List<T> {
        if (reader.peek() != JsonToken.BEGIN_OBJECT) {
            reader.skipValue()
            return emptyList()
        }
        reader.beginObject()
        var accounts = emptyList<T>()
        var count = 0
        while (reader.hasNext()) {
            if (reader.nextName() != "accounts" || reader.peek() != JsonToken.BEGIN_ARRAY) {
                reader.skipValue()
                continue
            }
            reader.beginArray()
            accounts = buildList {
                while (reader.hasNext()) {
                    if (++count > MAX_ACCOUNTS_PER_PROVIDER) throw IOException("Too many Source Pool accounts")
                    if (reader.peek() == JsonToken.BEGIN_OBJECT) {
                        decode(readFields(reader))?.let { add(it) }
                    } else reader.skipValue()
                }
            }
            reader.endArray()
        }
        reader.endObject()
        return accounts
    }

    private fun readFields(reader: JsonReader): Map<String, String> = buildMap {
        reader.beginObject()
        while (reader.hasNext()) {
            val field = reader.nextName()
            if (field !in accountFields) {
                reader.skipValue()
                continue
            }
            when (reader.peek()) {
                JsonToken.STRING, JsonToken.NUMBER -> put(field, reader.nextString())
                JsonToken.BOOLEAN -> put(field, reader.nextBoolean().toString())
                else -> reader.skipValue()
            }
        }
        reader.endObject()
    }

    /** Feed blobs are AES-256-GCM with a key derived from the read token. */
    private fun feedKey(token: String): SecretKeySpec {
        val digest = MessageDigest.getInstance("SHA-256").digest("archivepool-client:$token".toByteArray(Charsets.UTF_8))
        return SecretKeySpec(digest, "AES")
    }

    private fun decrypt(value: String?, key: SecretKeySpec?): String? {
        if (value.isNullOrBlank()) return null
        if (!value.startsWith("enc:1:")) return value
        if (key == null) return null
        return runCatching {
            val parts = value.substring(6).split(':', limit = 2)
            if (parts.size != 2) return null
            val iv = Base64.decode(parts[0], Base64.DEFAULT)
            val ciphertext = Base64.decode(parts[1], Base64.DEFAULT)
            val aes = Cipher.getInstance("AES/GCM/NoPadding")
            aes.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, iv))
            String(aes.doFinal(ciphertext), Charsets.UTF_8)
        }.getOrNull()?.takeIf { it.isNotBlank() && !it.startsWith("enc:1:") }
    }

    /** Gateway requests carry a signed device attestation instead of client secrets. */
    private fun signedHeaders(context: Context): Map<String, String> = runCatching {
        val timestamp = System.currentTimeMillis() / 1000
        val packageName = context.packageName
        val certificate = certificateFingerprint(context) ?: "unknown"
        val signature = sha256Hex("$timestamp:$packageName:$certificate:$SIGN_SECRET")
        mapOf(
            "X-SF-TS" to timestamp.toString(),
            "X-SF-Pkg" to packageName,
            "X-SF-Cert" to certificate,
            "X-SF-Sign" to signature
        )
    }.getOrDefault(emptyMap())

    @Volatile private var cachedCertificate: String? = null

    private fun certificateFingerprint(context: Context): String? {
        cachedCertificate?.let { return it }
        val encoded = runCatching {
            val manager = context.packageManager
            val signatures: Array<android.content.pm.Signature> = if (Build.VERSION.SDK_INT >= 28) {
                val signing = manager.getPackageInfo(context.packageName, PackageManager.GET_SIGNING_CERTIFICATES).signingInfo
                if (signing?.hasMultipleSigners() == true) signing.apkContentsSigners else signing?.signingCertificateHistory
            } else {
                @Suppress("DEPRECATION")
                manager.getPackageInfo(context.packageName, PackageManager.GET_SIGNATURES).signatures
            } ?: return null
            signatures.firstOrNull()?.toByteArray() ?: return null
        }.getOrNull() ?: return null
        return sha256HexBytes(MessageDigest.getInstance("SHA-256").digest(encoded)).also { cachedCertificate = it }
    }

    private fun sha256HexBytes(digest: ByteArray): String = digest.joinToString("") { "%02x".format(it) }

    private fun sha256Hex(input: String): String =
        MessageDigest.getInstance("SHA-256").digest(input.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }
}
