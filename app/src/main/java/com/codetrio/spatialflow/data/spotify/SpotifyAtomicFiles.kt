package com.codetrio.spatialflow.data.spotify

import java.io.File
import java.io.FileOutputStream
import java.io.IOException

internal object SpotifyAtomicFiles {
    fun write(file: File, bytes: ByteArray) {
        val directory = file.parentFile ?: throw IOException("Cache directory is missing")
        if (!directory.isDirectory && !directory.mkdirs()) throw IOException("Cannot create cache directory")
        val temporary = File.createTempFile("${file.name}.", ".tmp", directory)
        try {
            FileOutputStream(temporary).use { output ->
                output.write(bytes)
                output.fd.sync()
            }
            if (!temporary.renameTo(file)) throw IOException("Cannot atomically replace cache file")
        } finally {
            temporary.delete()
        }
    }
}
