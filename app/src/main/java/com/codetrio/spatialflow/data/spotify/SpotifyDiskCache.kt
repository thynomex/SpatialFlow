package com.codetrio.spatialflow.data.spotify

import androidx.annotation.Keep
import com.google.gson.Gson
import com.google.gson.JsonElement
import com.google.gson.annotations.SerializedName
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.security.MessageDigest

@Keep
data class SpotifyCacheEntry(
    @SerializedName("payload") val payload: JsonElement,
    @SerializedName("savedAtMs") val savedAtMs: Long,
    @SerializedName("etag") val etag: String? = null,
) {
    fun isFresh(nowMs: Long, ttlMs: Long): Boolean = nowMs >= savedAtMs && nowMs - savedAtMs < ttlMs
}

class SpotifyDiskCache(
    cacheDir: File,
    private val dispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    private val directory = File(cacheDir, "spotify_cache")
    private val memory = object : LinkedHashMap<String, SpotifyCacheEntry>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, SpotifyCacheEntry>?): Boolean = size > 32
    }
    private val ioMutex = Mutex()
    private val gson = Gson()

    fun peek(key: String): SpotifyCacheEntry? = synchronized(memory) { memory[key] }

    suspend fun read(key: String): SpotifyCacheEntry? {
        peek(key)?.let { return it }
        return withContext(dispatcher) {
            ioMutex.withLock {
                peek(key)?.let { return@withLock it }
                val file = fileFor(key)
                val entry = try {
                    if (!file.isFile || file.length() > 8 * 1024 * 1024) null else {
                        val root = SpotifyJson.parse(file.readText())?.takeIf { it.isJsonObject }?.asJsonObject
                        val payload = root?.get("payload")?.takeUnless { it.isJsonNull }
                        val savedAt = root?.get("savedAtMs")?.asLong
                        if (payload == null || savedAt == null || savedAt < 0) null else SpotifyCacheEntry(
                            payload, savedAt, root.get("etag")?.takeUnless { it.isJsonNull }?.asString,
                        )
                    }
                } catch (_: Exception) { null }
                if (entry != null) synchronized(memory) { memory[key] = entry }
                entry
            }
        }
    }

    suspend fun write(key: String, payload: JsonElement, etag: String? = null): SpotifyCacheEntry = withContext(dispatcher) {
        ioMutex.withLock {
            val entry = SpotifyCacheEntry(payload, clock(), etag)
            SpotifyAtomicFiles.write(fileFor(key), gson.toJson(entry).toByteArray(Charsets.UTF_8))
            synchronized(memory) { memory[key] = entry }
            prune()
            entry
        }
    }

    suspend fun clear() = withContext(dispatcher) {
        ioMutex.withLock {
            synchronized(memory) { memory.clear() }
            directory.listFiles()?.filter { it.isFile && (it.extension == "json" || it.extension == "tmp") }
                ?.forEach { if (!it.delete() && it.exists()) throw java.io.IOException("Cannot clear Spotify cache") }
        }
    }

    private fun fileFor(key: String): File {
        val hash = MessageDigest.getInstance("SHA-256").digest(key.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }
        return File(directory, "$hash.json")
    }

    private fun prune() {
        directory.listFiles()?.filter { it.extension == "json" }?.sortedByDescending(File::lastModified)
            ?.drop(32)?.forEach(File::delete)
    }

    companion object {
        const val HOME_TTL_MS = 5 * 60 * 1000L
        const val PLAYLISTS_TTL_MS = 10 * 60 * 1000L
        const val LIKED_TTL_MS = 5 * 60 * 1000L
    }
}
