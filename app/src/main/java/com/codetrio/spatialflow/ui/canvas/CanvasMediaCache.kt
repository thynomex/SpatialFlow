package com.codetrio.spatialflow.ui.canvas

import android.content.Context
import androidx.media3.common.util.UnstableApi
import androidx.media3.database.StandaloneDatabaseProvider
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.cache.Cache
import androidx.media3.datasource.cache.CacheDataSource
import androidx.media3.datasource.cache.LeastRecentlyUsedCacheEvictor
import androidx.media3.datasource.cache.SimpleCache
import androidx.media3.datasource.okhttp.OkHttpDataSource
import java.io.File

@androidx.annotation.OptIn(UnstableApi::class)
internal object CanvasMediaCache {
    const val DIRECTORY = "canvas-video-v1"
    private const val MAX_BYTES = 128L * 1024 * 1024
    @Volatile private var media: SimpleCache? = null
    private var metadata: CanvasBackdropRepository? = null

    @Synchronized fun metadata(context: Context): CanvasBackdropRepository = metadata ?:
        CanvasBackdropRepository(context.cacheDir).also { metadata = it }

    @Synchronized private fun cache(context: Context): SimpleCache = media ?: SimpleCache(
        File(context.cacheDir, DIRECTORY), LeastRecentlyUsedCacheEvictor(MAX_BYTES),
        StandaloneDatabaseProvider(context.applicationContext)
    ).also { media = it }

    /** HLS manifests, keys and segments all use the same cache policy as a progressive clip. */
    fun source(context: Context, url: String, offline: Boolean): DataSource.Factory? {
        val upstream = if (offline) null else OkHttpDataSource.Factory(CanvasNetworkPolicy.client)
        val cache = try { cache(context) } catch (_: Exception) { return upstream }
        return source(cache, url, upstream)
    }

    internal fun source(cache: Cache, url: String, upstream: DataSource.Factory?): DataSource.Factory? {
        val offline = upstream == null
        if (offline && cache.getCachedLength(url, 0, 1) <= 0) return null
        return CacheDataSource.Factory().setCache(cache).setUpstreamDataSourceFactory(upstream).apply {
            if (offline) setCacheWriteDataSinkFactory(null) else setFlags(CacheDataSource.FLAG_IGNORE_CACHE_ON_ERROR)
        }
    }

    fun bytes(context: Context): Long = if (media == null && !File(context.cacheDir, DIRECTORY).isDirectory) 0 else cache(context).cacheSpace

    suspend fun clear(context: Context) {
        metadata(context).clear()
        if (media == null && !File(context.cacheDir, DIRECTORY).isDirectory) return
        val cache = cache(context)
        cache.keys.toList().forEach(cache::removeResource)
    }
}
