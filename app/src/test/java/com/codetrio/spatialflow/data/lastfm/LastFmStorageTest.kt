package com.codetrio.spatialflow.data.lastfm

import com.codetrio.spatialflow.data.db.MusicDatabase
import com.google.gson.Gson
import org.junit.Assert.*
import org.junit.Test
import java.lang.reflect.Proxy
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.spec.GCMParameterSpec
import androidx.sqlite.db.SupportSQLiteDatabase

class LastFmStorageTest {
    private class MemorySecrets : LastFmSecretStorage {
        var value: ByteArray? = null
        var failWrites = false
        override fun read(): ByteArray? = value?.clone()
        override fun write(value: ByteArray) { check(!failWrites); this.value = value.clone() }
        override fun delete() { value = null }
    }
    private class JvmAesCipher : LastFmCipher {
        private val key = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
        override fun encrypt(plaintext: ByteArray): ByteArray {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.ENCRYPT_MODE, key)
            return cipher.iv + cipher.doFinal(plaintext)
        }
        override fun decrypt(ciphertext: ByteArray): ByteArray {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, ciphertext.copyOfRange(0, 12)))
            return cipher.doFinal(ciphertext, 12, ciphertext.size - 12)
        }
    }
    private class MemoryCache : LastFmCacheStorage {
        var json: String? = null
        var reads = 0
        override fun read(): String? { reads++; return json }
        override fun write(json: String) { this.json = json }
        override fun clear() { json = null }
    }

    @Test fun credentialsAndSessionPersistOnlyAsEncryptedBytes() {
        val cipher = JvmAesCipher()
        val disk = MemorySecrets()
        val store = LastFmCredentialStore(cipher, disk)
        store.saveCustomApiCredentials("test-api-key", "test-secret")
        store.saveSession(LastFmSession("listener", "test-session"))
        val persisted = String(disk.value!!, Charsets.UTF_8)
        assertFalse(persisted.contains("test-api-key"))
        assertFalse(persisted.contains("test-secret"))
        assertFalse(persisted.contains("test-session"))
        val restored = LastFmCredentialStore(cipher, disk)
        assertEquals("test-api-key", restored.getCustomApiKey())
        assertEquals("test-secret", restored.getCustomApiSecret())
        assertEquals("listener", restored.session()?.username)
    }
    @Test fun tamperingFailsClosedAndRequiresReauthentication() {
        val cipher = JvmAesCipher()
        val disk = MemorySecrets()
        LastFmCredentialStore(cipher, disk).saveCustomApiCredentials("test-api-key", "test-secret")
        disk.value!![disk.value!!.lastIndex] = (disk.value!!.last().toInt() xor 1).toByte()
        val restored = LastFmCredentialStore(cipher, disk)
        assertNull(restored.credentials())
        assertNull(restored.session())
        assertTrue(restored.requiresReauthentication)
        assertNull(disk.value)
    }
    @Test fun lostKeystoreKeyFailsClosed() {
        val disk = MemorySecrets()
        LastFmCredentialStore(JvmAesCipher(), disk).saveCustomApiCredentials("test-api-key", "test-secret")
        val restored = LastFmCredentialStore(JvmAesCipher(), disk)
        assertTrue(restored.requiresReauthentication)
        assertNull(restored.credentials())
    }
    @Test fun clearingSessionPreservesCustomCredentials() {
        val store = LastFmCredentialStore(JvmAesCipher(), MemorySecrets())
        store.saveCustomApiCredentials("test-api-key", "test-secret")
        store.saveSession(LastFmSession("listener", "test-session"))
        store.clearSession()
        assertNull(store.session())
        assertEquals("test-api-key", store.getCustomApiKey())
    }
    @Test fun replacingCredentialsRemovesPreviousSession() {
        val store = LastFmCredentialStore(JvmAesCipher(), MemorySecrets())
        store.saveCustomApiCredentials("test-api-key", "test-secret")
        store.saveSession(LastFmSession("listener", "test-session"))
        store.saveCustomApiCredentials("another-test-key", "another-test-secret")
        assertNull(store.session())
        assertEquals("another-test-key", store.getCustomApiKey())
    }
    @Test fun failedWriteDoesNotUpdateInMemoryCredentials() {
        val disk = MemorySecrets()
        val store = LastFmCredentialStore(JvmAesCipher(), disk)
        store.saveCustomApiCredentials("test-api-key", "test-secret")
        disk.failWrites = true
        assertThrows(IllegalStateException::class.java) { store.saveCustomApiCredentials("new-test-key", "new-test-secret") }
        assertEquals("test-api-key", store.getCustomApiKey())
    }
    @Test fun cachedProfileIsUserScopedAndDiskReadHappensOnlyOnce() {
        val disk = MemoryCache()
        disk.json = Gson().toJson(LastFmCacheSnapshot(username = "listener", savedAtMs = 1, user = LastFmUser("listener")))
        val cache = LastFmCache(disk)
        assertNotNull(cache.read("listener"))
        assertNotNull(cache.read("LISTENER"))
        assertNull(cache.read("other"))
        assertEquals(1, disk.reads)
    }
    @Test fun cacheRoundTripsAllSectionsAndCanBeCleared() {
        val disk = MemoryCache()
        val tracks = listOf(LastFmTrack("Song", "Artist"))
        val saved = LastFmCacheSnapshot(username = "listener", savedAtMs = 123, user = LastFmUser("listener"), recent = tracks, loved = tracks, top = mapOf("1month" to tracks))
        val cache = LastFmCache(disk)
        cache.write(saved)
        assertEquals(saved, LastFmCache(disk).read("listener"))
        assertFalse(disk.json.orEmpty().contains("sessionKey"))
        cache.clear()
        assertNull(cache.read("listener"))
        assertNull(disk.json)
    }
    @Test fun corruptOrFutureVersionCacheIsIgnored() {
        for (value in listOf("broken", "{}", "null", """{"version":99,"username":"listener"}""")) {
            val disk = MemoryCache().apply { json = value }
            assertNull(LastFmCache(disk).read("listener"))
        }
    }
    @Test fun migrationCreatesExactlyTheEntityColumnsAndTimestampIndex() {
        val statements = mutableListOf<String>()
        val database = Proxy.newProxyInstance(SupportSQLiteDatabase::class.java.classLoader, arrayOf(SupportSQLiteDatabase::class.java)) { _, method, arguments ->
            check(method.name == "execSQL")
            statements += arguments!![0] as String
            null
        } as SupportSQLiteDatabase
        val migration = MusicDatabase.MIGRATION_4_5
        assertEquals(4, migration.startVersion)
        assertEquals(5, migration.endVersion)
        migration.migrate(database)
        assertEquals(2, statements.size)
        assertEquals("CREATE TABLE IF NOT EXISTS pending_scrobbles (id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, artist TEXT NOT NULL, track TEXT NOT NULL, album TEXT NOT NULL, albumArtist TEXT NOT NULL, durationSec INTEGER NOT NULL, timestampSec INTEGER NOT NULL, attemptCount INTEGER NOT NULL, lastAttemptMs INTEGER NOT NULL, lastError TEXT)", statements[0])
        assertEquals("CREATE INDEX IF NOT EXISTS index_pending_scrobbles_timestampSec ON pending_scrobbles (timestampSec)", statements[1])
        assertEquals(2, MusicDatabase.MIGRATION_2_3.startVersion)
        assertEquals(4, MusicDatabase.MIGRATION_3_4.endVersion)
    }
}
