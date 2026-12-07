package com.codetrio.spatialflow.data.db

import androidx.sqlite.db.SupportSQLiteDatabase
import org.junit.Assert.*
import org.junit.Test
import java.lang.reflect.Proxy

class PlaybackDatabaseMigrationTest {
    private fun captureMigration(block: (SupportSQLiteDatabase) -> Unit): List<String> {
        val statements = mutableListOf<String>()
        val db = Proxy.newProxyInstance(SupportSQLiteDatabase::class.java.classLoader, arrayOf(SupportSQLiteDatabase::class.java)) { _, method, args ->
            when (method.name) {
                "execSQL" -> { statements += args!![0] as String; null }
                else -> error("Unexpected database operation: ${method.name}")
            }
        } as SupportSQLiteDatabase
        block(db)
        return statements
    }

    @Test fun versionThreeToFourAddsEveryQueryIndexWithoutMutatingData() {
        val migration = MusicDatabase.MIGRATION_3_4
        assertEquals(3, migration.startVersion); assertEquals(4, migration.endVersion)
        val statements = captureMigration(migration::migrate)
        assertEquals(5, statements.size)
        assertTrue(statements.all { it.startsWith("CREATE INDEX IF NOT EXISTS ") })
        val indexedColumns = statements.map { it.substringAfter(" ON ") }.toSet()
        assertEquals(setOf("playlist_songs (playlistId, position, addedAt)", "playlist_songs (songId)",
            "history_events (timestamp)", "history_events (songId)", "history_events (artist)"), indexedColumns)
        assertTrue(statements.none { it.contains("UNIQUE") || it.contains("DROP") || it.contains("DELETE") })
    }

    @Test fun versionTwoRetainsItsExistingNonDestructiveMigrationPath() {
        assertEquals(2, MusicDatabase.MIGRATION_2_3.startVersion)
        assertEquals(3, MusicDatabase.MIGRATION_2_3.endVersion)
        val statements = captureMigration { db ->
            MusicDatabase.MIGRATION_2_3.migrate(db); MusicDatabase.MIGRATION_3_4.migrate(db)
        }
        assertEquals("ALTER TABLE playlist_songs ADD COLUMN lufs REAL DEFAULT NULL", statements.first())
        assertTrue(statements.none { it.contains("DROP TABLE") || it.contains("DELETE FROM") })
    }
}
