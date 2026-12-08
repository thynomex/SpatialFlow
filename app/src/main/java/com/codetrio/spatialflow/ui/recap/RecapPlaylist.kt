package com.codetrio.spatialflow.ui.recap

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.drawable.BitmapDrawable
import android.graphics.Paint
import android.graphics.Rect
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import com.codetrio.spatialflow.data.db.MusicDatabase
import com.codetrio.spatialflow.data.db.PlaylistEntity
import com.codetrio.spatialflow.model.SongItem
import com.codetrio.spatialflow.model.toPlaylistSongEntity
import com.codetrio.spatialflow.ui.SnackbarController
import com.codetrio.spatialflow.ui.library.AddToYouTubePlaylist
import com.codetrio.spatialflow.util.LocalArtwork
import com.codetrio.spatialflow.util.LocalArtworkSource
import coil.imageLoader
import coil.request.CachePolicy
import coil.request.ImageRequest
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.io.OutputStream

internal fun recapArtworkModel(url: String?): Any? {
    if (url == null) return null
    val uri = if (url.startsWith('/')) Uri.fromFile(File(url)) else Uri.parse(url)
    return if (uri.scheme == "file" || uri.authority == "media")
        LocalArtworkSource(uri, uri.path?.takeIf { uri.scheme == "file" }, 0, LocalArtwork.revision(uri))
    else url
}

internal fun recapImageRequest(context: Context, url: String?, offline: Boolean) = ImageRequest.Builder(context)
    .data(recapArtworkModel(url)).networkCachePolicy(if (offline) CachePolicy.DISABLED else CachePolicy.ENABLED)

internal suspend fun loadRecapArtwork(context: Context, primary: String?, fallback: String?, size: Int, offline: Boolean): Bitmap? {
    for (url in listOfNotNull(primary, fallback).distinct()) {
        val result = context.imageLoader.execute(recapImageRequest(context, url, offline).size(size).allowHardware(false).build())
        (result.drawable as? BitmapDrawable)?.bitmap?.let { return it }
    }
    return null
}

private suspend fun writeCover(context: Context, slide: RecapStorySlide, accent: Int, output: OutputStream) {
    val offline = com.codetrio.spatialflow.service.PlaybackQolPreferences(context).offlineOnlyMode
    val covers = slide.topTracks.mapNotNull { track ->
        loadRecapArtwork(context, track.artworkUrl, null, 500, offline)
    }.take(4)
    val image = Bitmap.createBitmap(1000, 1000, Bitmap.Config.ARGB_8888)
    try {
        val canvas = Canvas(image)
        canvas.drawColor(accent)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        covers.forEachIndexed { index, cover ->
            val side = minOf(cover.width, cover.height)
            val x = (cover.width - side) / 2
            val y = (cover.height - side) / 2
            val left = index % 2 * 500
            val top = index / 2 * 500
            canvas.drawBitmap(cover, Rect(x, y, x + side, y + side), Rect(left, top, left + 500, top + 500), paint)
        }
        paint.color = 0xDE18151D.toInt()
        canvas.drawRect(0f, 782f, 1000f, 1000f, paint)
        paint.color = android.graphics.Color.WHITE
        paint.typeface = android.graphics.Typeface.DEFAULT_BOLD
        paint.textSize = 66f
        canvas.drawText("SpatialFlow Recap", 44f, 879f, paint)
        paint.textSize = 43f
        canvas.drawText(slide.period.label, 46f, 947f, paint)
        if (!image.compress(Bitmap.CompressFormat.PNG, 100, output)) throw IOException("Couldn't save recap cover")
    } finally { image.recycle() }
}

@Composable
internal fun RecapPlaylistAction(slide: RecapStorySlide, accent: Int) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val name = "Recap ${slide.period.label}"
    var opened by remember { mutableStateOf(false) }
    var saving by remember { mutableStateOf(false) }
    val songs = remember(slide.topTracks) {
        slide.topTracks.map { track ->
            val local = track.id.toLongOrNull()
            if (local != null && track.artworkUrl?.startsWith("http") != true)
                SongItem(local, track.title, track.artist, -1L, track.artworkUrl, 0L, 0L)
            else SongItem.createOnlineSong(track.id, track.title, track.artist, null, 0, track.artworkUrl)
        }
    }
    val export = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("image/png")) { uri ->
        if (uri != null) scope.launch {
            try {
                withContext(Dispatchers.IO) {
                    val out = context.contentResolver.openOutputStream(uri) ?: throw IOException("Couldn't open image")
                    out.use { writeCover(context, slide, accent, it) }
                }
                SnackbarController.showMessage("Cover saved")
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (error: Exception) { SnackbarController.showMessage("Couldn't save cover") }
        }
    }
    TextButton(enabled = songs.isNotEmpty(), onClick = { opened = true }) { Text("Save recap playlist") }
    if (!opened) return
    AlertDialog(
        onDismissRequest = { if (!saving) opened = false }, title = { Text(name) },
        text = {
            Column {
                AddToYouTubePlaylist(songs, initialName = name, onSaved = { opened = false })
                TextButton(enabled = !saving, onClick = { export.launch("$name.png") }) { Text("Export cover image") }
            }
        },
        confirmButton = {
            TextButton(enabled = !saving, onClick = {
                saving = true
                scope.launch {
                    try {
                        withContext(Dispatchers.IO) {
                            val dir = File(context.filesDir, "recap_covers").also { it.mkdirs() }
                            val cover = File.createTempFile("recap-", ".png", dir)
                            var saved = false
                            try {
                                cover.outputStream().use { writeCover(context, slide, accent, it) }
                                val playlist = PlaylistEntity(title = name, thumbnailUrl = Uri.fromFile(cover).toString())
                                withContext(kotlinx.coroutines.NonCancellable) {
                                    MusicDatabase.getDatabase(context).playlistDao().createPlaylistWithSongs(playlist, songs.map { it.toPlaylistSongEntity(0) })
                                    saved = true
                                }
                            } finally { if (!saved) cover.delete() }
                        }
                        SnackbarController.showMessage("Saved $name to your library")
                        opened = false
                    } catch (cancelled: CancellationException) { throw cancelled }
                    catch (error: Exception) { SnackbarController.showMessage("Couldn't save recap playlist") }
                    finally { saving = false }
                }
            }) { Text(if (saving) "Saving…" else "Save to device") }
        },
        dismissButton = { TextButton(enabled = !saving, onClick = { opened = false }) { Text("Close") } }
    )
}
