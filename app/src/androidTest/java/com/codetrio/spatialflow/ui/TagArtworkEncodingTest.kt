package com.codetrio.spatialflow.ui

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.media.ExifInterface
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class TagArtworkEncodingTest {
    @Test fun cameraImageIsEmbeddedAsBoundedJpeg() {
        val source = Bitmap.createBitmap(4000, 3000, Bitmap.Config.ARGB_8888)
        val bytes = try {
            source.eraseColor(Color.BLUE)
            ByteArrayOutputStream().use { output ->
                source.compress(Bitmap.CompressFormat.JPEG, 95, output)
                output.toByteArray()
            }
        } finally { source.recycle() }
        val encoded = encodeTagArtwork { ByteArrayInputStream(bytes) }
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(encoded, 0, encoded.size, bounds)
        assertEquals(1200, bounds.outWidth)
        assertEquals(900, bounds.outHeight)
        assertEquals("image/jpeg", bounds.outMimeType)
        assertTrue(encoded.size < bytes.size)
    }

    @Test fun cameraOrientationIsAppliedBeforeExifIsRemovedByJpegEncoding() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val file = File.createTempFile("tag-artwork-", ".jpg", context.cacheDir)
        val source = Bitmap.createBitmap(640, 320, Bitmap.Config.ARGB_8888)
        try {
            file.outputStream().use { source.compress(Bitmap.CompressFormat.JPEG, 90, it) }
            ExifInterface(file.absolutePath).apply {
                setAttribute(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_ROTATE_90.toString())
                saveAttributes()
            }
            val encoded = encodeTagArtwork { file.inputStream() }
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(encoded, 0, encoded.size, bounds)
            assertEquals(320, bounds.outWidth)
            assertEquals(640, bounds.outHeight)
        } finally { source.recycle(); file.delete() }
    }

    @Test fun invalidCoverFailsBeforeAnyPixelsAreAllocated() {
        try {
            encodeTagArtwork { ByteArrayInputStream(byteArrayOf(1, 2, 3)) }
            throw AssertionError("Invalid image was accepted")
        } catch (_: IllegalArgumentException) {
            // Invalid decoder bounds are rejected by the shared sizing helper.
        }
    }
}
