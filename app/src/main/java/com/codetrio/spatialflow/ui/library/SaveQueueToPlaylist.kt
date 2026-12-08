package com.codetrio.spatialflow.ui.library

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.PlaylistAdd
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.codetrio.spatialflow.data.db.MusicDatabase
import com.codetrio.spatialflow.data.db.PlaylistEntity
import com.codetrio.spatialflow.model.SongItem
import com.codetrio.spatialflow.model.toPlaylistSongEntity
import com.codetrio.spatialflow.ui.SnackbarController
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
internal fun SaveQueueToPlaylist(queue: List<SongItem>, compactPill: Boolean = false) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var snapshot by remember { mutableStateOf<List<SongItem>?>(null) }
    var name by remember { mutableStateOf("") }
    var saving by remember { mutableStateOf(false) }
    if (compactPill) {
        Surface(
            onClick = { if (queue.isNotEmpty()) { name = ""; snapshot = queue.toList() } },
            enabled = queue.isNotEmpty(),
            shape = CircleShape,
            color = MaterialTheme.colorScheme.surfaceContainerHighest.copy(alpha = 0.7f)
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Rounded.PlaylistAdd,
                    contentDescription = "Save queue",
                    modifier = Modifier.size(18.dp)
                )
                Text("Save", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold)
            }
        }
    } else {
        TextButton(enabled = queue.isNotEmpty(), onClick = { name = ""; snapshot = queue.toList() }) { Text("Save playlist") }
    }
    val songs = snapshot ?: return
    AlertDialog(onDismissRequest = { if (!saving) snapshot = null }, title = { Text("Save queue as playlist") },
        text = {
            Column {
                OutlinedTextField(name, { name = it }, singleLine = true, enabled = !saving, label = { Text("Playlist name") })
                AddToYouTubePlaylist(songs, initialName = name, onSaved = { snapshot = null })
            }
        },
        confirmButton = { TextButton(enabled = !saving && name.isNotBlank(), onClick = {
            saving = true
            scope.launch {
                try {
                    withContext(Dispatchers.IO) {
                        val playlist = PlaylistEntity(title = name.trim(), thumbnailUrl = songs.firstOrNull()?.thumbnailUrl)
                        MusicDatabase.getDatabase(context).playlistDao().createPlaylistWithSongs(playlist, songs.map { it.toPlaylistSongEntity(0) })
                    }
                    SnackbarController.showMessage("Playlist saved")
                    snapshot = null
                } catch (cancelled: CancellationException) { throw cancelled }
                catch (error: Exception) { SnackbarController.showMessage("Couldn't save playlist") }
                finally { saving = false }
            }
        }) { Text("Save to device") } },
        dismissButton = { TextButton(enabled = !saving, onClick = { snapshot = null }) { Text("Cancel") } }
    )
}
