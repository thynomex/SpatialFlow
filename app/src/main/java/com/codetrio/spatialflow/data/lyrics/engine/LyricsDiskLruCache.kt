package com.codetrio.spatialflow.data.lyrics.engine

import androidx.annotation.Keep
import com.codetrio.spatialflow.data.lyrics.LyricsResult
import com.google.gson.Gson
import com.google.gson.annotations.SerializedName
import java.io.File
import java.io.FileOutputStream
import java.security.MessageDigest

/** Accessed only by LyricsCacheManager's IO executor. No Android dependencies. */
internal class LyricsDiskLruCache(
    private val directory: File,
    private val maxBytes: Long = 12L * 1024 * 1024,
    internal val maxEntryBytes: Int = 512 * 1024,
    private val maxEntries: Int = 256,
    private val now: () -> Long = System::currentTimeMillis
) {
    @Keep
    internal data class Entry(
        @field:SerializedName("key") val key: String,
        @field:SerializedName("result") val result: LyricsResult?,
        @field:SerializedName("negativeUntil") val negativeUntil: Long = 0L
    )

    private val gson = Gson()
    private var initialized = false
    private var lastAccess = 0L

    init {
        require(maxBytes > 0 && maxEntryBytes > 0 && maxEntries > 0)
    }

    private fun initialize() {
        if (initialized && directory.isDirectory) return
        check(directory.isDirectory || directory.mkdirs())
        directory.listFiles().orEmpty().forEach { file ->
            when {
                file.name.endsWith(".tmp") -> file.delete()
                file.name.endsWith(".bak") -> {
                    val original = File(directory, file.name.removeSuffix(".bak"))
                    if (original.exists()) file.delete() else file.renameTo(original)
                }
            }
        }
        trim()
        lastAccess = maxOf(lastAccess, directory.listFiles().orEmpty().maxOfOrNull { it.lastModified() } ?: 0L)
        initialized = true
    }

    internal fun fileFor(key: String): File {
        val hash = MessageDigest.getInstance("SHA-256").digest(key.toByteArray(Charsets.UTF_8))
        val name = hash.joinToString("") { (it.toInt() and 0xff).toString(16).padStart(2, '0') }
        return File(directory, name + ".json")
    }

    fun get(key: String): Entry? = runCatching {
        initialize()
        val file = fileFor(key)
        if (!file.isFile) return null
        if (file.length() !in 1..maxEntryBytes.toLong()) {
            file.delete()
            return null
        }
        try {
            // A bounded read also tolerates a corrupt file that changes size after length().
            val bytes = file.inputStream().use { input ->
                val buffer = ByteArray(maxEntryBytes + 1)
                var count = 0
                while (count < buffer.size) {
                    val read = input.read(buffer, count, buffer.size - count)
                    if (read < 0) break
                    count += read
                }
                check(count <= maxEntryBytes)
                buffer.copyOf(count)
            }
            val entry = gson.fromJson(String(bytes, Charsets.UTF_8), Entry::class.java)
            check(entry != null && entry.key == key)
            check(entry.result?.let { it.hasLyrics() || it.isInstrumental } == true || entry.negativeUntil > now())
            touch(file)
            entry
        } catch (_: Exception) {
            file.delete()
            null
        }
    }.getOrNull()

    fun put(entry: Entry): Boolean = runCatching {
        initialize()
        if ((entry.result?.syncedLyrics?.length ?: 0).toLong() +
            (entry.result?.plainLyrics?.length ?: 0) > maxEntryBytes) {
            remove(entry.key)
            return false
        }
        val bytes = gson.toJson(entry).toByteArray(Charsets.UTF_8)
        if (bytes.size > maxEntryBytes || bytes.size > maxBytes) {
            remove(entry.key)
            return false
        }
        val target = fileFor(entry.key)
        val temporary = File.createTempFile("lyrics-", ".tmp", directory)
        try {
            FileOutputStream(temporary).use { output ->
                output.write(bytes)
                output.flush()
                output.fd.sync()
            }
            // renameTo replaces atomically on Android. The backup supports platforms which
            // cannot replace an existing file and is recovered after an interrupted write.
            if (!temporary.renameTo(target)) {
                val backup = File(directory, target.name + ".bak")
                check(!target.exists() || target.renameTo(backup))
                if (!temporary.renameTo(target)) {
                    backup.renameTo(target)
                    error("Could not commit lyrics cache entry")
                }
                backup.delete()
            }
            touch(target)
            trim()
            true
        } finally {
            temporary.delete()
        }
    }.getOrDefault(false)

    fun remove(key: String) {
        runCatching {
            initialize()
            fileFor(key).delete()
            File(directory, fileFor(key).name + ".bak").delete()
        }
    }

    private fun touch(file: File) {
        lastAccess = maxOf(now(), lastAccess + 1)
        file.setLastModified(lastAccess)
    }

    private fun trim() {
        val files = directory.listFiles().orEmpty().filter { it.isFile && it.name.endsWith(".json") }
            .filter { file ->
                if (file.length() !in 1..maxEntryBytes.toLong()) { file.delete(); false } else true
            }
            .sortedBy { it.lastModified() }
        var size = files.sumOf { it.length() }
        var count = files.size
        files.forEach { file ->
            if (size > maxBytes || count > maxEntries) {
                val length = file.length()
                if (file.delete()) {
                    size -= length
                    count--
                }
            }
        }
    }
}
