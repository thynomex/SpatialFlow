package com.codetrio.spatialflow.util

import android.content.SharedPreferences
import org.junit.Assert.*
import org.junit.Test
import java.lang.reflect.Proxy

class DownloadedSongPreferencesTest {
    /** The Android interface is proxied so these tests exercise the actual preference adapter on JVM. */
    private class Preferences {
        val values = mutableMapOf<String, Any>()
        val commits = mutableListOf<Map<String, Any?>>()
        var allReads = 0
        var stringReads = 0
        val api = Proxy.newProxyInstance(SharedPreferences::class.java.classLoader, arrayOf(SharedPreferences::class.java)) { _, method, args ->
            when (method.name) {
                "getAll" -> values.toMap().also { allReads++ }
                "getString" -> { stringReads++; values[args[0]] ?: args[1] }
                "getBoolean" -> values[args[0]] ?: args[1]
                "contains" -> values.containsKey(args[0])
                "edit" -> editor()
                else -> error("Unexpected preference method: ${method.name}")
            }
        } as SharedPreferences

        private fun editor(): SharedPreferences.Editor {
            val changes = mutableMapOf<String, Any?>()
            lateinit var editor: SharedPreferences.Editor
            editor = Proxy.newProxyInstance(SharedPreferences.Editor::class.java.classLoader, arrayOf(SharedPreferences.Editor::class.java)) { _, method, args ->
                when (method.name) {
                    "putString", "putBoolean" -> { changes[args[0] as String] = args[1]; editor }
                    "remove" -> { changes[args[0] as String] = null; editor }
                    "commit", "apply" -> {
                        changes.forEach { (key, value) -> if (value == null) values.remove(key) else values[key] = value }
                        if (method.name == "commit") { commits += changes.toMap(); true } else null
                    }
                    else -> error("Unexpected editor method: ${method.name}")
                }
            } as SharedPreferences.Editor
            return editor
        }
    }

    @Test fun markerRecoveredIdsAndLegacyNamesCommitTogetherAndSurviveNewAdapter() {
        val prefs = Preferences()
        val store = DownloadedSongPreferences(prefs.api)
        assertFalse(store.migrationComplete())
        assertTrue(store.saveMigration(mapOf("video" to "content://audio/1"), mapOf("Old.mp3" to "content://audio/2")))
        assertEquals(1, prefs.commits.size)
        assertEquals(3, prefs.commits.single().size)
        val restarted = DownloadedSongPreferences(prefs.api)
        assertTrue(restarted.migrationComplete())
        assertEquals("content://audio/1", restarted.read("video"))
        assertEquals(mapOf("Old.mp3" to "content://audio/2"), restarted.legacyNames())
    }

    @Test fun migrationDoesNotOverwriteARecentlyPublishedVideoId() {
        val prefs = Preferences()
        val first = DownloadedSongPreferences(prefs.api)
        val migrator = DownloadedSongPreferences(prefs.api)
        first.write("video", "content://audio/new")
        migrator.saveMigration(mapOf("video" to "content://audio/old"), emptyMap())
        assertEquals("content://audio/new", first.read("video"))
    }

    @Test fun playbackMissesNeverReadAllPreferencesAfterBackgroundIndexInitialization() {
        val prefs = Preferences()
        val index = DownloadedSongIndex(DownloadedSongPreferences(prefs.api)) { error("No URI exists for a miss") }
        assertEquals(1, prefs.allReads)
        repeat(1_000) { assertNull(index.lookup("video-$it")) }
        assertEquals(1, prefs.allReads)
        assertEquals(1_000, prefs.stringReads)
        assertTrue(prefs.commits.isEmpty())
    }

    @Test fun deletedUriRemovalIsVisibleToARecreatedAdapter() {
        val prefs = Preferences()
        val store = DownloadedSongPreferences(prefs.api)
        store.write("video", "content://deleted")
        val index = DownloadedSongIndex(store) { false }
        assertNull(index.lookup("video"))
        assertNull(DownloadedSongPreferences(prefs.api).read("video"))
    }
}
