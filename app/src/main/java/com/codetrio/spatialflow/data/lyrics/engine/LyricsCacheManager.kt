package com.codetrio.spatialflow.data.lyrics.engine

import android.content.Context
import android.os.Looper
import com.codetrio.spatialflow.data.lyrics.LyricsResult
import com.codetrio.spatialflow.data.lyrics.TrackMetadata
import java.io.File
import java.util.LinkedHashMap
import java.util.concurrent.Callable
import java.util.concurrent.ExecutionException
import java.util.concurrent.Executors

/** Bounded L1 LRU plus private, atomic disk entries. All filesystem work runs on the IO worker. */
class LyricsCacheManager private constructor(
    private val createDisk: () -> LyricsDiskLruCache,
    private val isMainThread: () -> Boolean,
    private val cleanLegacy: () -> Unit = {},
    private val now: () -> Long = System::currentTimeMillis,
    private val prepareResult: (LyricsResult) -> Unit = { it.prepareParsedLines() },
    private val memoryEntryLimit: Int = 512 * 1024
) : AutoCloseable {
    constructor(context: Context) : this(
        createDisk = { LyricsDiskLruCache(File(context.applicationContext.cacheDir, CACHE_DIRECTORY)) },
        isMainThread = { Looper.myLooper() == Looper.getMainLooper() },
        cleanLegacy = {
            // Never load the unbounded v2 XML into a SharedPreferences heap map.
            val preferences = File(context.applicationContext.applicationInfo.dataDir, "shared_prefs")
            listOf("lyrics_cache_v2.xml", "lyrics_cache_v2.xml.bak", "lyrics_negative_cache.xml", "lyrics_negative_cache.xml.bak")
                .forEach { File(preferences, it).delete() }
        }
    )

    internal constructor(
        directory: File,
        maxBytes: Long = 12L * 1024 * 1024,
        maxEntryBytes: Int = 512 * 1024,
        maxEntries: Int = 256,
        isMainThread: () -> Boolean = { false },
        now: () -> Long = System::currentTimeMillis,
        prepareResult: (LyricsResult) -> Unit = { it.prepareParsedLines() }
    ) : this({ LyricsDiskLruCache(directory, maxBytes, maxEntryBytes, maxEntries, now) }, isMainThread,
        now = now, prepareResult = prepareResult, memoryEntryLimit = maxEntryBytes)

    companion object {
        private const val CACHE_DIRECTORY = "lyrics_cache_v3"
        private const val MEMORY_CACHE_SIZE = 50
        private const val NEGATIVE_CACHE_TTL_MS = 30L * 60 * 1000
    }

    private val io = Executors.newSingleThreadExecutor { task ->
        Thread(task, "LyricsCacheIO").apply { isDaemon = true }
    }
    private val disk by lazy { createDisk() }
    private val memory = object : LinkedHashMap<String, LyricsDiskLruCache.Entry>(MEMORY_CACHE_SIZE, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, LyricsDiskLruCache.Entry>?): Boolean =
            size > MEMORY_CACHE_SIZE
    }
    private var memoryRevision = 0L

    init {
        io.execute { runCatching { cleanLegacy() } }
    }

    /** L1 hits are immediate. Call from a worker to wait for L2; Main only schedules a warm-up. */
    fun get(track: TrackMetadata): LyricsResult? = getEntry(track.getCacheKey())?.result

    private fun getEntry(key: String): LyricsDiskLruCache.Entry? {
        val revision = synchronized(memory) {
            memory[key]?.takeIf { it.result == null || it.result.parsedLines != null }?.let { return it }
            memoryRevision
        }
        val load = Callable {
            val entry = synchronized(memory) { memory[key] } ?: disk.get(key)
            entry?.result?.let(prepareResult)
            synchronized(memory) {
                // A warm-up queued before an eviction must not republish the evicted payload.
                if (revision == memoryRevision) {
                    if (entry != null) memory[key] = entry
                    entry
                } else memory[key]?.takeIf { it.result == null || it.result.parsedLines != null }
            }
        }
        if (isMainThread()) {
            io.submit(load)
            return null
        }
        return try {
            io.submit(load).get()
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
            null
        } catch (_: ExecutionException) {
            null
        }
    }

    fun put(track: TrackMetadata, result: LyricsResult?) {
        if (result == null || (!result.hasLyrics() && !result.isInstrumental)) return
        val entry = LyricsDiskLruCache.Entry(track.getCacheKey(), result)
        val payloadLength = (result.syncedLyrics?.length ?: 0).toLong() + (result.plainLyrics?.length ?: 0)
        synchronized(memory) {
            memoryRevision++
            if (payloadLength <= memoryEntryLimit) memory[entry.key] = entry
            else memory.remove(entry.key)
        }
        // Preparing and serializing are both done off Main, even for an accidental UI caller.
        io.execute {
            prepareResult(result)
            // L1 remains available if storage is full or this cache directory is unavailable.
            disk.put(entry)
        }
    }

    fun isNegativeCacheActive(track: TrackMetadata): Boolean {
        val entry = getEntry(track.getCacheKey()) ?: return false
        if (entry.negativeUntil <= 0) return false
        if (entry.negativeUntil > now()) return true
        evict(track)
        return false
    }

    fun putNegative(track: TrackMetadata) {
        val entry = LyricsDiskLruCache.Entry(track.getCacheKey(), null, now() + NEGATIVE_CACHE_TTL_MS)
        synchronized(memory) {
            memoryRevision++
            memory[entry.key] = entry
        }
        io.execute { disk.put(entry) }
    }

    fun clearNegativeCache(key: String) {
        io.execute {
            val entry = synchronized(memory) { memory[key] } ?: disk.get(key)
            if (entry != null && entry.negativeUntil > 0L) {
                synchronized(memory) {
                    if (memory[key] === entry) {
                        memoryRevision++
                        memory.remove(key)
                    }
                }
                disk.remove(key)
            }
        }
    }

    fun evict(track: TrackMetadata) {
        val key = track.getCacheKey()
        synchronized(memory) {
            memoryRevision++
            memory.remove(key)
        }
        io.execute { disk.remove(key) }
    }

    internal fun awaitIdle() { io.submit {}.get() }

    override fun close() {
        io.shutdown()
    }
}
