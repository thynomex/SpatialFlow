package com.codetrio.spatialflow.util

import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.File
import java.io.IOException
import java.io.OutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** Lossless OpusTags updates for the Ogg/Opus container emitted by the download remuxer. */
internal object OggOpusTags {
    private const val MAX_COMMENTS = 16 * 1024 * 1024
    private val opusHead = "OpusHead".toByteArray()
    private val opusTags = "OpusTags".toByteArray()

    fun isOpus(file: File): Boolean = file.inputStream().use { input ->
        val magic = ByteArray(4)
        if (input.read(magic) != 4 || String(magic, Charsets.US_ASCII) != "OggS") return@use false
        input.channel.position(0)
        val page = readPage(DataInputStream(input)) ?: return@use false
        page.payload.startsWith(opusHead)
    }

    fun write(file: File, fields: Map<String, String>) {
        val output = File.createTempFile("opus-tags-", ".ogg", file.parentFile)
        try {
            DataInputStream(file.inputStream().buffered()).use { input ->
                output.outputStream().buffered().use { target ->
                    val first = readPage(input) ?: throw IOException("Missing Opus identification header")
                    require(first.payload.startsWith(opusHead)) { "Not an Ogg/Opus file" }
                    target.write(first.bytes())
                    var commentPage = readPage(input) ?: throw IOException("Missing OpusTags")
                    val template = commentPage
                    val packet = ByteArrayOutputStream()
                    var oldPages = 0
                    while (true) {
                        if (!commentPage.header.copyOfRange(14, 18).contentEquals(first.header.copyOfRange(14, 18)))
                            throw IOException("Multiplexed Opus metadata is unsupported")
                        packet.write(commentPage.payload)
                        if (packet.size() > MAX_COMMENTS) throw IOException("Opus metadata exceeds size limit")
                        oldPages++
                        val ends = commentPage.lacing.indices.filter { (commentPage.lacing[it].toInt() and 255) < 255 }
                        if (ends.isNotEmpty()) {
                            if (ends.size != 1 || ends[0] != commentPage.lacing.lastIndex)
                                throw IOException("OpusTags must end on its own header page")
                            break
                        }
                        commentPage = readPage(input) ?: throw IOException("Truncated OpusTags")
                    }
                    val updated = replaceComments(packet.toByteArray(), fields)
                    val newPages = writeComments(target, template, updated)
                    val delta = newPages - oldPages
                    while (true) {
                        val page = readPage(input) ?: break
                        val shifted = delta != 0 && page.header.copyOfRange(14, 18).contentEquals(first.header.copyOfRange(14, 18))
                        if (shifted) page.sequence += delta
                        target.write(page.bytes(recalculate = shifted))
                    }
                }
            }
            // Write and validate the replacement before touching a download or an existing song.
            val backup = File.createTempFile("opus-original-", ".ogg", file.parentFile)
            if (!backup.delete() || !file.renameTo(backup)) throw IOException("Unable to replace Opus tags")
            if (!output.renameTo(file)) {
                if (!backup.renameTo(file)) throw IOException("Unable to restore original Opus file: $backup")
                throw IOException("Unable to save Opus tags")
            }
            backup.delete()
        } finally { output.delete() }
    }

    private fun replaceComments(packet: ByteArray, fields: Map<String, String>): ByteArray {
        if (!packet.startsWith(opusTags)) throw IOException("Missing OpusTags packet")
        val bytes = ByteBuffer.wrap(packet).order(ByteOrder.LITTLE_ENDIAN).apply { position(8) }
        fun readString(): ByteArray {
            if (bytes.remaining() < 4) throw IOException("Truncated Opus comment")
            val length = bytes.int
            if (length < 0 || length > bytes.remaining()) throw IOException("Invalid Opus comment length")
            return ByteArray(length).also(bytes::get)
        }
        val vendor = readString()
        if (bytes.remaining() < 4) throw IOException("Missing Opus comment count")
        val count = bytes.int
        if (count !in 0..100_000) throw IOException("Invalid Opus comment count")
        val comments = ArrayList<ByteArray>(count + fields.size)
        repeat(count) {
            val comment = readString()
            val key = String(comment, Charsets.UTF_8).substringBefore('=')
            if (fields.keys.none { it.equals(key, true) }) comments.add(comment)
        }
        fields.forEach { (key, value) -> comments.add("$key=$value".toByteArray(Charsets.UTF_8)) }
        return ByteArrayOutputStream().also { output ->
            output.write(opusTags)
            output.writeIntLe(vendor.size); output.write(vendor)
            output.writeIntLe(comments.size)
            comments.forEach { output.writeIntLe(it.size); output.write(it) }
        }.toByteArray().also { if (it.size > MAX_COMMENTS) throw IOException("Opus metadata exceeds size limit") }
    }

    private fun writeComments(target: OutputStream, template: Page, packet: ByteArray): Int {
        val lengths = ByteArray(packet.size / 255 + 1) {
            if (it < packet.size / 255) 255.toByte() else (packet.size % 255).toByte()
        }
        var lace = 0
        var offset = 0
        var pages = 0
        while (lace < lengths.size) {
            val lacing = lengths.copyOfRange(lace, minOf(lace + 255, lengths.size))
            val size = lacing.sumOf { it.toInt() and 255 }
            val header = template.header.copyOf()
            header[5] = if (pages > 0) 1 else 0
            val incomplete = lace + lacing.size < lengths.size
            for (i in 6..13) header[i] = if (incomplete) 255.toByte() else 0
            val page = Page(header, lacing, packet.copyOfRange(offset, offset + size))
            page.sequence = template.sequence + pages
            target.write(page.bytes(recalculate = true))
            lace += lacing.size
            offset += size
            pages++
        }
        return pages
    }

    private class Page(val header: ByteArray, val lacing: ByteArray, val payload: ByteArray) {
        var sequence: Int
            get() = ByteBuffer.wrap(header, 18, 4).order(ByteOrder.LITTLE_ENDIAN).int
            set(value) { ByteBuffer.wrap(header, 18, 4).order(ByteOrder.LITTLE_ENDIAN).putInt(value) }
        fun bytes(recalculate: Boolean = false): ByteArray {
            header[26] = lacing.size.toByte()
            val result = header + lacing + payload
            if (recalculate) {
                for (i in 22..25) result[i] = 0
                var crc = 0
                result.forEach { byte ->
                    crc = crc xor ((byte.toInt() and 255) shl 24)
                    repeat(8) { crc = if (crc < 0) (crc shl 1) xor 0x04c11db7 else crc shl 1 }
                }
                ByteBuffer.wrap(result, 22, 4).order(ByteOrder.LITTLE_ENDIAN).putInt(crc)
            }
            return result
        }
    }

    private fun readPage(input: DataInputStream): Page? {
        val first = input.read()
        if (first < 0) return null
        val header = ByteArray(27).apply { this[0] = first.toByte() }
        input.readFully(header, 1, 26)
        if (String(header, 0, 4, Charsets.US_ASCII) != "OggS" || header[4].toInt() != 0)
            throw IOException("Invalid Ogg page")
        val lacing = ByteArray(header[26].toInt() and 255).also(input::readFully)
        val payload = ByteArray(lacing.sumOf { it.toInt() and 255 }).also(input::readFully)
        return Page(header, lacing, payload)
    }

    private fun ByteArray.startsWith(prefix: ByteArray) = size >= prefix.size && prefix.indices.all { this[it] == prefix[it] }
    private fun OutputStream.writeIntLe(value: Int) { write(ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putInt(value).array()) }
}
