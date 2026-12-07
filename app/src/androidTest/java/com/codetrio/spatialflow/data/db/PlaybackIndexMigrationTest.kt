package com.codetrio.spatialflow.data.db

import android.database.sqlite.SQLiteDatabase
import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

/** Compiled in this lane; executed with the shared integration device suite after merge. */
@RunWith(AndroidJUnit4::class)
class PlaybackIndexMigrationTest {
    @Test fun roomValidatesVersionFourIndexesAndRetainsPlaylistAndHistoryRows() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val name = "playback-index-migration-${System.nanoTime()}.db"
        val path = context.getDatabasePath(name)
        path.parentFile!!.mkdirs()
        SQLiteDatabase.openOrCreateDatabase(path, null).use { db ->
            db.execSQL("CREATE TABLE playlists (id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, title TEXT NOT NULL, createdAt INTEGER NOT NULL, thumbnailUrl TEXT)")
            db.execSQL("CREATE TABLE playlist_songs (id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, playlistId INTEGER NOT NULL, songId TEXT NOT NULL, title TEXT NOT NULL, artist TEXT NOT NULL, album TEXT NOT NULL, duration INTEGER NOT NULL, thumbnailUrl TEXT, addedAt INTEGER NOT NULL, position INTEGER NOT NULL, lufs REAL DEFAULT NULL)")
            db.execSQL("CREATE TABLE history_events (eventId INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, songId TEXT NOT NULL, title TEXT NOT NULL, artist TEXT NOT NULL, duration INTEGER NOT NULL, thumbnailUrl TEXT, timestamp INTEGER NOT NULL, hourOfDay INTEGER NOT NULL)")
            db.execSQL("INSERT INTO playlists VALUES (1, 'Keep playlist', 123, NULL)")
            db.execSQL("INSERT INTO playlist_songs VALUES (1, 1, 'song', 'Keep song', 'Artist', 'Album', 200000, NULL, 123, 0, -14.0)")
            db.execSQL("INSERT INTO history_events VALUES (1, 'song', 'Keep history', 'Artist', 12345, NULL, 123, 18)")
            db.version = 3
        }
        val database = Room.databaseBuilder(context, MusicDatabase::class.java, name)
            .addMigrations(MusicDatabase.MIGRATION_3_4, MusicDatabase.MIGRATION_4_5).build()
        try {
            val db = database.openHelper.writableDatabase // Room performs full v5 schema validation here.
            db.query("SELECT title, lufs FROM playlist_songs WHERE id=1").use { cursor ->
                assertTrue(cursor.moveToFirst()); assertEquals("Keep song", cursor.getString(0)); assertEquals(-14.0, cursor.getDouble(1), 0.0)
            }
            db.query("SELECT title, duration FROM history_events WHERE eventId=1").use { cursor ->
                assertTrue(cursor.moveToFirst()); assertEquals("Keep history", cursor.getString(0)); assertEquals(12345L, cursor.getLong(1))
            }
            for (sql in PlaybackDatabaseIndexes.statements) {
                val table = sql.substringAfter(" ON ").substringBefore(' ')
                val columns = sql.substringAfter('(').substringBefore(')').split(", ")
                val index = sql.substringAfter("EXISTS ").substringBefore(' ')
                val actual = mutableListOf<String>()
                db.query("PRAGMA index_info(`$index`)").use { cursor ->
                    while (cursor.moveToNext()) actual += cursor.getString(cursor.getColumnIndexOrThrow("name"))
                }
                assertEquals("$table / $index", columns, actual)
            }
            val scrobbleCols = mutableListOf<String>()
            db.query("PRAGMA index_info(`index_pending_scrobbles_timestampSec`)").use { cursor ->
                while (cursor.moveToNext()) scrobbleCols += cursor.getString(cursor.getColumnIndexOrThrow("name"))
            }
            assertEquals(listOf("timestampSec"), scrobbleCols)
        } finally { database.close(); context.deleteDatabase(name) }
    }
}
