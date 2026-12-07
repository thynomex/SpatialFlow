package com.codetrio.spatialflow.util

import java.io.EOFException
import java.io.InputStream
import java.io.OutputStream

internal object DownloadTransfer {
    fun extensionFor(mimeType: String): String = when (mimeType.substringBefore(';').trim().lowercase()) {
        "audio/webm", "video/webm" -> "webm"
        "video/mp4" -> "mp4"
        "audio/ogg", "application/ogg" -> "ogg"
        "audio/opus" -> "opus"
        "audio/mpeg", "audio/mp3" -> "mp3"
        "audio/aac" -> "aac"
        "audio/mp4", "audio/x-m4a" -> "m4a"
        else -> throw IllegalArgumentException("Unsupported audio format: $mimeType")
    }

    fun publicationExtensionFor(mimeType: String): String =
        when (val extension = extensionFor(mimeType)) {
            "webm" -> "ogg"
            "mp4" -> "m4a"
            else -> extension
        }

    /** Ogg accepts the Opus/Vorbis packets directly. No decoding, encoding or audio loss is needed. */
    fun oggRemuxArguments(inputPath: String, outputPath: String): Array<String> = arrayOf(
        "-nostdin", "-y", "-i", inputPath, "-map", "0:a:0", "-vn", "-c:a", "copy",
        "-f", "ogg", outputPath
    )

    /** MP4 fallback audio is copied into an audio-only M4A rather than publishing a music video. */
    fun audioRemuxArguments(inputPath: String, outputPath: String, mimeType: String): Array<String> =
        when (publicationExtensionFor(mimeType)) {
            "ogg" -> oggRemuxArguments(inputPath, outputPath)
            "m4a" -> arrayOf(
                "-nostdin", "-y", "-i", inputPath, "-map", "0:a:0", "-vn", "-c:a", "copy",
                "-f", "ipod", outputPath
            )
            else -> throw IllegalArgumentException("Unsupported audio remux format: $mimeType")
        }

    fun copy(
        input: InputStream,
        output: OutputStream,
        expectedBytes: Long,
        checkActive: () -> Unit = {},
        onProgress: (Int) -> Unit = {}
    ): Long {
        val buffer = ByteArray(128 * 1024)
        var copied = 0L
        var lastProgress = -1
        while (true) {
            checkActive()
            val count = input.read(buffer)
            if (count == -1) break
            if (count == 0) continue
            output.write(buffer, 0, count)
            copied += count
            if (expectedBytes > 0) {
                val progress = ((copied.toDouble() / expectedBytes) * 100).toInt().coerceIn(0, 99)
                if (progress != lastProgress) {
                    lastProgress = progress
                    onProgress(progress)
                }
            }
        }
        if (copied == 0L || expectedBytes > 0 && copied != expectedBytes) {
            throw EOFException("Incomplete audio download: $copied of $expectedBytes bytes")
        }
        return copied
    }
}
