package com.codetrio.spatialflow.util

import android.content.Context
import android.content.SharedPreferences
import androidx.room.withTransaction
import com.codetrio.spatialflow.data.db.MusicDatabase
import com.codetrio.spatialflow.data.db.PlaylistEntity
import com.codetrio.spatialflow.data.db.PlaylistSongEntity
import com.google.gson.Gson
import com.google.gson.JsonObject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/** Call runIfDue from deferred startup. No scheduler, service, or network is needed. */
object AutoBackupManager {
    const val ENABLED_KEY = "auto_backup_enabled"
    const val FREQUENCY_KEY = "auto_backup_freq"
    const val LAST_BACKUP_KEY = "last_auto_backup_ms"
    private const val DAY_MS = 86_400_000L
    private val lock = Mutex()
    private val gson = Gson()

    fun isBackupDue(enabled: Boolean, frequency: String, lastBackupMs: Long, nowMs: Long = System.currentTimeMillis()): Boolean {
        if (!enabled || (frequency != "DAILY" && frequency != "WEEKLY")) return false
        if (nowMs < lastBackupMs) return false
        return lastBackupMs <= 0 || nowMs - lastBackupMs >= if (frequency == "DAILY") DAY_MS else 7 * DAY_MS
    }

    suspend fun runIfDue(context: Context) {
        val prefs = context.getSharedPreferences("AppSettings", Context.MODE_PRIVATE)
        fun due() = isBackupDue(prefs.getBoolean(ENABLED_KEY, false), prefs.getString(FREQUENCY_KEY, "WEEKLY").orEmpty(), prefs.getLong(LAST_BACKUP_KEY, 0))
        if (!due()) return
        lock.withLock {
            if (due()) createBackup(context).onSuccess {
                prefs.edit().putLong(LAST_BACKUP_KEY, System.currentTimeMillis()).apply()
            }
        }
    }

    suspend fun createLocalBackup(context: Context): Result<File> = lock.withLock { createBackup(context) }

    private suspend fun createBackup(context: Context): Result<File> = withContext(Dispatchers.IO) {
        result {
            val db = MusicDatabase.getDatabase(context)
            val dao = db.playlistDao()
            val (playlists, songs) = db.withTransaction {
                val playlists = dao.getAllPlaylists().first()
                playlists to playlists.flatMap { dao.getSongsForPlaylist(it.id).first() }
            }
            val json = serializeBackup(
                context.getSharedPreferences("AppSettings", Context.MODE_PRIVATE).all,
                FavoritesManager(context).favoriteIds, playlists, songs
            )
            val directory = File(context.filesDir, "auto_backups")
            check(directory.isDirectory || directory.mkdirs()) { "Cannot create backup directory" }
            var timestamp = System.currentTimeMillis()
            var file = File(directory, "spatialflow_backup_" + timestamp + ".json")
            while (file.exists()) file = File(directory, "spatialflow_backup_" + (++timestamp) + ".json")
            writeAtomically(file, json)
            pruneOldBackups(directory)
            file
        }
    }

    fun listBackups(context: Context): List<File> = backupFiles(File(context.filesDir, "auto_backups"))

    internal fun backupFiles(directory: File): List<File> = directory.listFiles().orEmpty()
        .filter { it.isFile && it.name.startsWith("spatialflow_backup_") && it.extension == "json" }
        .sortedWith(compareByDescending<File> { it.name.removePrefix("spatialflow_backup_").removeSuffix(".json").toLongOrNull() ?: it.lastModified() }.thenByDescending { it.name })

    fun pruneOldBackups(directory: File, maxCount: Int = 5) {
        require(maxCount >= 1)
        backupFiles(directory).drop(maxCount).forEach { check(it.delete()) { "Cannot prune " + it.name } }
    }

    internal fun writeAtomically(file: File, json: String) {
        val temporary = File.createTempFile(".backup-", ".tmp", file.parentFile)
        try {
            FileOutputStream(temporary).use { stream ->
                stream.write(json.toByteArray(Charsets.UTF_8))
                stream.fd.sync()
            }
            Files.move(temporary.toPath(), file.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
        } finally { temporary.delete() }
    }

    internal fun serializeBackup(settings: Map<String, *>, favorites: Set<String>, playlists: List<PlaylistEntity>, songs: List<PlaylistSongEntity>): String {
        val types = JsonObject()
        val values = JsonObject()
        settings.forEach { (key, value) ->
            val type = when (value) {
                is Boolean -> "boolean"
                is Int -> "int"
                is Long -> "long"
                is Float -> "float"
                is String -> "string"
                is Set<*> -> "set"
                else -> return@forEach
            }
            types.addProperty(key, type)
            values.add(key, gson.toJsonTree(value))
        }
        return JsonObject().apply {
            addProperty("version", 2)
            add("settings", values)
            add("setting_types", types)
            add("favorites", gson.toJsonTree(favorites))
            add("playlists", gson.toJsonTree(playlists))
            add("playlist_songs", gson.toJsonTree(songs))
        }.toString()
    }

    /** Decode and validate the complete payload before touching preferences or Room. */
    internal fun decodeBackup(json: String): Backup {
        val root = gson.fromJson(json, JsonObject::class.java)
        require(root.get("version")?.asInt == 2) { "Unsupported backup version" }
        val types = root.getAsJsonObject("setting_types")
        val settings = root.getAsJsonObject("settings").entrySet().associate { (key, value) ->
            key to when (types.get(key)?.asString) {
                "boolean" -> value.asBoolean
                "int" -> value.asInt
                "long" -> value.asLong
                "float" -> value.asFloat.also { require(it.isFinite()) }
                "string" -> value.asString
                "set" -> value.asJsonArray.map { it.asString }.toSet()
                else -> error("Invalid preference type for " + key)
            }
        }
        val favorites = root.getAsJsonArray("favorites").map { it.asString.also { id -> require(id.toLongOrNull() != null) } }.toSet()
        val playlists = gson.fromJson(root.get("playlists"), Array<PlaylistEntity>::class.java).toList()
        val songs = gson.fromJson(root.get("playlist_songs"), Array<PlaylistSongEntity>::class.java).toList()
        val ids = playlists.map { it.id }.toHashSet()
        require(ids.size == playlists.size && playlists.all { it.id > 0 && it.title.isNotBlank() })
        require(songs.all { it.playlistId in ids && it.songId.isNotBlank() && it.title.isNotBlank() })
        return Backup(settings, favorites, playlists, songs)
    }

    internal data class Backup(val settings: Map<String, Any>, val favorites: Set<String>, val playlists: List<PlaylistEntity>, val songs: List<PlaylistSongEntity>)

    suspend fun restoreFromBackupFile(context: Context, file: File): Result<Unit> = lock.withLock {
        withContext(Dispatchers.IO) {
            result {
                val backup = decodeBackup(file.readText())
                val db = MusicDatabase.getDatabase(context)
                val dao = db.playlistDao()
                db.withTransaction {
                    backup.playlists.forEach { playlist ->
                        dao.insertPlaylist(playlist)
                        dao.deleteAllSongsInPlaylist(playlist.id)
                    }
                    backup.songs.forEach { dao.insertPlaylistSong(it) }
                }
                val editor = context.getSharedPreferences("AppSettings", Context.MODE_PRIVATE).edit()
                backup.settings.forEach { (key, value) -> editor.putValue(key, value) }
                check(editor.commit()) { "Could not restore settings" }
                check(context.getSharedPreferences("spatialflow_favorites", Context.MODE_PRIVATE).edit()
                    .putStringSet("favorite_song_ids", backup.favorites).commit()) { "Could not restore favorites" }
            }
        }
    }

    @Suppress("UNCHECKED_CAST")
    private fun SharedPreferences.Editor.putValue(key: String, value: Any) {
        when (value) {
            is Boolean -> putBoolean(key, value)
            is Int -> putInt(key, value)
            is Long -> putLong(key, value)
            is Float -> putFloat(key, value)
            is String -> putString(key, value)
            is Set<*> -> putStringSet(key, value as Set<String>)
        }
    }

    private inline fun <T> result(block: () -> T): Result<T> = try { Result.success(block()) }
    catch (cancelled: CancellationException) { throw cancelled }
    catch (error: Exception) { Result.failure(error) }
}
