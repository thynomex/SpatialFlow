package com.lumen.audio.util

import okio.ByteString.Companion.toByteString
import org.junit.Assert.*
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder

class EmbeddedArtworkReaderTest {
    @Test fun readsVorbisPictureComments() {
        val picture = byteArrayOf(1, 2, 3, 4)
        assertArrayEquals(picture, EmbeddedArtworkReader.read(ogg(comments(picture, opus = false)).inputStream()))
    }

    @Test fun readsOpusPictureCommentsAcrossOggPages() {
        val picture = ByteArray(800) { it.toByte() }
        val packet = comments(picture, opus = true)
        val first = page(packet.copyOfRange(0, 510), continued = true)
        val last = page(packet.copyOfRange(510, packet.size))
        assertArrayEquals(picture, EmbeddedArtworkReader.read((first + last).inputStream()))
    }

    @Test fun readsFlacPictureBlock() {
        val picture = byteArrayOf(12, 34, 56)
        val block = pictureBlock(picture)
        val flac = "fLaC".toByteArray() + byteArrayOf(0x86.toByte(), 0, 0, block.size.toByte()) + block
        assertArrayEquals(picture, EmbeddedArtworkReader.read(flac.inputStream()))
    }

    @Test fun readsFlacVorbisCommentPicture() {
        val picture = byteArrayOf(21, 43, 65, 87)
        val comment = ("METADATA_BLOCK_PICTURE=" + pictureBlock(picture).toByteString().base64()).toByteArray()
        val vorbisComment = little(0) + little(1) + little(comment.size) + comment
        val len = vorbisComment.size
        val header = byteArrayOf(
            0x84.toByte(),
            ((len ushr 16) and 0xFF).toByte(),
            ((len ushr 8) and 0xFF).toByte(),
            (len and 0xFF).toByte()
        )
        val flac = "fLaC".toByteArray() + header + vorbisComment
        assertArrayEquals(picture, EmbeddedArtworkReader.read(flac.inputStream()))
    }

    @Test fun corruptOrMissingEmbeddedPictureIsAbsent() {
        assertNull(EmbeddedArtworkReader.read(byteArrayOf(1, 2).inputStream()))
        assertNull(EmbeddedArtworkReader.read("not an audio file".byteInputStream()))
        assertNull(EmbeddedArtworkReader.read(ogg("OpusTags".toByteArray() + ByteArray(4) { 127 }).inputStream()))
    }

    private fun comments(picture: ByteArray, opus: Boolean): ByteArray {
        val comment = ("METADATA_BLOCK_PICTURE=" + pictureBlock(picture).toByteString().base64()).toByteArray()
        val prefix = if (opus) "OpusTags".toByteArray() else byteArrayOf(3) + "vorbis".toByteArray()
        return prefix + little(0) + little(1) + little(comment.size) + comment
    }

    private fun pictureBlock(picture: ByteArray): ByteArray = ByteArrayOutputStream().also { output ->
        DataOutputStream(output).use { data ->
            data.writeInt(3); data.writeInt(9); data.writeBytes("image/png"); data.writeInt(0)
            repeat(4) { data.writeInt(32) }; data.writeInt(picture.size); data.write(picture)
        }
    }.toByteArray()

    private fun little(value: Int) = ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putInt(value).array()
    private fun ogg(packet: ByteArray) = page(packet)
    private fun page(packet: ByteArray, continued: Boolean = false): ByteArray {
        val full = packet.size / 255
        val lengths = ByteArray(full + if (continued) 0 else 1) { index ->
            if (index < full) 255.toByte() else (packet.size % 255).toByte()
        }
        val header = ByteArray(23).apply { this[22] = lengths.size.toByte() }
        return "OggS".toByteArray() + header + lengths + packet
    }
}
