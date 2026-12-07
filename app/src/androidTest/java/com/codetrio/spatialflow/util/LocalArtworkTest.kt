package com.codetrio.spatialflow.util

import android.graphics.Bitmap
import android.graphics.Color
import android.media.MediaMetadataRetriever
import android.media.MediaExtractor
import android.net.Uri
import android.util.Log
import androidx.core.content.FileProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import coil.imageLoader
import com.codetrio.spatialflow.model.SongItem
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.jaudiotagger.audio.AudioFileIO
import org.jaudiotagger.tag.images.StandardArtwork
import org.junit.After
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

@RunWith(AndroidJUnit4::class)
class LocalArtworkTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context get() = instrumentation.targetContext
    private val files = mutableListOf<File>()

    @After fun cleanup() { files.forEach(File::delete) }

    @Test fun sameAlbumIdUsesDistinctActualEmbeddedCovers(): Unit = runBlocking {
        val red = song(fixture("red.mp3"), 101L)
        val blue = song(fixture("blue.mp3"), 102L)
        assertEquals(red.albumId, blue.albumId)
        assertNotEquals(red.getArtworkCacheKey(), blue.getArtworkCacheKey())
        assertColor(load(red), red = true)
        assertColor(load(blue), red = false)
        // Loading the first item again must not reuse the second item's decoded image.
        assertColor(load(red), red = true)
    }

    @Test fun contentUriOnlyArtworkLoadsAndDecodesAtRequestedSize(): Unit = runBlocking {
        val red = song(fixture("red.mp3"), 103L, path = null)
        val bitmap = withContext(Dispatchers.Main) {
            // The actual entry point called by Compose may run on Main; extraction cannot.
            LocalArtwork.loadBitmap(context, red.getArtworkModel(), 16)
        }
        assertColor(bitmap, red = true)
        assertTrue("512px source should decode at 16px, got ${bitmap?.width}x${bitmap?.height}",
            bitmap != null && bitmap.width <= 16 && bitmap.height <= 16)
    }

    @Test fun sameSongTagEditEvictsDecodedCacheAndLoadsNewCover(): Unit = runBlocking {
        val file = fixture("red.mp3")
        val item = song(file, 104L)
        assertColor(load(item), red = true)
        val oldKey = item.getArtworkCacheKey()
        assertTrue(context.imageLoader.memoryCache!!.keys.any { it.key == oldKey })
        fixture("blue.mp3").copyTo(file, overwrite = true)
        withContext(Dispatchers.Main) { LocalArtwork.invalidate(item) }
        assertNotEquals(oldKey, item.getArtworkCacheKey())
        assertFalse(context.imageLoader.memoryCache!!.keys.any { it.key == oldKey })
        assertColor(load(item), red = false)
    }

    @Test fun missingCoverUsesDefaultAndInvalidationClearsNegativeCache(): Unit = runBlocking {
        val file = fixture("untagged.ogg")
        val item = song(file, 105L)
        assertNull(load(item))
        assertNull(load(item))
        fixture("blue.mp3").copyTo(file, overwrite = true)
        withContext(Dispatchers.Main) { LocalArtwork.invalidate(item) }
        assertColor(load(item), red = false)
    }

    @Test fun unavailableContentUriFallsBackToExactFilePath(): Unit = runBlocking {
        val file = fixture("red.mp3")
        val item = song(file, 106L).apply { contentUri = Uri.parse("content://missing.artwork.provider/106") }
        assertColor(load(item), red = true)
    }

    @Test fun scannerArtworkVersionChangesTheCacheIdentity(): Unit = runBlocking {
        val file = fixture("red.mp3")
        val first = song(file, 107L).apply { artworkVersion = 10L }
        val refreshed = song(file, 107L).apply { artworkVersion = 11L }
        assertEquals(first, refreshed) // Playback identity remains ID-based.
        assertNotEquals(first.getArtworkCacheKey(), refreshed.getArtworkCacheKey())
        assertEquals(first.contentUri, first.getAlbumArtUri())
    }

    @Test fun downloadedOpusCoverLoadsWithContentUriOnly(): Unit = runBlocking {
        val file = fixture("untagged.ogg")
        val png = instrumentation.context.assets.open("artwork/blue.png").use { it.readBytes() }
        withContext(Dispatchers.IO) {
            val audioBefore = audioPages(file.readBytes())
            LocalAudioTagWriter.write(file, "Opus download", "Artist", artworkBytes = png, artworkMimeType = "image/png")
            assertArrayEquals("Tagging must retain every original audio page payload", audioBefore, audioPages(file.readBytes()))
            val extractor = MediaExtractor()
            try {
                extractor.setDataSource(file.absolutePath)
                assertEquals("audio/opus", extractor.getTrackFormat(0).getString("mime"))
                extractor.selectTrack(0)
                assertTrue(extractor.readSampleData(java.nio.ByteBuffer.allocate(65536), 0) > 0)
            } finally { extractor.release() }
            val retriever = MediaMetadataRetriever()
            try {
                retriever.setDataSource(file.absolutePath)
                Log.i("LocalArtworkTest", "API ${android.os.Build.VERSION.SDK_INT} native downloaded Opus picture bytes=${retriever.embeddedPicture?.size ?: 0}")
            } finally { retriever.release() }
            assertArrayEquals(png, file.inputStream().use(EmbeddedArtworkReader::read))
        }
        assertColor(load(song(file, 108L, path = null)), red = false)
    }

    @Test fun jaudiotaggerVorbisCoverLoadsWithContentUriOnly(): Unit = runBlocking {
        val file = fixture("untagged-vorbis.ogg")
        val png = instrumentation.context.assets.open("artwork/red.png").use { it.readBytes() }
        withContext(Dispatchers.IO) {
            LocalAudioTagWriter.write(file, "Vorbis track", "Artist", artworkBytes = png, artworkMimeType = "image/png")
            val retriever = MediaMetadataRetriever()
            try {
                retriever.setDataSource(file.absolutePath)
                Log.i("LocalArtworkTest", "API ${android.os.Build.VERSION.SDK_INT} native jaudiotagger Vorbis picture bytes=${retriever.embeddedPicture?.size ?: 0}")
            } finally { retriever.release() }
            assertArrayEquals(png, file.inputStream().use(EmbeddedArtworkReader::read))
        }
        assertColor(load(song(file, 109L, path = null)), red = true)
    }

    @Test fun sharedTagWriterEmbedsMp3M4aAndFlacCovers(): Unit = runBlocking {
        val png = instrumentation.context.assets.open("artwork/blue.png").use { it.readBytes() }
        listOf("red.mp3", "untagged.m4a", "untagged.flac").forEachIndexed { index, name ->
            val file = fixture(name)
            withContext(Dispatchers.IO) {
                LocalAudioTagWriter.write(file, "Edited $name", "Artist", artworkBytes = png, artworkMimeType = "image/png")
            }
            assertColor(load(song(file, 110L + index, path = null)), red = false)
        }
    }

    private fun audioPages(bytes: ByteArray): ByteArray {
        val output = java.io.ByteArrayOutputStream()
        var position = 0
        while (position < bytes.size) {
            val count = bytes[position + 26].toInt() and 255
            val length = (0 until count).sumOf { bytes[position + 27 + it].toInt() and 255 }
            // Header metadata pages have granule zero or -1; this fixture's audio ends at >0.
            val granule = java.nio.ByteBuffer.wrap(bytes, position + 6, 8).order(java.nio.ByteOrder.LITTLE_ENDIAN).long
            if (granule > 0) output.write(bytes, position + 27 + count, length)
            position += 27 + count + length
        }
        return output.toByteArray()
    }

    private fun fixture(name: String): File {
        val extension = name.substringAfterLast('.')
        val output = File.createTempFile("song-artwork-", ".$extension", context.cacheDir)
        instrumentation.context.assets.open("artwork/$name").use { input -> output.outputStream().use(input::copyTo) }
        files.add(output)
        return output
    }

    private fun song(file: File, id: Long, path: String? = file.absolutePath) =
        SongItem(id, "Track $id", "Artist", 777L, path, 200L, 0L).apply {
            contentUri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
        }

    private suspend fun load(song: SongItem) = LocalArtwork.loadBitmap(context, song.getArtworkModel(), 32)

    private fun assertColor(bitmap: Bitmap?, red: Boolean) {
        assertNotNull("Expected this song's embedded artwork", bitmap)
        val color = bitmap!!.getPixel(bitmap.width / 2, bitmap.height / 2)
        if (red) assertTrue("Expected red, got $color", Color.red(color) > Color.blue(color) + 100)
        else assertTrue("Expected blue, got $color", Color.blue(color) > Color.red(color) + 100)
    }
}
