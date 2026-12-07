package com.codetrio.spatialflow.ui.player

import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.graphics.*
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import androidx.core.content.FileProvider
import com.codetrio.spatialflow.BuildConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File

object LyricShareCardRenderer {
    const val MAX_LINES = 5
    /** Keep source order, including intentional repeated lyrics at distinct indices. */
    fun selectedLines(lines: List<String>, indices: Set<Int>): List<String> {
        require(indices.size in 1..MAX_LINES) { "Select 1 to 5 lines" }
        require(indices.all { it in lines.indices && lines[it].isNotBlank() }) { "Select nonblank lyric lines" }
        return indices.sorted().map { lines[it].trim().replace(Regex("[\\r\\n]+"), " ") }
    }

    suspend fun render(title: String, artist: String, lines: List<String>, accentColor: Int, artwork: Bitmap? = null): ByteArray = withContext(Dispatchers.Default) {
        require(lines.size in 1..MAX_LINES && lines.all { it.isNotBlank() })
        val bitmap = Bitmap.createBitmap(1080, 1350, Bitmap.Config.ARGB_8888)
        try {
            val canvas = Canvas(bitmap)
            val paint = Paint(Paint.ANTI_ALIAS_FLAG)
            fun blend(factor: Float) = Color.rgb((Color.red(accentColor) * factor).toInt(), (Color.green(accentColor) * factor).toInt(), (Color.blue(accentColor) * factor).toInt())
            paint.shader = LinearGradient(0f, 0f, 1080f, 1350f, blend(0.65f), blend(0.12f), Shader.TileMode.CLAMP)
            canvas.drawRect(0f, 0f, 1080f, 1350f, paint)
            paint.shader = null
            val cover = RectF(88f, 88f, 304f, 304f)
            if (artwork != null) {
                val save = canvas.save()
                canvas.clipPath(Path().apply { addRoundRect(cover, 30f, 30f, Path.Direction.CW) })
                val side = minOf(artwork.width, artwork.height)
                val source = Rect((artwork.width - side) / 2, (artwork.height - side) / 2, (artwork.width + side) / 2, (artwork.height + side) / 2)
                canvas.drawBitmap(artwork, source, cover, paint)
                canvas.restoreToCount(save)
            } else {
                paint.color = accentColor; canvas.drawRoundRect(cover, 30f, 30f, paint)
            }
            fun text(value: String, x: Float, y: Float, width: Int, size: Float, maxLines: Int, bold: Boolean = false): Int {
                val tp = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
                    color = Color.WHITE; textSize = size
                    typeface = Typeface.create("sans-serif", if (bold) Typeface.BOLD else Typeface.NORMAL)
                }
                val layout = StaticLayout.Builder.obtain(value, 0, value.length, tp, width)
                    .setAlignment(Layout.Alignment.ALIGN_NORMAL).setIncludePad(false).setMaxLines(maxLines)
                    .setEllipsize(android.text.TextUtils.TruncateAt.END).setLineSpacing(8f, 1f).build()
                val save = canvas.save(); canvas.translate(x, y); layout.draw(canvas); canvas.restoreToCount(save)
                return layout.height
            }
            text(title, 344f, 120f, 648, 44f, 2, true)
            text(artist, 344f, 236f, 648, 30f, 1)
            val quote = lines.joinToString("\n") { it.trim() }
            var size = 64f
            fun quoteHeight(font: Float): Int = StaticLayout.Builder.obtain(quote, 0, quote.length,
                TextPaint(Paint.ANTI_ALIAS_FLAG).apply { textSize = font; typeface = Typeface.create("sans-serif", Typeface.BOLD) }, 904)
                .setIncludePad(false).setLineSpacing(8f, 1f).build().height
            while (size > 28f && quoteHeight(size) > 760) size -= 2f
            text(quote, 88f, 390f, 904, size, 22, true)
            paint.color = 0x22FFFFFF; canvas.drawRoundRect(RectF(88f, 1210f, 342f, 1278f), 34f, 34f, paint)
            text("SpatialFlow", 116f, 1227f, 210, 29f, 1, true)
            ByteArrayOutputStream().use { output ->
                check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, output)); output.toByteArray()
            }
        } finally { bitmap.recycle() }
    }

    suspend fun share(context: Context, png: ByteArray) {
        val uri = withContext(Dispatchers.IO) {
            val file = File(context.cacheDir, "spatialflow_lyric_card.png")
            file.writeBytes(png)
            FileProvider.getUriForFile(context, BuildConfig.APPLICATION_ID + ".fileprovider", file)
        }
        withContext(Dispatchers.Main) {
            val send = Intent(Intent.ACTION_SEND).apply {
                type = "image/png"; putExtra(Intent.EXTRA_STREAM, uri)
                clipData = ClipData.newRawUri("Lyric quote", uri)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            context.startActivity(Intent.createChooser(send, "Share lyric card").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }
    }
}
