package com.codetrio.spatialflow.ui.canvas

import android.net.Uri
import androidx.media3.common.util.UnstableApi
import androidx.media3.database.StandaloneDatabaseProvider
import androidx.media3.datasource.ByteArrayDataSource
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSourceInputStream
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.cache.LeastRecentlyUsedCacheEvictor
import androidx.media3.datasource.cache.SimpleCache
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.io.IOException

@RunWith(AndroidJUnit4::class)
@androidx.annotation.OptIn(UnstableApi::class)
class CanvasOfflineCacheTest {
    @Test fun offlineHlsReadsOnlyCachedPlaylistAndSegments() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val directory = File(context.cacheDir, "canvas-test-" + System.nanoTime())
        val db = StandaloneDatabaseProvider(context)
        val cache = SimpleCache(directory, LeastRecentlyUsedCacheEvictor(64_000), db)
        val base = "https://canvas.invalid/"
        val manifest = base + "motion.m3u8"
        val segment = base + "intro.ts"
        fun read(factory: DataSource.Factory, url: String) =
            DataSourceInputStream(factory.createDataSource(), DataSpec(Uri.parse(url))).use { it.readBytes() }
        try {
            val resources = mapOf(manifest to "#EXTM3U\n#EXTINF:4,\nintro.ts\n#EXT-X-ENDLIST".toByteArray(),
                segment to ByteArray(256) { it.toByte() })
            for ((key, payload) in resources) {
                val online = CanvasMediaCache.source(cache, key, DataSource.Factory { ByteArrayDataSource(payload) })!!
                assertArrayEquals(payload, read(online, key))
            }
            val offline = CanvasMediaCache.source(cache, manifest, null)!!
            for ((key, payload) in resources) assertArrayEquals(payload, read(offline, key))
            val missing = base + "absent.ts"
            assertNull(CanvasMediaCache.source(cache, missing, null))
            try { read(offline, missing); fail("A missing HLS segment must fail locally") } catch (_: IOException) {}
            cache.keys.toList().forEach(cache::removeResource)
            assertNull(CanvasMediaCache.source(cache, manifest, null))
        } finally {
            cache.release()
            SimpleCache.delete(directory, db)
            db.close()
        }
    }
}
