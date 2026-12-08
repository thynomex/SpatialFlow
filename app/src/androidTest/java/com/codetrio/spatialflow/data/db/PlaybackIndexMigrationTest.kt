package com.codetrio.spatialflow.data.db

import android.database.sqlite.SQLiteDatabase
import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class PlaybackIndexMigrationTest {
    @Test fun releasedV6RetainsExplicitHistoryPlaylistsAndQueuedScrobbles() = verifyVersionSevenMigration(6)
    @Test fun integratedV5RetainsQueueRetryStateAndLocalData() = verifyVersionSevenMigration(5)

    private fun verifyVersionSevenMigration(version: Int) {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val name = "release-upgrade-$version-${System.nanoTime()}.db"
        val path = context.getDatabasePath(name)
        path.parentFile!!.mkdirs()
        val explicitColumn = if (version == 6) ", isExplicit INTEGER NOT NULL" else ""
        SQLiteDatabase.openOrCreateDatabase(path, null).use { db ->
            db.execSQL("CREATE TABLE playlists (id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, title TEXT NOT NULL, createdAt INTEGER NOT NULL, thumbnailUrl TEXT)")
            db.execSQL("CREATE TABLE playlist_songs (id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, playlistId INTEGER NOT NULL, songId TEXT NOT NULL, title TEXT NOT NULL, artist TEXT NOT NULL, album TEXT NOT NULL, duration INTEGER NOT NULL, thumbnailUrl TEXT, addedAt INTEGER NOT NULL, position INTEGER NOT NULL, lufs REAL$explicitColumn)")
            db.execSQL("CREATE TABLE history_events (eventId INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, songId TEXT NOT NULL, title TEXT NOT NULL, artist TEXT NOT NULL, duration INTEGER NOT NULL, thumbnailUrl TEXT, timestamp INTEGER NOT NULL, hourOfDay INTEGER NOT NULL$explicitColumn)")
            db.execSQL("INSERT INTO playlists VALUES(10,'Archive',1,NULL)")
            val rating = if (version == 6) ",1" else ""
            db.execSQL("INSERT INTO playlist_songs VALUES(20,10,'s','Keep song','Artist','Album',3000,NULL,1,2,-13.5$rating)")
            db.execSQL("INSERT INTO history_events VALUES(30,'s','Keep song','Artist',2000,NULL,1,12$rating)")
            if (version == 6) {
                db.execSQL("CREATE TABLE lastfm_scrobbles (id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, artist TEXT NOT NULL, title TEXT NOT NULL, album TEXT, durationSec INTEGER NOT NULL, timestampSec INTEGER NOT NULL, addedAtMs INTEGER NOT NULL)")
                db.execSQL("INSERT INTO lastfm_scrobbles VALUES(1,'Artist','Unsent',NULL,205,12345,6789)")
                PlaybackDatabaseIndexes.statements.filter { it.contains("ON history_events") }.forEach(db::execSQL)
            } else {
                db.execSQL("CREATE TABLE pending_scrobbles (id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, artist TEXT NOT NULL, track TEXT NOT NULL, album TEXT NOT NULL, albumArtist TEXT NOT NULL, durationSec INTEGER NOT NULL, timestampSec INTEGER NOT NULL, attemptCount INTEGER NOT NULL, lastAttemptMs INTEGER NOT NULL, lastError TEXT)")
                db.execSQL("INSERT INTO pending_scrobbles VALUES(7,'Artist','Unsent','','',205,12345,3,9876,'offline')")
                PlaybackDatabaseIndexes.statements.forEach(db::execSQL)
            }
            db.version = version
        }
        val room = Room.databaseBuilder(context, MusicDatabase::class.java, name)
            .addMigrations(MusicDatabase.mergeReleaseSchema(version)).build()
        try {
            val migrated = room.openHelper.writableDatabase
            assertEquals(7, migrated.version)
            migrated.query("""
                SELECT p.title, s.position, s.lufs, s.isExplicit, h.duration, h.isExplicit
                FROM playlists p JOIN playlist_songs s ON p.id = s.playlistId JOIN history_events h ON s.songId = h.songId
            """.trimIndent()).use {
                assertTrue(it.moveToFirst())
                assertEquals("Archive", it.getString(0))
                assertEquals(2, it.getInt(1))
                assertEquals(-13.5, it.getDouble(2), 0.0)
                assertEquals(if (version == 6) 1 else 0, it.getInt(3))
                assertEquals(2000, it.getInt(4))
                assertEquals(if (version == 6) 1 else 0, it.getInt(5))
            }
            migrated.query("SELECT track, album, timestampSec, attemptCount, lastAttemptMs FROM pending_scrobbles").use {
                assertTrue(it.moveToFirst())
                assertEquals("Unsent", it.getString(0))
                assertEquals("", it.getString(1))
                assertEquals(12345, it.getInt(2))
                assertEquals(if (version == 6) 0 else 3, it.getInt(3))
                assertEquals(if (version == 6) 0 else 9876, it.getInt(4))
                assertFalse(it.moveToNext())
            }
        } finally {
            room.close()
            context.deleteDatabase(name)
        }
    }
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
            .addMigrations(MusicDatabase.MIGRATION_3_4, MusicDatabase.MIGRATION_4_5, MusicDatabase.mergeReleaseSchema(5)).build()
        try {
            val db = database.openHelper.writableDatabase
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
