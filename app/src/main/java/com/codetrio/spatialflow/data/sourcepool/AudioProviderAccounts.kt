package com.codetrio.spatialflow.data.sourcepool

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.AtomicFile
import org.json.JSONObject
import java.io.File
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** Provider sessions are kept in noBackupFilesDir and encrypted with a per-install Android Keystore key. */
internal object AudioProviderAccounts {
    private const val ALIAS = "spatialflow_audio_provider_sessions"
    private fun file(context: Context) = AtomicFile(File(context.noBackupFilesDir, "audio-provider-sessions"))

    @Synchronized fun read(context: Context, provider: String): JSONObject? {
        load(context).optJSONObject(provider)?.let { return it }
        val legacy = context.getSharedPreferences("AppSettings", Context.MODE_PRIVATE)
        val session = when (provider) {
            "deezer" -> legacy.getString("deezer_arl", null)?.takeIf(String::isNotBlank)?.let {
                JSONObject().put("token", it).put("name", legacy.getString("deezer_account_name", "Deezer account"))
            }
            "tidal" -> legacy.getString("tidal_access_token", null)?.takeIf(String::isNotBlank)?.let {
                JSONObject().put("access_token", it).put("refresh_token", legacy.getString("tidal_refresh_token", null))
                    .put("country", legacy.getString("tidal_country_code", "US")).put("name", legacy.getString("tidal_account_name", "TIDAL account"))
            }
            else -> null
        } ?: return null
        save(context, provider, session)
        return session
    }

    @Synchronized fun save(context: Context, provider: String, value: JSONObject?) {
        val accounts = load(context)
        val file = file(context)
        if (value == null) accounts.remove(provider) else accounts.put(provider, value)
        if (accounts.length() == 0) {
            file.delete()
        } else {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.ENCRYPT_MODE, key())
            val bytes = cipher.iv + cipher.doFinal(accounts.toString().toByteArray(Charsets.UTF_8))
            val stream = file.startWrite()
            try {
                stream.write(bytes)
                file.finishWrite(stream)
            } catch (e: Exception) {
                file.failWrite(stream)
                throw e
            }
        }
        val legacy = context.getSharedPreferences("AppSettings", Context.MODE_PRIVATE)
        when (provider) {
            "deezer" -> if (legacy.contains("deezer_arl")) legacy.edit().remove("deezer_arl").apply()
            "tidal" -> if (legacy.contains("tidal_access_token") || legacy.contains("tidal_refresh_token")) {
                legacy.edit().remove("tidal_access_token").remove("tidal_refresh_token").apply()
            }
        }
    }

    private fun load(context: Context): JSONObject {
        val file = file(context)
        if (!file.baseFile.isFile) return JSONObject()
        val bytes = file.readFully()
        require(bytes.size in 29..131072) { "Invalid audio provider session" }
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, bytes, 0, 12))
        return JSONObject(String(cipher.doFinal(bytes, 12, bytes.size - 12), Charsets.UTF_8))
    }

    private fun key(): SecretKey {
        val keys = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        return keys.getKey(ALIAS, null) as? SecretKey ?: KeyGenerator.getInstance("AES", "AndroidKeyStore").run {
            init(KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setKeySize(256).setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build())
            generateKey()
        }
    }
}
