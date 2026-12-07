package com.codetrio.spatialflow.util

import android.content.Context
import android.content.SharedPreferences
import android.util.Log
import com.codetrio.spatialflow.model.SongItem
import java.io.File

/** All serialization, migration and writes share one background writer per application. */
object PlaybackStateManager {
    internal const val POSITION_PREFS = "playback_position"
    internal const val LEGACY_PREFS = "playback_state"
    private val stores = mutableMapOf<String, PlaybackStateStorage>()

    private class Preferences(private val load: () -> SharedPreferences) : PlaybackPreferences {
        override fun string(key: String): String? = load().getString(key, null)
        override fun number(key: String, default: Long): Long = (load().all[key] as? Number)?.toLong() ?: default
        override fun contains(key: String): Boolean = load().contains(key)
        override fun putLong(key: String, value: Long): Boolean = load().edit().putLong(key, value).commit()
        override fun remove(vararg keys: String) {
            val prefs = load()
            if (keys.none(prefs::contains)) return
            val editor = prefs.edit()
            keys.forEach(editor::remove)
            editor.commit()
        }
        override fun clear() { load().edit().clear().commit() }
    }

    @Synchronized
    private fun store(context: Context): PlaybackStateStorage {
        val app = context.applicationContext
        val file = File(app.filesDir, "playback_queue.json")
        return stores.getOrPut(file.absolutePath) {
            PlaybackStateStorage(file,
                Preferences { app.getSharedPreferences(LEGACY_PREFS, Context.MODE_PRIVATE) },
                Preferences { app.getSharedPreferences(POSITION_PREFS, Context.MODE_PRIVATE) },
                onError = { Log.e("PlaybackStateManager", "Playback persistence failed", it) })
        }
    }

    @JvmStatic
    fun saveState(context: Context, currentSong: SongItem?, positionMs: Long, queue: List<SongItem>?, currentIndex: Int) {
        store(context).save(currentSong, positionMs, queue, currentIndex)
    }

    @JvmStatic fun savePosition(context: Context, positionMs: Long) = store(context).savePosition(positionMs)
    @JvmStatic fun getLastSong(context: Context): SongItem? = store(context).read()?.song
    @JvmStatic fun getLastQueue(context: Context): List<SongItem> = store(context).read()?.queue ?: emptyList()
    @JvmStatic fun getLastIndex(context: Context): Int = store(context).read()?.index ?: 0
    @JvmStatic fun getLastPosition(context: Context): Long = store(context).readPosition()
    @JvmStatic fun clear(context: Context) = store(context).clear()
}
