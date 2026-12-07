package com.codetrio.spatialflow.ui

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.media.ExifInterface
import java.io.ByteArrayOutputStream
import java.io.InputStream
import kotlin.math.roundToInt

internal data class TagArtworkSize(val sampleSize: Int, val width: Int, val height: Int)

/** Bounds decoding memory before pixels are allocated, then preserves aspect ratio. */
internal fun tagArtworkSize(width: Int, height: Int, maxEdge: Int = 1200): TagArtworkSize {
    require(width > 0 && height > 0 && maxEdge > 0) { "Invalid cover art dimensions" }
    val edge = maxOf(width, height)
    var sample = 1
    while (edge / sample / 2 >= maxEdge) sample *= 2
    val scale = minOf(1.0, maxEdge.toDouble() / edge)
    return TagArtworkSize(sample, (width * scale).roundToInt().coerceAtLeast(1),
        (height * scale).roundToInt().coerceAtLeast(1))
}

/** Reads bounded pixels rather than retaining a camera photo's original encoded bytes. */
internal fun encodeTagArtwork(openStream: () -> InputStream?): ByteArray {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    openStream()?.use {
        BitmapFactory.decodeStream(it, null, bounds)
        Unit
    }
        ?: error("Unable to read selected cover art")
    val target = tagArtworkSize(bounds.outWidth, bounds.outHeight)
    val orientation = try {
        openStream()?.use { ExifInterface(it).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL) }
            ?: ExifInterface.ORIENTATION_NORMAL
    } catch (_: Exception) { ExifInterface.ORIENTATION_NORMAL }
    val decoded = openStream()?.use { BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply {
        inSampleSize = target.sampleSize
        inPreferredConfig = Bitmap.Config.ARGB_8888
    }) } ?: error("Unable to decode selected cover art")
    val owned = ArrayList<Bitmap>()
    owned.add(decoded)
    try {
        var image = Bitmap.createScaledBitmap(decoded, target.width, target.height, true).also { owned.add(it) }
        val matrix = Matrix().apply {
            when (orientation) {
                ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> setScale(-1f, 1f)
                ExifInterface.ORIENTATION_ROTATE_180 -> setRotate(180f)
                ExifInterface.ORIENTATION_FLIP_VERTICAL -> setScale(1f, -1f)
                ExifInterface.ORIENTATION_TRANSPOSE -> { setRotate(90f); postScale(-1f, 1f) }
                ExifInterface.ORIENTATION_ROTATE_90 -> setRotate(90f)
                ExifInterface.ORIENTATION_TRANSVERSE -> { setRotate(-90f); postScale(-1f, 1f) }
                ExifInterface.ORIENTATION_ROTATE_270 -> setRotate(270f)
            }
        }
        if (!matrix.isIdentity) image = Bitmap.createBitmap(image, 0, 0, image.width, image.height, matrix, true)
            .also { owned.add(it) }
        if (image.hasAlpha()) {
            val flat = Bitmap.createBitmap(image.width, image.height, Bitmap.Config.ARGB_8888).also { owned.add(it) }
            Canvas(flat).apply { drawColor(Color.WHITE); drawBitmap(image, 0f, 0f, null) }
            image = flat
        }
        return ByteArrayOutputStream().use { output ->
            check(image.compress(Bitmap.CompressFormat.JPEG, 85, output)) { "Unable to encode cover art" }
            output.toByteArray()
        }
    } finally {
        owned.distinct().forEach { it.recycle() }
    }
}
