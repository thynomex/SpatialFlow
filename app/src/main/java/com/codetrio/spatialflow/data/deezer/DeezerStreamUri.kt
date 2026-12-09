package com.codetrio.spatialflow.data.deezer

import android.net.Uri
import com.codetrio.spatialflow.data.sourcepool.progressiveHttpsUrl
import java.security.MessageDigest

/**
 * Deezer CDNs serve BF_CBC_STRIPE chunks for web sessions. The resolved https URL is re-wrapped as
 * a deezer:// stream URI so the playback datasource can decrypt chunks in memory; unencrypted audio
 * never touches disk.
 */
object DeezerStreamUri {
    const val SCHEME = "deezer"
    private const val SALT_FALLBACK = DeezerAudioProvider.SALT_FALLBACK
    private const val CHUNK_SIZE = 2048

    fun wrap(url: String, key: String, salt: String? = null): Uri? {
        if (key.isBlank()) return null
        val upstream = progressiveHttpsUrl(url)?.toString() ?: return null
        return Uri.parse(upstream).buildUpon()
            .scheme(SCHEME)
            .clearQuery()
            .fragment(null)
            .appendQueryParameter("u", upstream)
            .appendQueryParameter("k", key)
            .appendQueryParameter("s", salt?.takeIf(String::isNotBlank) ?: SALT_FALLBACK)
            .build()
    }

    fun unwrap(uri: Uri): Triple<Uri, String, String>? {
        if (!isStreamUri(uri) || !uri.isHierarchical) return null
        val upstream = progressiveHttpsUrl(uri.getQueryParameter("u")) ?: return null
        val key = uri.getQueryParameter("k")?.takeIf(String::isNotBlank) ?: return null
        val salt = uri.getQueryParameter("s")?.takeIf(String::isNotBlank) ?: SALT_FALLBACK
        return Triple(Uri.parse(upstream.toString()), key, salt)
    }

    fun isStreamUri(uri: Uri): Boolean = uri.scheme.equals(SCHEME, ignoreCase = true)

    /** Blowfish key = md5_hex(key) xor md5_hex(key) xor salt, per 16-byte block. */
    fun blowfishKey(key: String, salt: String): ByteArray {
        val hashed = MessageDigest.getInstance("MD5").digest(key.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }
        val salted = salt.take(16).padEnd(16, '0')
        return ByteArray(16) { index -> (hashed[index].code xor hashed[index + 16].code xor salted[index].code).toByte() }
    }

    val chunkSize: Int get() = CHUNK_SIZE
}
