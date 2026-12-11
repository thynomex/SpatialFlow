package com.lumen.audio.util

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import okio.ByteString.Companion.decodeBase64

/** Reads only container headers, never the audio payload or an album-level thumbnail. */
internal object EmbeddedArtworkReader {
    private const val MAX_HEADER_BYTES = 16 * 1024 * 1024

    fun read(input: InputStream): ByteArray? = try {
        val stream = DataInputStream(input.buffered())
        val magic = ByteArray(4)
        stream.readFully(magic)
        when (String(magic, Charsets.US_ASCII)) {
            "OggS" -> readOgg(stream)
            "fLaC" -> readFlac(stream)
            else -> null
        }
    } catch (_: java.io.IOException) { null } catch (_: IllegalArgumentException) { null }
        catch (_: java.nio.BufferUnderflowException) { null }

    private fun readOgg(stream: DataInputStream): ByteArray? {
        val packet = ByteArrayOutputStream()
        var consumed = 4
        while (consumed < MAX_HEADER_BYTES) {
            val header = ByteArray(23) // OggS was consumed before entering this page.
            stream.readFully(header)
            val lacing = ByteArray(header[22].toInt() and 255)
            stream.readFully(lacing)
            consumed += 23 + lacing.size
            for (lace in lacing) {
                val length = lace.toInt() and 255
                consumed += length
                if (consumed > MAX_HEADER_BYTES) return null
                val segment = ByteArray(length)
                stream.readFully(segment)
                packet.write(segment)
                if (length < 255) {
                    val bytes = packet.toByteArray()
                    packet.reset()
                    val offset = when {
                        bytes.hasPrefix("OpusTags".toByteArray()) -> 8
                        bytes.hasPrefix(byteArrayOf(3) + "vorbis".toByteArray()) -> 7
                        else -> -1
                    }
                    if (offset >= 0) return readComments(bytes, offset)
                    // Identification/setup are small. Do not scan an entire stream without tags.
                    if (!bytes.hasPrefix("OpusHead".toByteArray()) &&
                        !bytes.hasPrefix(byteArrayOf(1) + "vorbis".toByteArray())) return null
                }
            }
            val magic = ByteArray(4)
            stream.readFully(magic)
            if (String(magic, Charsets.US_ASCII) != "OggS") return null
            consumed += 4
        }
        return null
    }

    private fun readComments(bytes: ByteArray, offset: Int): ByteArray? {
        val comments = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN).apply { position(offset) }
        fun nextBytes(): ByteArray? {
            if (comments.remaining() < 4) return null
            val count = comments.int
            if (count < 0 || count > comments.remaining()) return null
            return ByteArray(count).also(comments::get)
        }
        nextBytes() ?: return null // vendor
        if (comments.remaining() < 4) return null
        val count = comments.int
        if (count !in 0..100_000) return null
        repeat(count) {
            val comment = nextBytes() ?: return null
            val text = String(comment, Charsets.UTF_8)
            val separator = text.indexOf('=')
            if (separator > 0) {
                val key = text.substring(0, separator)
                if (key.equals("METADATA_BLOCK_PICTURE", true)) {
                    text.substring(separator + 1).decodeBase64()?.toByteArray()?.let(::pictureBlock)?.let { return it }
                }
                if (key.equals("COVERART", true)) {
                    text.substring(separator + 1).decodeBase64()?.toByteArray()?.let { return it }
                }
            }
        }
        return null
    }

    private fun readFlac(stream: DataInputStream): ByteArray? {
        var consumed = 4
        do {
            val type = stream.readUnsignedByte()
            val blockType = type and 127
            val length = (stream.readUnsignedByte() shl 16) or (stream.readUnsignedByte() shl 8) or stream.readUnsignedByte()
            consumed += 4 + length
            if (consumed > MAX_HEADER_BYTES) return null
            when (blockType) {
                6 -> pictureBlock(ByteArray(length).also(stream::readFully))?.let { return it }
                4 -> readComments(ByteArray(length).also(stream::readFully), 0)?.let { return it }
                else -> {
                    var remaining = length
                    while (remaining > 0) {
                        val skipped = stream.skipBytes(remaining)
                        if (skipped <= 0) return null
                        remaining -= skipped
                    }
                }
            }
        } while (type and 128 == 0)
        return null
    }

    private fun pictureBlock(bytes: ByteArray): ByteArray? {
        val block = DataInputStream(ByteArrayInputStream(bytes))
        block.readInt() // picture type
        repeat(2) { // MIME type and description
            val length = block.readInt()
            if (length < 0 || length > block.available() || block.skipBytes(length) != length) return null
        }
        repeat(4) { block.readInt() } // width, height, depth, indexed colors
        val length = block.readInt()
        if (length <= 0 || length > block.available() || length > MAX_HEADER_BYTES) return null
        return ByteArray(length).also(block::readFully)
    }

    private fun ByteArray.hasPrefix(prefix: ByteArray): Boolean =
        size >= prefix.size && prefix.indices.all { this[it] == prefix[it] }
}
