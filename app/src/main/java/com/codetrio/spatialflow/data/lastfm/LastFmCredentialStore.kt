package com.codetrio.spatialflow.data.lastfm

import android.content.Context
import android.content.SharedPreferences
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.AtomicFile
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

interface LastFmCipher {
    fun encrypt(plaintext: ByteArray): ByteArray
    fun decrypt(ciphertext: ByteArray): ByteArray
}

interface LastFmSecretStorage {
    fun read(): ByteArray?
    fun write(value: ByteArray)
    fun delete()
}

class AndroidLastFmCipher : LastFmCipher by AndroidCredentialCipher("spatialflow.lastfm.aes256.v1", "spatialflow.lastfm.credentials.v1")

internal class AndroidCredentialCipher(private val alias: String, purpose: String) : LastFmCipher {
    private val associatedData = purpose.toByteArray(Charsets.UTF_8)

    private fun key(create: Boolean): SecretKey {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (store.getKey(alias, null) as? SecretKey)?.let { return it }
        check(create) { "Credentials are no longer available. Sign in again." }
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").apply {
            init(KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setKeySize(256).setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).setRandomizedEncryptionRequired(true).build())
        }.generateKey()
    }

    @Synchronized
    override fun encrypt(plaintext: ByteArray): ByteArray {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key(true))
        cipher.updateAAD(associatedData)
        check(cipher.iv.size == 12)
        return byteArrayOf(1) + cipher.iv + cipher.doFinal(plaintext)
    }

    @Synchronized
    override fun decrypt(ciphertext: ByteArray): ByteArray {
        require(ciphertext.size >= 29 && ciphertext[0] == 1.toByte()) { "Invalid encrypted credentials." }
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, key(false), GCMParameterSpec(128, ciphertext.copyOfRange(1, 13)))
        cipher.updateAAD(associatedData)
        return cipher.doFinal(ciphertext, 13, ciphertext.size - 13)
    }
}

class AndroidLastFmSecretStorage(context: Context) : LastFmSecretStorage {
    private val file = AtomicFile(File(context.noBackupFilesDir, "lastfm_credentials.v1"))
    override fun read(): ByteArray? = if (file.baseFile.exists()) file.readFully().also { require(it.size <= 65_536) } else null
    override fun write(value: ByteArray) {
        val stream = file.startWrite()
        try {
            stream.write(value)
            file.finishWrite(stream)
        } catch (exception: Exception) {
            file.failWrite(stream)
            throw exception
        }
    }
    override fun delete() = file.delete()
}

class LastFmCredentialStore(private val cipher: LastFmCipher, private val storage: LastFmSecretStorage,
    private val defaultCredentials: LastFmApiCredentials? = null) {
    @Volatile private var values: Map<String, String> = emptyMap()
    val requiresReauthentication: Boolean

    init {
        requiresReauthentication = try {
            storage.read()?.let { encrypted ->
                val plaintext = cipher.decrypt(encrypted)
                try {
                    values = DataInputStream(ByteArrayInputStream(plaintext)).use { input ->
                        val size = input.readInt()
                        require(size in 0..4)
                        buildMap { repeat(size) { put(input.readUTF(), input.readUTF()) } }
                    }
                } finally { plaintext.fill(0) }
            }
            false
        } catch (_: Exception) {
            values = emptyMap()
            storage.delete()
            true
        }
    }

    fun credentials(): LastFmApiCredentials? {
        val snapshot = values
        val key = snapshot["apiKey"]?.takeIf { it.isNotBlank() } ?: return defaultCredentials
        val secret = snapshot["apiSecret"]?.takeIf { it.isNotBlank() } ?: return defaultCredentials
        return LastFmApiCredentials(key, secret)
    }

    fun session(): LastFmSession? {
        val snapshot = values
        val user = snapshot["username"]?.takeIf { it.isNotBlank() } ?: return null
        val key = snapshot["sessionKey"]?.takeIf { it.isNotBlank() } ?: return null
        return LastFmSession(user, key)
    }

    @Synchronized
    fun saveCustomApiCredentials(apiKey: String, apiSecret: String) {
        LastFmApiCredentials(apiKey, apiSecret)
        persist(mapOf("apiKey" to apiKey.trim(), "apiSecret" to apiSecret.trim()))
    }

    fun getCustomApiKey(): String = values["apiKey"].orEmpty()
    fun getCustomApiSecret(): String = values["apiSecret"].orEmpty()

    /** Move this installation's old preferences once, without replacing an existing secure account. */
    @Synchronized
    internal fun migrateFrom(prefs: SharedPreferences) {
        val legacy = prefs.all
        val keys = listOf("lastfm_custom_api_key", "lastfm_custom_api_secret", "lastfm_username", "lastfm_session_key")
        if (keys.none(legacy::containsKey)) return
        if (values.isEmpty() && !requiresReauthentication) {
            fun value(key: String) = (legacy[key] as? String)?.trim().orEmpty()
            val credentials = runCatching { LastFmApiCredentials(value(keys[0]), value(keys[1])) }.getOrNull()
            val session = runCatching { LastFmSession(value(keys[2]), value(keys[3])) }.getOrNull()
            val migrated = buildMap {
                credentials?.let { put("apiKey", it.apiKey); put("apiSecret", it.apiSecret) }
                session?.let { put("username", it.username); put("sessionKey", it.sessionKey) }
            }
            if (migrated.isNotEmpty()) persist(migrated)
        }
        check(prefs.edit().apply { keys.forEach(::remove) }.commit()) { "Could not finish migrating Last.fm preferences" }
    }

    @Synchronized
    fun saveSession(session: LastFmSession) {
        check(credentials() != null) { "Set up your Last.fm API credentials first." }
        persist(values + mapOf("username" to session.username, "sessionKey" to session.sessionKey))
    }

    @Synchronized
    fun clearSession() = persist(values.filterKeys { it == "apiKey" || it == "apiSecret" })

    private fun persist(updated: Map<String, String>) {
        val bytes = ByteArrayOutputStream().use { output ->
            DataOutputStream(output).use { data ->
                data.writeInt(updated.size)
                updated.forEach { (key, value) -> data.writeUTF(key); data.writeUTF(value) }
            }
            output.toByteArray()
        }
        try {
            storage.write(cipher.encrypt(bytes))
            values = updated.toMap()
        } finally { bytes.fill(0) }
    }
}
