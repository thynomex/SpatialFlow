package com.codetrio.spatialflow.data.lyrics

import com.codetrio.spatialflow.util.AsyncSnapshotFile
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors

internal class LyricsSnapshotStore<Value : Any>(file: File, private val encodeValue: (Value) -> String, private val decodeValue: (String) -> Value?, private val onRestored: (String, Value) -> Unit = { _, _ -> }) : AutoCloseable {
    val values = ConcurrentHashMap<String, Value>()
    private val lock = Any()
    private val touched = HashSet<String>()
    private val ready = CountDownLatch(1)
    private var loaded = false
    private var dirty = false
    private val snapshot = AsyncSnapshotFile<Map<String, Value>>(
        file = file,
        encode = { entries -> JsonObject().apply { entries.forEach { (key, value) -> addProperty(key, encodeValue(value)) } }.toString() },
        decode = { json -> JsonParser.parseString(json).asJsonObject.entrySet().mapNotNull { (key, value) -> decodeValue(value.asString)?.let { key to it } }.toMap() }
    )

    init {
        loader.execute {
            try {
                val restored = runCatching { snapshot.read() }.getOrNull().orEmpty()
                synchronized(lock) {
                    restored.forEach { (key, value) -> if (key !in touched) { values[key] = value; onRestored(key, value) } }
                    loaded = true
                    touched.clear()
                    if (dirty) snapshot.save(HashMap(values))
                }
            } finally { ready.countDown() }
        }
    }

    fun <Result> locked(action: () -> Result): Result = synchronized(lock, action)

    fun put(key: String, value: Value?) = synchronized(lock) {
        require(key.isNotBlank() && key.length <= 1024)
        if (value == null) values.remove(key) else values[key] = value
        dirty = true
        if (loaded) snapshot.save(HashMap(values)) else touched.add(key)
    }

    fun awaitLoaded() { ready.await() }
    fun awaitWrites() { awaitLoaded(); synchronized(lock) { if (dirty) snapshot.save(HashMap(values)) }; snapshot.awaitWrites() }
    override fun close() { awaitWrites(); snapshot.close() }

    companion object {
        private val loader = Executors.newSingleThreadExecutor { task -> Thread(task, "lyrics-restore").apply { isDaemon = true } }
    }
}
