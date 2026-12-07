package com.codetrio.spatialflow.util

import com.codetrio.spatialflow.model.SongItem
import com.google.gson.Gson
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

class PlaybackStateStorageTest {
    @get:Rule val temporary = TemporaryFolder()
    private class Prefs : PlaybackPreferences {
        val values = mutableMapOf<String, Any>()
        val writeThreads = mutableListOf<Thread>()
        override fun string(key: String) = values[key] as? String
        override fun number(key: String, default: Long) = (values[key] as? Number)?.toLong() ?: default
        override fun contains(key: String) = values.containsKey(key)
        override fun putLong(key: String, value: Long): Boolean { values[key] = value; writeThreads += Thread.currentThread(); return true }
        override fun remove(vararg keys: String) { keys.forEach(values::remove) }
        override fun clear() { values.clear() }
    }
    private fun song(id: Long) = SongItem(id, "Song $id", "Artist", 0L, "/$id.m4a", 200_000L, 0L)

    @Test fun positionOnlySavesNeverSerializeOrRewriteTheQueue() {
        val file = File(temporary.root, "queue.json")
        val legacy = Prefs(); val position = Prefs()
        val storage = PlaybackStateStorage(file, legacy, position, debounceMs = 0L)
        try {
            val songs = (1L..5000L).map(::song)
            storage.save(songs[4], 10L, songs, 4)
            storage.awaitWrites()
            val bytes = file.readBytes()
            val modified = file.lastModified()
            repeat(50) { storage.savePosition(it * 20_000L) }
            storage.awaitWrites()
            assertArrayEquals(bytes, file.readBytes())
            assertEquals(modified, file.lastModified())
            assertEquals(980_000L, position.number(PlaybackStateStorage.POSITION_KEY, -1L))
            assertEquals(setOf(PlaybackStateStorage.POSITION_KEY), position.values.keys)
            assertTrue(legacy.values.isEmpty())
            assertTrue(position.writeThreads.all { it !== Thread.currentThread() })
            assertEquals(1, position.writeThreads.distinct().size)
        } finally { storage.close() }
    }

    @Test fun legacySongQueueIndexAndPositionSurviveMigrationAndARestart() {
        val file = File(temporary.root, "queue.json")
        val legacy = Prefs(); val position = Prefs(); val gson = Gson()
        val songs = listOf(song(1), song(2))
        songs[1].videoId = "video-2"
        songs[1].thumbnailUrl = "https://example.test/cover.jpg"
        val songJson = gson.toJsonTree(songs[1]).asJsonObject.apply { addProperty("uriString", "innertube://video-2") }
        legacy.values.putAll(mapOf(PlaybackStateStorage.SONG_KEY to songJson.toString(),
            PlaybackStateStorage.QUEUE_KEY to gson.toJson(songs), PlaybackStateStorage.INDEX_KEY to 1,
            PlaybackStateStorage.POSITION_KEY to 12_345L))
        val storage = PlaybackStateStorage(file, legacy, position)
        try {
            val restored = storage.read()!!
            assertEquals(listOf(1L, 2L), restored.queue.map { it.id })
            assertEquals(2L, restored.song!!.id)
            assertEquals("video-2", restored.song.videoId)
            assertEquals("https://example.test/cover.jpg", restored.song.thumbnailUrl)
            assertEquals("innertube://video-2", gson.toJsonTree(restored.song).asJsonObject.get("uriString").asString)
            assertEquals(1, restored.index)
            assertEquals(12_345L, storage.readPosition())
            assertTrue(file.isFile)
            assertTrue(legacy.values.isEmpty())
        } finally { storage.close() }
        val restarted = PlaybackStateStorage(file, legacy, position)
        try { assertEquals(2L, restarted.read()!!.song!!.id); assertEquals(12_345L, restarted.readPosition()) }
        finally { restarted.close() }
    }

    @Test fun newerPositionWinsOverLegacyAndIsVisibleBeforeDiskWrite() {
        val file = File(temporary.root, "queue.json")
        val legacy = Prefs(); val position = Prefs()
        legacy.values[PlaybackStateStorage.SONG_KEY] = Gson().toJson(song(2))
        legacy.values[PlaybackStateStorage.POSITION_KEY] = 100L
        position.values[PlaybackStateStorage.POSITION_KEY] = 999L
        val storage = PlaybackStateStorage(file, legacy, position)
        try {
            assertEquals(999L, storage.readPosition())
            storage.read()
            assertEquals(999L, storage.readPosition())
            storage.savePosition(4000L)
            assertEquals(4000L, storage.readPosition())
            storage.awaitWrites()
        } finally { storage.close() }
    }

    @Test fun failedQueueMigrationKeepsLegacyData() {
        val parent = temporary.newFile("parent-is-a-file")
        val legacy = Prefs(); val position = Prefs()
        legacy.values[PlaybackStateStorage.SONG_KEY] = Gson().toJson(song(8))
        val storage = PlaybackStateStorage(File(parent, "queue.json"), legacy, position)
        try {
            assertEquals(8L, storage.read()!!.song!!.id)
            assertTrue(legacy.contains(PlaybackStateStorage.SONG_KEY))
        } finally { storage.close() }
    }

    @Test fun malformedLegacyQueueStillRestoresTheCurrentSong() {
        val legacy = Prefs(); val position = Prefs()
        legacy.values[PlaybackStateStorage.SONG_KEY] = Gson().toJson(song(9))
        legacy.values[PlaybackStateStorage.QUEUE_KEY] = "[broken"
        val storage = PlaybackStateStorage(File(temporary.root, "queue.json"), legacy, position)
        try { assertEquals(9L, storage.read()!!.song!!.id); assertTrue(storage.read()!!.queue.isEmpty()) }
        finally { storage.close() }
    }

    @Test fun rapidSelectionsDebounceSerializationOffTheCallingThread() {
        val file = File(temporary.root, "snapshot.json")
        val encodes = AtomicInteger()
        val caller = Thread.currentThread()
        val storage = AsyncSnapshotFile(file, encode = { value: String ->
            assertNotSame(caller, Thread.currentThread()); encodes.incrementAndGet(); value
        }, decode = { it }, debounceMs = 100L)
        try {
            repeat(100) { storage.save("selection-$it") }
            assertEquals("selection-99", storage.read())
            storage.awaitWrites()
            assertEquals(1, encodes.get())
            assertEquals("selection-99", file.readText())
        } finally { storage.close() }
    }

    @Test fun lateOldSerializationCannotReplaceANewerSelection() {
        val file = File(temporary.root, "snapshot.json")
        val started = CountDownLatch(1); val release = CountDownLatch(1)
        val storage = AsyncSnapshotFile(file, encode = { value: String ->
            if (value == "old") { started.countDown(); check(release.await(3L, TimeUnit.SECONDS)) }; value
        }, decode = { it }, debounceMs = 0L)
        try {
            storage.save("old")
            assertTrue(started.await(3L, TimeUnit.SECONDS))
            storage.save("new")
            release.countDown()
            storage.awaitWrites()
            assertEquals("new", file.readText())
        } finally { release.countDown(); storage.close() }
    }

    @Test fun interruptedAtomicWriteRestoresItsBackup() {
        val file = File(temporary.root, "snapshot.json").apply { writeText("incomplete") }
        File(file.path + ".bak").writeText("previous")
        val storage = AsyncSnapshotFile(file, encode = { it: String -> it }, decode = { it })
        try { assertEquals("previous", storage.read()); assertEquals("previous", file.readText()) }
        finally { storage.close() }
    }

    @Test fun clearingCancelsADebouncedSaveAndClearsBothStores() {
        val file = File(temporary.root, "queue.json")
        val legacy = Prefs(); val position = Prefs()
        val storage = PlaybackStateStorage(file, legacy, position)
        try {
            storage.save(song(1), 123L, listOf(song(1)), 0)
            storage.clear()
            storage.awaitWrites()
            assertNull(storage.read())
            assertEquals(0L, storage.readPosition())
            assertFalse(file.exists())
            assertTrue(legacy.values.isEmpty()); assertTrue(position.values.isEmpty())
        } finally { storage.close() }
    }
}
