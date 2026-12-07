package com.codetrio.spatialflow.util

import com.codetrio.spatialflow.model.SongItem
import com.google.gson.Gson
import com.google.gson.annotations.SerializedName
import com.google.gson.reflect.TypeToken
import java.io.File

internal interface PlaybackPreferences {
    fun string(key: String): String?
    fun number(key: String, default: Long): Long
    fun contains(key: String): Boolean
    fun putLong(key: String, value: Long): Boolean
    fun remove(vararg keys: String)
    fun clear()
}

/** Android-free persistence coordinator, also used by the JVM migration and separation tests. */
internal class PlaybackStateStorage(
    file: File,
    private val legacy: PlaybackPreferences,
    private val position: PlaybackPreferences,
    onError: (Exception) -> Unit = {},
    debounceMs: Long = 350L
) {
    companion object {
        const val POSITION_KEY = "playback_position_ms"
        const val SONG_KEY = "current_song_json"
        const val QUEUE_KEY = "playback_queue_json"
        const val INDEX_KEY = "current_index"
    }
    @androidx.annotation.Keep
    data class Snapshot(
        @field:SerializedName("song") val song: SongItem?,
        @field:SerializedName("queue") val queue: List<SongItem>,
        @field:SerializedName("index") val index: Int
    )
    private val gson = Gson()
    @Volatile private var latestPosition: Long? = null
    private val snapshots = AsyncSnapshotFile(file,
        encode = { snapshot: Snapshot -> gson.toJson(snapshot) },
        decode = { gson.fromJson(it, Snapshot::class.java) },
        legacy = {
            val song = try { legacy.string(SONG_KEY)?.let { gson.fromJson(it, SongItem::class.java) } }
                catch (error: Exception) { onError(error); null }
            val queue: List<SongItem> = try {
                legacy.string(QUEUE_KEY)?.let { gson.fromJson(it, object : TypeToken<List<SongItem>>() {}.type) } ?: emptyList()
            } catch (error: Exception) { onError(error); emptyList() }
            if (song == null && queue.isEmpty()) null else Snapshot(song, queue, legacy.number(INDEX_KEY, 0L).toInt())
        },
        migrated = {
            if (position.contains(POSITION_KEY) || position.putLong(POSITION_KEY, legacy.number(POSITION_KEY, 0L))) {
                legacy.remove(SONG_KEY, QUEUE_KEY, INDEX_KEY, POSITION_KEY)
            }
        },
        onError = onError, debounceMs = debounceMs
    )

    fun save(song: SongItem?, positionMs: Long, queue: List<SongItem>?, index: Int) {
        savePosition(positionMs)
        snapshots.save(Snapshot(song, queue?.toList() ?: emptyList(), index))
    }

    fun savePosition(positionMs: Long) {
        val value = positionMs.coerceAtLeast(0L)
        latestPosition = value
        snapshots.execute { position.putLong(POSITION_KEY, value) }
    }

    fun read(): Snapshot? = snapshots.read()

    fun readPosition(): Long = latestPosition ?: snapshots.query {
        latestPosition ?: run {
            val value = if (position.contains(POSITION_KEY)) position.number(POSITION_KEY, 0L)
                else legacy.number(POSITION_KEY, 0L).also { position.putLong(POSITION_KEY, it) }
            latestPosition = value
            value
        }
    }

    fun clear() {
        latestPosition = 0L
        snapshots.clear()
        snapshots.execute { legacy.clear(); position.clear() }
    }

    internal fun awaitWrites() = snapshots.awaitWrites()
    internal fun close() = snapshots.close()
}
