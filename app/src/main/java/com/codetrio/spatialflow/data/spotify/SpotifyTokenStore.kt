package com.codetrio.spatialflow.data.spotify

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import androidx.annotation.Keep
import com.google.gson.annotations.SerializedName
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.security.KeyStore
import java.util.concurrent.atomic.AtomicReference
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey

@Keep
class SpotifySession(
    @SerializedName("sp_dc") val spDc: String? = null,
    @SerializedName("accessToken") val accessToken: String,
    @SerializedName("accessTokenExpirationMs") val accessTokenExpirationMs: Long,
    @SerializedName("clientId") val clientId: String? = null,
    @SerializedName("cacheIdentity") val cacheIdentity: String,
    @SerializedName("sp_key") val spKey: String? = null,
) {
    fun isUsable(nowMs: Long, leewayMs: Long = 30_000L): Boolean =
        accessToken.isNotBlank() && accessTokenExpirationMs > nowMs + leewayMs

    override fun toString(): String = "SpotifySession(redacted)"
}

interface SpotifyTokenStore {
    fun peek(): SpotifySession?
    suspend fun read(): SpotifySession?
    suspend fun write(session: SpotifySession)
    suspend fun clear()
}

class MemorySpotifyTokenStore(initial: SpotifySession? = null) : SpotifyTokenStore {
    private val session = AtomicReference(initial)
    override fun peek(): SpotifySession? = session.get()
    override suspend fun read(): SpotifySession? = peek()
    override suspend fun write(session: SpotifySession) { this.session.set(session) }
    override suspend fun clear() { session.set(null) }
}

class KeystoreSpotifyTokenStore(
    private val file: File,
    private val dispatcher: CoroutineDispatcher = Dispatchers.IO,
) : SpotifyTokenStore {
    private val cache = AtomicReference<SpotifySession?>()
    private val mutex = Mutex()
    private var loaded = false
    private val cipher = SpotifySessionCipher(::key)

    override fun peek(): SpotifySession? = cache.get()

    override suspend fun read(): SpotifySession? = withContext(dispatcher) {
        mutex.withLock {
            if (!loaded) {
                val restored = if (file.isFile) {
                    try {
                        require(file.length() <= 64 * 1024)
                        cipher.decrypt(file.readBytes())
                    } catch (error: Exception) {
                        throw SpotifyException("Saved Spotify login could not be decrypted. Disconnect and sign in again.")
                    }
                } else null
                cache.set(restored)
                loaded = true
            }
            cache.get()
        }
    }

    override suspend fun write(session: SpotifySession) = withContext(dispatcher) {
        mutex.withLock {
            SpotifyAtomicFiles.write(file, cipher.encrypt(session))
            cache.set(session)
            loaded = true
        }
    }

    override suspend fun clear() = withContext(dispatcher) {
        mutex.withLock {
            cache.set(null)
            loaded = true
            synchronized(KEY_LOCK) {
                KeyStore.getInstance("AndroidKeyStore").apply { load(null); deleteEntry(KEY_ALIAS) }
            }
            if (file.exists() && !file.delete()) throw IOException("Cannot remove saved Spotify login")
        }
    }

    private fun key(): SecretKey = synchronized(KEY_LOCK) {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (store.getKey(KEY_ALIAS, null) as? SecretKey) ?: KeyGenerator.getInstance("AES", "AndroidKeyStore").run {
            init(KeyGenParameterSpec.Builder(KEY_ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setKeySize(256)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setRandomizedEncryptionRequired(true)
                .build())
            generateKey()
        }
    }

    private companion object {
        const val KEY_ALIAS = "spatialflow.spotify.session.v1"
        val KEY_LOCK = Any()
    }
}
