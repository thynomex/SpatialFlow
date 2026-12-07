package com.codetrio.spatialflow.data.spotify

import org.junit.Assert.*
import org.junit.Test
import javax.crypto.AEADBadTagException
import javax.crypto.KeyGenerator

class SpotifySessionCipherTest {
    private fun key() = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
    private val session = SpotifySession("private-cookie", "private-token", 123456789, "public-client", "identity", "private-sp-key")

    @Test fun aes256GcmRoundTripPreservesAllFieldsWithoutPlaintext() {
        val key = key()
        val cipher = SpotifySessionCipher { key }
        val encrypted = cipher.encrypt(session)
        val restored = cipher.decrypt(encrypted)
        assertEquals(32, key.encoded.size)
        assertEquals(session.spDc, restored.spDc)
        assertEquals(session.accessToken, restored.accessToken)
        assertEquals(session.accessTokenExpirationMs, restored.accessTokenExpirationMs)
        assertEquals(session.clientId, restored.clientId)
        assertEquals(session.cacheIdentity, restored.cacheIdentity)
        assertEquals(session.spKey, restored.spKey)
        val raw = String(encrypted, Charsets.ISO_8859_1)
        assertFalse(raw.contains("private-cookie"))
        assertFalse(raw.contains("private-token"))
        assertFalse(raw.contains("private-sp-key"))
    }

    @Test fun everyWriteUsesFreshNonce() {
        val key = key()
        val cipher = SpotifySessionCipher { key }
        val first = cipher.encrypt(session)
        val second = cipher.encrypt(session)
        assertFalse(first.copyOfRange(1, 13).contentEquals(second.copyOfRange(1, 13)))
        assertFalse(first.contentEquals(second))
    }

    @Test fun tamperingAndWrongKeysFailAuthentication() {
        val key = key()
        val cipher = SpotifySessionCipher { key }
        val bytes = cipher.encrypt(session)
        val damaged = bytes.copyOf().apply { this[lastIndex] = (last().toInt() xor 1).toByte() }
        assertThrows(AEADBadTagException::class.java) { cipher.decrypt(damaged) }
        val wrongKey = key()
        assertThrows(AEADBadTagException::class.java) { SpotifySessionCipher { wrongKey }.decrypt(bytes) }
    }

    @Test fun rejectsUnknownVersionAndTruncatedPayloads() {
        val key = key()
        val cipher = SpotifySessionCipher { key }
        assertThrows(IllegalArgumentException::class.java) { cipher.decrypt(ByteArray(10)) }
        val bytes = cipher.encrypt(session).apply { this[0] = 2 }
        assertThrows(IllegalArgumentException::class.java) { cipher.decrypt(bytes) }
    }

    @Test fun serializedDomainFieldsCarryExplicitNamesAndKeepMetadata() {
        for (type in listOf(SpotifyTrack::class.java, SpotifyPlaylist::class.java, SpotifyHomeSection::class.java,
            SpotifyProfile::class.java, SpotifySession::class.java, SpotifyCacheEntry::class.java)) {
            type.declaredFields.filterNot { java.lang.reflect.Modifier.isStatic(it.modifiers) || it.isSynthetic }.forEach {
                assertNotNull("${type.simpleName}.${it.name}", it.getAnnotation(com.google.gson.annotations.SerializedName::class.java))
            }
            val bytecode = type.getResourceAsStream("${type.simpleName}.class")!!.use { String(it.readBytes(), Charsets.ISO_8859_1) }
            assertTrue(type.simpleName, bytecode.contains("androidx/annotation/Keep"))
        }
    }
}
