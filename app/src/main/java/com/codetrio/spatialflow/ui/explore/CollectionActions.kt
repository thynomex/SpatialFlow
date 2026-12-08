package com.codetrio.spatialflow.ui.explore

import android.content.Intent
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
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
import com.codetrio.spatialflow.data.innertube.AccountManager
import com.codetrio.spatialflow.data.innertube.InnerTubeClient
import com.codetrio.spatialflow.data.innertube.OnlineSong
import com.codetrio.spatialflow.data.innertube.toPlayableSong
import com.codetrio.spatialflow.model.toPlaylistSongEntity
import com.codetrio.spatialflow.service.PlaybackQolPreferences
import com.codetrio.spatialflow.ui.SnackbarController
import com.codetrio.spatialflow.ui.components.LocalEnqueueSongs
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
    Column {
        TextButton(enabled = !busy, onClick = { expanded = true }) { Text(if (busy) "Working…" else "Collection options") }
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
