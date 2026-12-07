package com.codetrio.spatialflow.data.lyrics.engine

import android.content.Context
import com.codetrio.spatialflow.data.lyrics.providers.LyricsProvider
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit
import kotlin.math.abs

/** Atomic in-memory counters with one debounced preferences write for a provider round. */
class ProviderStats internal constructor(
    private val load: () -> Map<String, *> = { emptyMap<String, Number>() },
    private val persist: (Map<String, Number>) -> Unit = {},
    private val debounceMillis: Long = 2_000L
) {
    constructor(context: Context) : this(
        load = { context.applicationContext.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE).all },
        persist = { values ->
            val editor = context.applicationContext
                .getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE).edit().clear()
            values.forEach { (key, value) ->
                when (value) {
                    is Int -> editor.putInt(key, value)
                    is Float -> editor.putFloat(key, value)
                }
            }
            editor.apply()
        }
    )

    private val values = mutableMapOf<String, Number>()
    private var loaded = false
    private var dirty = false
    private var pendingWrite: ScheduledFuture<*>? = null

    companion object {
        private const val PREF_NAME = "lyrics_provider_stats"
        private val writer = Executors.newSingleThreadScheduledExecutor { task ->
            Thread(task, "LyricsStatsWriter").apply { isDaemon = true }
        }
    }

    private fun ensureLoaded() {
        if (loaded) return
        load().forEach { (key, value) -> if (value is Number) values[key] = value }
        loaded = true
    }

    private fun changed() {
        dirty = true
        if (pendingWrite == null) {
            pendingWrite = writer.schedule({ flush() }, debounceMillis, TimeUnit.MILLISECONDS)
        }
    }

    @Synchronized
    fun recordSuccess(providerName: String, language: String, confidence: Float) {
        ensureLoaded()
        val key = providerName + "_" + language
        val total = (values[key + "_total"]?.toInt() ?: 0) + 1
        val success = (values[key + "_success"]?.toInt() ?: 0) + 1
        val previousAverage = values[key + "_avgconf"]?.toFloat() ?: 0f
        values[key + "_total"] = total
        values[key + "_success"] = success
        values[key + "_avgconf"] = (previousAverage * (success - 1) + confidence) / success
        changed()
    }

    @Synchronized
    fun recordFailure(providerName: String, language: String) {
        ensureLoaded()
        val key = providerName + "_" + language + "_total"
        values[key] = (values[key]?.toInt() ?: 0) + 1
        changed()
    }

    @Synchronized
    fun getSuccessRate(providerName: String, language: String): Float {
        ensureLoaded()
        val key = providerName + "_" + language
        val total = values[key + "_total"]?.toInt() ?: 0
        return if (total == 0) 0.5f else (values[key + "_success"]?.toInt() ?: 0).toFloat() / total
    }

    fun getOrderedProviders(providers: List<LyricsProvider>, language: String): List<LyricsProvider> =
        providers.sortedWith { a, b ->
            val rateA = getSuccessRate(a.getName(), language)
            val rateB = getSuccessRate(b.getName(), language)
            if (abs(rateA - rateB) < 0.1f) a.getPriority().compareTo(b.getPriority())
            else rateB.compareTo(rateA)
        }

    @Synchronized
    internal fun flush() {
        pendingWrite?.cancel(false)
        pendingWrite = null
        if (!dirty) return
        // Keeping this short write under the lock prevents a reset/flush from restoring old stats.
        persist(values.toMap())
        dirty = false
    }

    @Synchronized
    fun resetAll() {
        loaded = true
        values.clear()
        changed()
    }
}
