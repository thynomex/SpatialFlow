package com.codetrio.spatialflow.util

import org.junit.Assert.*
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.EOFException
import java.util.concurrent.CancellationException

class DownloadTransferTest {
    @Test fun downloadsKeepTheirActualContainer() {
        assertEquals("webm", DownloadTransfer.extensionFor("audio/webm; codecs=opus"))
        assertEquals("m4a", DownloadTransfer.extensionFor("audio/mp4"))
        assertEquals("mp3", DownloadTransfer.extensionFor("audio/mpeg"))
    }

    @Test fun webmIsPublishedAsActualOggWhileOtherContainersStayTheSame() {
        assertEquals("ogg", DownloadTransfer.publicationExtensionFor("audio/webm; codecs=opus"))
        assertEquals("ogg", DownloadTransfer.publicationExtensionFor("audio/webm; codecs=vorbis"))
        assertEquals("m4a", DownloadTransfer.publicationExtensionFor("audio/mp4"))
        assertEquals("mp3", DownloadTransfer.publicationExtensionFor("audio/mpeg"))
    }

    @Test fun remuxCopiesAudioPacketsAndKeepsPathsAsSeparateArguments() {
        val input = "/data/downloads/Artist song [id].webm"
        val output = "/data/downloads/Artist song [id].ogg"
        assertArrayEquals(arrayOf(
            "-nostdin", "-y", "-i", input, "-map", "0:a:0", "-vn", "-c:a", "copy", "-f", "ogg", output
        ), DownloadTransfer.oggRemuxArguments(input, output))
    }

    @Test fun muxedFallbackIsDownloadedAsMp4ThenPublishedAsAudioOnlyM4a() {
        assertEquals("mp4", DownloadTransfer.extensionFor("video/mp4; codecs=avc1,mp4a"))
        assertEquals("m4a", DownloadTransfer.publicationExtensionFor("video/mp4"))
        assertArrayEquals(arrayOf(
            "-nostdin", "-y", "-i", "track.mp4", "-map", "0:a:0", "-vn", "-c:a", "copy",
            "-f", "ipod", "track.m4a"
        ), DownloadTransfer.audioRemuxArguments("track.mp4", "track.m4a", "video/mp4"))
    }

    @Test fun muxedWebmFallbackCopiesOnlyAudioToOgg() {
        assertEquals("webm", DownloadTransfer.extensionFor("video/webm"))
        assertEquals("ogg", DownloadTransfer.publicationExtensionFor("video/webm"))
        assertArrayEquals(DownloadTransfer.oggRemuxArguments("track.webm", "track.ogg"),
            DownloadTransfer.audioRemuxArguments("track.webm", "track.ogg", "video/webm"))
    }

    @Test fun transferCopiesBytesWithoutClaimingPublicationIsComplete() {
        val audio = ByteArray(100_000) { (it % 251).toByte() }
        val output = ByteArrayOutputStream()
        val progress = mutableListOf<Int>()
        val copied = DownloadTransfer.copy(ByteArrayInputStream(audio), output, audio.size.toLong(), onProgress = progress::add)
        assertEquals(audio.size.toLong(), copied)
        assertArrayEquals(audio, output.toByteArray())
        assertEquals(99, progress.last())
        assertEquals(progress.distinct(), progress)
    }

    @Test fun truncatedAudioCannotBePublishedAsComplete() {
        assertThrows(EOFException::class.java) {
            DownloadTransfer.copy(ByteArrayInputStream(ByteArray(12)), ByteArrayOutputStream(), 20)
        }
    }

    @Test fun emptyUnknownLengthAudioFails() {
        assertThrows(EOFException::class.java) {
            DownloadTransfer.copy(ByteArrayInputStream(byteArrayOf()), ByteArrayOutputStream(), -1)
        }
    }

    @Test fun validUnknownLengthAudioCompletes() {
        assertEquals(12L, DownloadTransfer.copy(ByteArrayInputStream(ByteArray(12)), ByteArrayOutputStream(), -1))
    }

    @Test fun cancellationStopsBeforeReadingMoreAudio() {
        val output = ByteArrayOutputStream()
        assertThrows(CancellationException::class.java) {
            DownloadTransfer.copy(ByteArrayInputStream(ByteArray(100_000)), output, 100_000, { throw CancellationException() })
        }
        assertEquals(0, output.size())
    }
}
