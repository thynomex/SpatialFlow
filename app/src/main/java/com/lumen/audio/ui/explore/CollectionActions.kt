package com.lumen.audio.ui.explore

import android.content.Intent
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.ui.unit.dp
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import com.lumen.audio.data.db.MusicDatabase
import com.lumen.audio.data.db.PlaylistEntity
import com.lumen.audio.data.innertube.AccountManager
import com.lumen.audio.data.innertube.InnerTubeClient
import com.lumen.audio.data.innertube.OnlineSong
import com.lumen.audio.data.innertube.toPlayableSong
import com.lumen.audio.model.toPlaylistSongEntity
import com.lumen.audio.service.PlaybackQolPreferences
import com.lumen.audio.ui.SnackbarController
import com.lumen.audio.ui.components.LocalEnqueueSongs
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
internal fun CollectionActions(title: String, thumbnail: String?, shareUrl: String, playlistId: String? = null, songs: suspend () -> List<OnlineSong>) {
    val context = LocalContext.current
    val enqueue = LocalEnqueueSongs.current
    val scope = rememberCoroutineScope()
    var expanded by remember(shareUrl) { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    fun action(block: suspend () -> Unit) {
        expanded = false
        busy = true
        scope.launch {
            try { block() }
            catch (cancelled: CancellationException) { throw cancelled }
            catch (error: Exception) { SnackbarController.showMessage(error.localizedMessage ?: "Unable to complete this action") }
            finally { busy = false }
        }
    }
    Box {
        androidx.compose.material3.FilledTonalButton(
            enabled = !busy,
            onClick = { expanded = true },
            shape = androidx.compose.foundation.shape.CircleShape,
            contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 14.dp, vertical = 8.dp)
        ) {
            Text(if (busy) "Working…" else "Options", style = androidx.compose.material3.MaterialTheme.typography.labelLarge)
        }
        DropdownMenu(expanded, onDismissRequest = { expanded = false }) {
            if (enqueue != null) {
                listOf(true, false).forEach { next ->
                    DropdownMenuItem(text = { Text(if (next) "Play next" else "Add to queue") }, onClick = { action {
                        val tracks = withContext(Dispatchers.IO) { songs().map { it.toPlayableSong() } }
                        enqueue(tracks, next)
                        SnackbarController.showMessage("${tracks.size} tracks queued")
                    } })
                }
            }
            DropdownMenuItem(text = { Text("Save to device library") }, onClick = { action {
                withContext(Dispatchers.IO) {
                    val rows = songs().map { it.toPlayableSong().toPlaylistSongEntity(0) }
                    MusicDatabase.getDatabase(context).playlistDao().createPlaylistWithSongs(PlaylistEntity(title = title, thumbnailUrl = thumbnail), rows)
                }
                SnackbarController.showMessage("Saved $title to your library")
            } })
            if (playlistId != null && AccountManager.isLoggedIn(context) && !PlaybackQolPreferences(context).offlineOnlyMode) {
                DropdownMenuItem(text = { Text("Save to YouTube Music") }, onClick = { action {
                    val result = InnerTubeClient.like(playlistId.removePrefix("VL"), playlist = true)
                    check(!result.has("error") && result.has("responseContext")) { "Unable to save to YouTube Music" }
                    SnackbarController.showMessage("Saved to YouTube Music")
                } })
            }
            DropdownMenuItem(text = { Text("Share") }, onClick = {
                expanded = false
                val share = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, shareUrl)
                context.startActivity(Intent.createChooser(share, title))
            })
        }
    }
}
