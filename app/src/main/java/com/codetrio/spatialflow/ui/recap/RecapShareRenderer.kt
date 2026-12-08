package com.codetrio.spatialflow.ui.recap

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Shader
import android.graphics.Typeface
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream

object RecapShareRenderer {
    suspend fun renderPng(slide: RecapStorySlide, accentColor: Int = Color.rgb(113, 80, 214), artistArtwork: Bitmap? = null): ByteArray = withContext(Dispatchers.Default) {
        val bitmap = Bitmap.createBitmap(1080, 1920, Bitmap.Config.ARGB_8888)
        try {
            val canvas = Canvas(bitmap)
            val paint = Paint(Paint.ANTI_ALIAS_FLAG)
            paint.shader = LinearGradient(0f, 0f, 1080f, 1920f, intArrayOf(accentColor, Color.rgb(16, 14, 29)), null, Shader.TileMode.CLAMP)
            canvas.drawRect(0f, 0f, 1080f, 1920f, paint)
            paint.shader = null
            paint.color = Color.WHITE
            fun text(value: String, baseline: Float, size: Float, bold: Boolean = false, available: Float = 904f) {
                paint.textSize = size
                paint.typeface = Typeface.create("sans-serif", if (bold) Typeface.BOLD else Typeface.NORMAL)
                val length = paint.breakText(value, true, available, null)
                val fitted = if (length >= value.length) value else value.take((length - 1).coerceAtLeast(0)).trimEnd() + "…"
                canvas.drawText(fitted, 88f, baseline, paint)
            }
            text("SPATIALFLOW / YOUR RECAP", 150f, 30f, true)
            text(slide.period.label, 230f, 38f)
            text("${slide.totalMinutes}", 510f, 170f, true)
            text("minutes of music", 580f, 52f)
            text("${slide.tracksPlayed} tracks played", 700f, 44f)
            text("YOUR TOP TRACK", 910f, 30f, true)
            text(slide.topTracks.firstOrNull()?.title ?: "Your next favorite is waiting", 990f, 58f, true)
            text(slide.topTracks.firstOrNull()?.artist.orEmpty(), 1055f, 42f)
            text("YOUR TOP ARTIST", 1220f, 30f, true)
            text(slide.topArtists.firstOrNull()?.name ?: "Keep listening", 1300f, 58f, true, if (artistArtwork == null) 904f else 684f)
            artistArtwork?.let { art ->
                val side = minOf(art.width, art.height)
                val x = (art.width - side) / 2
                val y = (art.height - side) / 2
                canvas.drawBitmap(art, android.graphics.Rect(x, y, x + side, y + side),
                    android.graphics.Rect(812, 1172, 992, 1352), Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG))
            }
            text(slide.personality.title, 1560f, 58f, true)
            text("Made from your listening history.", 1770f, 30f)
            ByteArrayOutputStream().use { output ->
                check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, output)) { "Could not export the recap image." }
                output.toByteArray()
            }
        } finally { bitmap.recycle() }
    }
}
