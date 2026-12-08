package com.codetrio.spatialflow.ui.canvas

import com.codetrio.spatialflow.data.innertube.SharedHttpClients
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.Call
import okhttp3.Callback
import okhttp3.Dns
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.IOException
import java.io.StringReader
import java.net.InetAddress
import java.net.Proxy
import java.net.UnknownHostException
import java.security.MessageDigest
import java.util.concurrent.TimeUnit

data class CanvasBackdropMetadata(val canvasUrl: String?, val expiresAtMillis: Long)

internal object CanvasNetworkPolicy {
    fun url(value: String?): HttpUrl? {
        if (value == null || value.length > 4096) return null
        val url = value.toHttpUrlOrNull() ?: return null
        if (!url.isHttps || url.port != 443 || url.username.isNotEmpty() || url.password.isNotEmpty() || url.fragment != null) return null
        val host = url.host.lowercase().trimEnd('.')
        if (!host.contains('.') && !host.contains(':')) return null
        if (host == "localhost" || host.endsWith(".localhost") || host.endsWith(".local") || host.endsWith(".internal")) return null
        if (host.contains(':')) {
            if (!runCatching { publicAddress(InetAddress.getByName(host)) }.getOrDefault(false)) return null
        } else if (host.all { it.isDigit() || it == '.' }) {
            val segments = host.split('.')
            if (segments.size != 4) return null
            val bytes = ByteArray(4) { index -> (segments[index].toIntOrNull()?.takeIf { it in 0..255 } ?: return null).toByte() }
            if (!publicAddress(InetAddress.getByAddress(bytes))) return null
        }
        return url
    }

    fun publicAddress(address: InetAddress): Boolean {
        if (address.isAnyLocalAddress || address.isLoopbackAddress || address.isLinkLocalAddress || address.isSiteLocalAddress || address.isMulticastAddress) return false
        val bytes = address.address
        val first = bytes[0].toInt() and 255
        val second = bytes[1].toInt() and 255
        if (bytes.size == 16) return first and 0xe0 == 0x20 && !(first == 0x20 && second == 0x02) &&
            !(first == 0x20 && second == 0x01 && ((bytes[2].toInt() and 255) < 2 || (bytes[2] == 0x0d.toByte() && bytes[3] == 0xb8.toByte())))
        return first != 0 && first != 10 && first != 127 && first < 224 &&
            !(first == 100 && second in 64..127) && !(first == 169 && second == 254) &&
            !(first == 172 && second in 16..31) && !(first == 192 && second == 168) &&
            !(first == 192 && second == 0) && !(first == 198 && second in 18..19) &&
            !(first == 198 && second == 51 && (bytes[2].toInt() and 255) == 100) &&
            !(first == 203 && second == 0 && (bytes[2].toInt() and 255) == 113)
    }

    fun parseMetadata(payload: String): String? {
        if (payload.length > 16384) throw IOException("Canvas metadata too large")
        return com.google.gson.stream.JsonReader(StringReader(payload)).use { reader ->
            if (reader.peek() != com.google.gson.stream.JsonToken.BEGIN_OBJECT) throw IOException("Canvas metadata must be an object")
            reader.beginObject()
            var canvas: String? = null
            var canvasSeen = false
            var fields = 0
            while (reader.hasNext()) {
                if (++fields > 32) throw IOException("Too many Canvas metadata fields")
                val name = reader.nextName()
                val token = reader.peek()
                if (token == com.google.gson.stream.JsonToken.BEGIN_OBJECT || token == com.google.gson.stream.JsonToken.BEGIN_ARRAY) throw IOException("Nested Canvas metadata is unsupported")
                if (name == "canvasUrl") {
                    if (canvasSeen) throw IOException("Duplicate Canvas URL")
                    canvasSeen = true
                    canvas = when (token) {
                        com.google.gson.stream.JsonToken.STRING -> url(reader.nextString())?.toString()
                        com.google.gson.stream.JsonToken.NULL -> { reader.nextNull(); null }
                        else -> throw IOException("Canvas URL must be a string")
                    }
                } else reader.skipValue()
            }
            reader.endObject()
            if (reader.peek() != com.google.gson.stream.JsonToken.END_DOCUMENT) throw IOException("Trailing Canvas metadata")
            canvas
        }
    }

    val client: OkHttpClient by lazy {
        SharedHttpClients.api.newBuilder().followRedirects(false).followSslRedirects(false).proxy(Proxy.NO_PROXY)
            .dns { hostname ->
                Dns.SYSTEM.lookup(hostname).also { addresses ->
                    if (addresses.isEmpty() || addresses.any { !publicAddress(it) }) throw UnknownHostException("Canvas requires public addresses")
                }
            }
            .callTimeout(8, TimeUnit.SECONDS).build()
    }
}

class CanvasBackdropRepository(
    cacheDirectory: File,
    private val nowMillis: () -> Long = System::currentTimeMillis
) {
    private val directory = File(cacheDirectory, "canvas-metadata-v1")
    private val mutex = Mutex()
    private val memory = object : LinkedHashMap<String, CanvasBackdropMetadata>(32, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, CanvasBackdropMetadata>?): Boolean = size > MEMORY_ENTRIES
    }

    suspend fun get(trackKey: String, metadataUrl: String? = null): CanvasBackdropMetadata? = withContext(Dispatchers.IO) {
        if (trackKey.isBlank() || trackKey.length > 2048 || (metadataUrl?.length ?: 0) > 4096) return@withContext null
        val key = digest(trackKey + "\n" + metadataUrl.orEmpty())
        mutex.withLock {
            memory[key]?.takeIf { it.expiresAtMillis > nowMillis() }?.let { return@withContext it }
            readDisk(key)?.let { memory[key] = it; return@withContext it }
        }
        val endpoint = CanvasNetworkPolicy.url(metadataUrl) ?: return@withContext null
        val metadata = try {
            val payload = CanvasNetworkPolicy.client.newCall(Request.Builder().url(endpoint).header("Accept", "application/json").build()).boundedText()
            val canvasUrl = CanvasNetworkPolicy.parseMetadata(payload)
            CanvasBackdropMetadata(canvasUrl, nowMillis() + if (canvasUrl == null) NEGATIVE_TTL else TTL)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            return@withContext null
        }
        mutex.withLock { memory[key] = metadata; writeDisk(key, metadata) }
        metadata
    }

    /** An expired remote URL is still a valid key for media already on this device. */
    suspend fun offline(trackKey: String): String? = withContext(Dispatchers.IO) {
        val key = digest(trackKey + "\n")
        mutex.withLock { memory[key]?.canvasUrl ?: readDisk(key, allowExpired = true)?.canvasUrl }
    }

    suspend fun clear() = withContext(Dispatchers.IO) {
        mutex.withLock {
            memory.clear()
            directory.listFiles()?.filter { it.isFile }?.forEach(File::delete)
        }
    }

    suspend fun store(trackKey: String, canvasUrl: String?, metadataUrl: String? = null) = withContext(Dispatchers.IO) {
        if (trackKey.isBlank() || trackKey.length > 2048 || (metadataUrl?.length ?: 0) > 4096) return@withContext
        val safeUrl = CanvasNetworkPolicy.url(canvasUrl)?.toString()
        val metadata = CanvasBackdropMetadata(safeUrl, nowMillis() + if (safeUrl == null) NEGATIVE_TTL else TTL)
        val key = digest(trackKey + "\n" + metadataUrl.orEmpty())
        mutex.withLock { memory[key] = metadata; writeDisk(key, metadata) }
    }

    private fun readDisk(key: String, allowExpired: Boolean = false): CanvasBackdropMetadata? = try {
        val file = File(directory, key)
        if (!file.isFile || file.length() > MAX_DISK_ENTRY) null else DataInputStream(file.inputStream().buffered()).use { input ->
            if (input.readInt() != 1) return@use null
            val expiry = input.readLong()
            val raw = input.readUTF()
            val url = raw.takeIf(String::isNotEmpty)?.let { CanvasNetworkPolicy.url(it)?.toString() ?: return@use null }
            if ((!allowExpired && expiry <= nowMillis()) || expiry > nowMillis() + TTL) null
            else CanvasBackdropMetadata(url, expiry).also { file.setLastModified(nowMillis()) }
        }
    } catch (_: IOException) { null }

    private fun writeDisk(key: String, metadata: CanvasBackdropMetadata) {
        try {
            if (!directory.isDirectory && !directory.mkdirs()) return
            val destination = File(directory, key)
            val pending = File.createTempFile("canvas-", ".tmp", directory)
            try {
                DataOutputStream(pending.outputStream().buffered()).use { output ->
                    output.writeInt(1)
                    output.writeLong(metadata.expiresAtMillis)
                    output.writeUTF(metadata.canvasUrl.orEmpty())
                }
                if (!pending.renameTo(destination)) { destination.delete(); pending.renameTo(destination) }
            } finally { pending.delete() }
            directory.listFiles()?.filter { it.isFile }?.sortedByDescending(File::lastModified)?.drop(DISK_ENTRIES)?.forEach(File::delete)
        } catch (_: IOException) { }
    }

    private fun digest(value: String): String = MessageDigest.getInstance("SHA-256").digest(value.toByteArray(Charsets.UTF_8))
        .joinToString("") { "%02x".format(it) }

    companion object {
        internal const val MEMORY_ENTRIES = 32
        internal const val DISK_ENTRIES = 96
        private const val MAX_DISK_ENTRY = 8192L
        private const val TTL = 24 * 60 * 60 * 1000L
        private const val NEGATIVE_TTL = 15 * 60 * 1000L
    }
}

private suspend fun Call.boundedText(): String = suspendCancellableCoroutine { continuation ->
    continuation.invokeOnCancellation { cancel() }
    enqueue(object : Callback {
        override fun onFailure(call: Call, error: IOException) {
            if (continuation.isActive) continuation.resumeWith(Result.failure(error))
        }
        override fun onResponse(call: Call, response: Response) {
            val result = runCatching {
                response.use {
                    if (!it.isSuccessful) throw IOException("Canvas metadata HTTP ${it.code}")
                    val source = it.body.source()
                    if (it.body.contentLength() > 16384 || source.request(16385)) throw IOException("Canvas metadata too large")
                    source.readUtf8()
                }
            }
            if (continuation.isActive) continuation.resumeWith(result)
        }
    })
}
