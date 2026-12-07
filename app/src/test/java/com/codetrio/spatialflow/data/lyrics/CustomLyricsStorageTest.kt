package com.codetrio.spatialflow.data.lyrics

import com.google.gson.JsonParser
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class CustomLyricsStorageTest {
    @get:Rule val temporary = TemporaryFolder()
    @Test fun savesLoadsAndDeletesAcrossRestarts() {
        val file = File(temporary.root, "custom.json")
        CustomLyricsStorage(file).use { store ->
            store.saveCustomLyrics("song", "[00:01.00]私の歌")
            assertEquals("[00:01.00]私の歌", store.loadCustomLyrics("song"))
        }
        CustomLyricsStorage(file).use { store ->
            store.awaitLoaded()
            assertEquals("[00:01.00]私の歌", store.loadCustomLyrics("song"))
            store.deleteCustomLyrics("song")
            assertNull(store.loadCustomLyrics("song"))
        }
        CustomLyricsStorage(file).use { store -> store.awaitLoaded(); assertNull(store.loadCustomLyrics("song")) }
    }
    @Test fun deletionBeforeRestoreCannotResurrectCustomLyrics() {
        val file = File(temporary.root, "custom.json")
        file.writeText("""{"song":"Old","other":"Kept"}""")
        CustomLyricsStorage(file).use { store ->
            store.deleteCustomLyrics("song")
            store.awaitWrites()
            assertNull(store.loadCustomLyrics("song"))
            assertEquals("Kept", store.loadCustomLyrics("other"))
            assertFalse(JsonParser.parseString(file.readText()).asJsonObject.has("song"))
        }
    }
    @Test fun safelyStoresPathLikeKeysAndLastWriteAtomically() {
        val file = File(temporary.root, "custom.json")
        CustomLyricsStorage(file).use { store ->
            repeat(50) { store.saveCustomLyrics("../../song", "Line " + it) }
            store.awaitWrites()
            assertEquals("Line 49", JsonParser.parseString(file.readText()).asJsonObject["../../song"].asString)
            assertFalse(File(file.path + ".tmp").exists())
        }
    }
    @Test(expected = IllegalArgumentException::class) fun rejectsOversizedContent() {
        CustomLyricsStorage(File(temporary.root, "custom.json")).use { it.saveCustomLyrics("song", "a".repeat(524289)) }
    }
}

