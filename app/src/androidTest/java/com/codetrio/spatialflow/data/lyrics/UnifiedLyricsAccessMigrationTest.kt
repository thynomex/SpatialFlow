package com.codetrio.spatialflow.data.lyrics

import android.content.Context
import android.content.ContextWrapper
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.codetrio.spatialflow.data.lyrics.providers.UnifiedLyricsAccess
import okio.ByteString.Companion.encodeUtf8
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.UUID

@RunWith(AndroidJUnit4::class)
class UnifiedLyricsAccessMigrationTest {
    private val base = InstrumentationRegistry.getInstrumentation().targetContext
    private val id = "betterlyrics-test-" + UUID.randomUUID()
    private val directory = File(base.noBackupFilesDir, id)
    private val context = object : ContextWrapper(base) {
        override fun getNoBackupFilesDir() = directory
        override fun getSharedPreferences(name: String, mode: Int) = base.getSharedPreferences("$id-$name", mode)
        override fun deleteSharedPreferences(name: String) = base.deleteSharedPreferences("$id-$name")
    }
    private val prefs = context.getSharedPreferences("BetterLyricsSecurity", Context.MODE_PRIVATE)
    private val expiry = System.currentTimeMillis() / 1000 + 600
    private val jwt = "e30." + """{"exp":$expiry}""".encodeUtf8().base64Url() + ".signature"

    @Before fun setUp() { assertTrue(directory.mkdir()) }
    @After fun cleanUp() {
        directory.deleteRecursively()
        base.deleteSharedPreferences("$id-BetterLyricsSecurity")
    }

    private fun storeLegacy() {
        assertTrue(prefs.edit().putString("unified_jwt_token", jwt).putLong("unified_jwt_expires_at", expiry).commit())
    }

    @Test fun validLegacyJwtMovesToKeystoreAndPlaintextIsRemoved() {
        storeLegacy()
        UnifiedLyricsAccess.migrate(context)
        assertEquals(jwt, UnifiedLyricsAccess.read(context))
        assertTrue(prefs.all.isEmpty())
        assertFalse(File(directory, "betterlyrics_token.v1").readBytes().decodeToString().contains(jwt))
    }

    @Test fun corruptVaultIsReplacedWithTheValidLegacyJwt() {
        val vault = File(directory, "betterlyrics_token.v1")
        vault.writeBytes(byteArrayOf(0, 1, 2))
        storeLegacy()
        UnifiedLyricsAccess.migrate(context)
        assertTrue(prefs.all.isEmpty())
        assertEquals(jwt, UnifiedLyricsAccess.read(context))
        assertFalse(vault.readBytes().decodeToString().contains(jwt))
    }

    @Test fun unavailableVaultStillClearsPlaintextWithoutFailingStartup() {
        val blockedDirectory = File(directory, "blocked").apply { writeText("file") }
        val blocked = object : ContextWrapper(context) {
            override fun getNoBackupFilesDir() = blockedDirectory
        }
        storeLegacy()
        UnifiedLyricsAccess.migrate(blocked)
        assertTrue(prefs.all.isEmpty())
        assertNull(UnifiedLyricsAccess.read(blocked))
    }

    @Test fun unreadableLegacyPreferencesAreRemovedWithoutFailingStartup() {
        val unreadable = object : ContextWrapper(context) {
            override fun getSharedPreferences(name: String, mode: Int): android.content.SharedPreferences {
                throw IllegalStateException("preferences unavailable")
            }
        }
        storeLegacy()
        UnifiedLyricsAccess.migrate(unreadable)
        assertTrue(context.getSharedPreferences("BetterLyricsSecurity", Context.MODE_PRIVATE).all.isEmpty())
    }

    @Test fun expiredLegacyCredentialIsPurged() {
        storeLegacy()
        assertTrue(prefs.edit().putLong("unified_jwt_expires_at", 1L).commit())
        assertNull(UnifiedLyricsAccess.read(context))
        assertTrue(prefs.all.isEmpty())
        assertFalse(File(directory, "betterlyrics_token.v1").exists())
    }

    @Test fun existingManualTokenWinsAndDisconnectCannotRestoreALegacyToken() {
        UnifiedLyricsAccess.write(context, "existing-manual-token")
        storeLegacy()
        assertEquals("existing-manual-token", UnifiedLyricsAccess.read(context))
        assertTrue(prefs.all.isEmpty())
        storeLegacy()
        UnifiedLyricsAccess.write(context, "")
        assertNull(UnifiedLyricsAccess.read(context))
        assertTrue(prefs.all.isEmpty())
        assertFalse(File(directory, "betterlyrics_token.v1").exists())
    }
}
