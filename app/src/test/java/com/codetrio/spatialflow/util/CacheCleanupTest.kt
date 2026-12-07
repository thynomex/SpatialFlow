package com.codetrio.spatialflow.util

import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class CacheCleanupTest {
    @get:Rule val folder = TemporaryFolder()

    @Test fun cleanupRetainsCurrentConversionAndDeletesOnlyExpiredFiles() {
        val directory = folder.newFolder()
        val old = File(directory, "stale.m4a").apply { writeText("old"); assertTrue(setLastModified(10_000)) }
        val current = File(directory, "active.m4a").apply { writeText("active"); assertTrue(setLastModified(30_000)) }
        assertEquals(3L, CacheManager.deleteExpiredFiles(directory, 20_000))
        assertFalse(old.exists())
        assertTrue(directory.exists())
        assertEquals("active", current.readText())
    }
}
