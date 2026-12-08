package com.codetrio.spatialflow.data.innertube

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.async
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import java.net.URI

/** A bounded cache whose consumers share one load and cancel it when nobody needs it. */
internal class StreamRequestCache<K, V : Any>(
    private val scope: CoroutineScope,
    private val maxEntries: Int,
    private val expiresAt: (V, Long) -> Long,
    private val now: () -> Long = System::currentTimeMillis
) {
    private data class Cached<V>(val value: V, val expiresAt: Long)
    private class Loading<V>(val task: Deferred<V?>, var consumers: Int = 0) {
        @Volatile var invalidated = false
    }

    private val lock = Any()
    private val values = LinkedHashMap<K, Cached<V>>(16, 0.75f, true)
    private val loads = mutableMapOf<K, Loading<V>>()

    init {
        require(maxEntries > 0)
    }

    /** Cached metadata can identify on-disk bytes even after a signed network URL expires. */
    fun peekForOfflineCopy(key: K): V? = synchronized(lock) { values[key]?.value }

    suspend fun get(key: K, load: suspend () -> V?): V? {
        while (true) {
            currentCoroutineContext().ensureActive()
            val loading = synchronized(lock) {
                val cached = values[key]
                if (cached != null) {
                    if (cached.expiresAt > now()) return cached.value
                    values.remove(key)
                }
                val existing = loads[key]
                val selected = existing ?: run {
                    lateinit var created: Loading<V>
                    val task = scope.async(start = CoroutineStart.LAZY) {
                        val value = load()
                        currentCoroutineContext().ensureActive()
                        if (value != null) {
                            synchronized(lock) {
                                // Invalidated or abandoned work must never refill the cache.
                                if (loads[key] === created) {
                                    val timestamp = now()
                                    val expiry = expiresAt(value, timestamp)
                                    if (expiry > timestamp) {
                                        values[key] = Cached(value, expiry)
                                        while (values.size > maxEntries) {
                                            values.remove(values.keys.first())
                                        }
                                    }
                                }
                            }
                        }
                        value
                    }
                    created = Loading(task)
                    loads[key] = created
                    created
                }
                selected.consumers++
                selected
            }
            loading.task.start()
            try {
                val value = loading.task.await()
                // A completed Deferred cannot be cancelled. Invalidation can still
                // race between its completion and this consumer's continuation.
                if (!loading.invalidated) return value
            } catch (cancelled: CancellationException) {
                currentCoroutineContext().ensureActive()
                if (!loading.invalidated) throw cancelled
                // A settings change or playback refresh invalidated shared work.
                // Rejoin a new generation instead of leaving playback stuck.
            } finally {
                val abandoned = synchronized(lock) {
                    loading.consumers--
                    if (loading.consumers == 0 && loads[key] === loading) {
                        loads.remove(key)
                        !loading.task.isCompleted
                    } else false
                }
                if (abandoned) loading.task.cancel()
            }
        }
    }

    fun invalidateMatching(matches: (K) -> Boolean) {
        val cancelled = synchronized(lock) {
            values.keys.removeAll(matches)
            val selected = loads.filterKeys(matches)
            selected.forEach { (key, loading) ->
                loading.invalidated = true
                loads.remove(key)
            }
            selected.values.map { it.task }
        }
        cancelled.forEach { it.cancel() }
    }

    fun clear() = invalidateMatching { true }
}

internal enum class StreamQuality {
    HIGH, NORMAL, DATA_SAVER;

    companion object {
        fun fromPreferences(quality: String, dataSaver: Boolean): StreamQuality = when {
            dataSaver || quality == "Data Saver" -> DATA_SAVER
            quality == "Normal" -> NORMAL
            else -> HIGH
        }
    }
}

internal data class StreamSelectionKey(val videoId: String, val quality: StreamQuality, val preferOpus: Boolean = false)

internal object StreamCachePolicy {
    const val MAX_AGE_MS = 30 * 60 * 1000L
    private const val EXPIRY_MARGIN_MS = 60 * 1000L

    /** Honor the CDN's signed deadline, and never extend an unknown URL for hours. */
    fun expiresAt(url: String, now: Long): Long {
        val signedExpiry = try {
            URI(url).rawQuery?.split('&')
                ?.firstOrNull { it.substringBefore('=') == "expire" }
                ?.substringAfter('=')?.toLongOrNull()
                ?.takeIf { it in 0..Long.MAX_VALUE / 1000 }
                ?.times(1000)
        } catch (_: Exception) {
            null
        }
        return minOf(now + MAX_AGE_MS, signedExpiry?.minus(EXPIRY_MARGIN_MS) ?: Long.MAX_VALUE)
    }

    fun <T> select(streams: List<T>, quality: StreamQuality, bitrate: (T) -> Int): T? {
        val known = streams.filter { bitrate(it) > 0 }.sortedBy(bitrate)
        if (known.isEmpty()) return streams.firstOrNull()
        return when (quality) {
            StreamQuality.DATA_SAVER -> known.first()
            StreamQuality.NORMAL -> known[known.size / 2]
            StreamQuality.HIGH -> known.last()
        }
    }
}
