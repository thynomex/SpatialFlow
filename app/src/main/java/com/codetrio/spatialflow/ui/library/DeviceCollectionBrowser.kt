package com.codetrio.spatialflow.ui.library

import android.os.Environment
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import coil.compose.AsyncImage
import com.codetrio.spatialflow.R
import com.codetrio.spatialflow.model.SongItem
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

private enum class DeviceGroup(val label: String) { SONGS("Songs"), ALBUMS("Albums"), ARTISTS("Artists"), FOLDERS("Folders") }
private enum class DeviceStorage(val label: String) { ALL("All storage"), PHONE("Phone"), REMOVABLE("SD card") }
private data class DeviceGroups(val tracks: List<SongItem>, val groups: Map<String, List<SongItem>>)

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun DeviceCollectionBrowser(
    snapshot: LibrarySnapshot?, actions: LibrarySongActions, onPlay: (List<SongItem>, Int) -> Unit,
    indexedSongList: @Composable () -> Unit
) {
    val context = LocalContext.current
    var group by rememberSaveable { mutableStateOf(DeviceGroup.SONGS) }
    var storage by rememberSaveable { mutableStateOf(DeviceStorage.ALL) }
    var reverse by rememberSaveable { mutableStateOf(false) }
    var grid by rememberSaveable { mutableStateOf(false) }
    var folder by rememberSaveable(group, storage) { mutableStateOf<String?>(null) }
    var showMenu by remember { mutableStateOf(false) }
    BackHandler(enabled = folder != null) { folder = null }
    Row {
        if (folder != null) TextButton(onClick = { folder = null }) { Text("Back") }
        TextButton(onClick = { showMenu = true }) { Text(folder ?: "${group.label} · ${storage.label}") }
        DropdownMenu(expanded = showMenu, onDismissRequest = { showMenu = false }) {
            DeviceGroup.entries.forEach { option ->
                DropdownMenuItem(text = { Text(option.label) }, onClick = { group = option; folder = null; showMenu = false })
            }
            DeviceStorage.entries.forEach { option ->
                DropdownMenuItem(text = { Text(option.label) }, onClick = { storage = option; folder = null; showMenu = false })
            }
            DropdownMenuItem(text = { Text(if (grid) "List view" else "Grid view") }, onClick = { grid = !grid; showMenu = false })
            DropdownMenuItem(text = { Text(if (reverse) "Default sort direction" else "Reverse sort direction") }, onClick = { reverse = !reverse; showMenu = false })
        }
    }
    if (group == DeviceGroup.SONGS && storage == DeviceStorage.ALL && !reverse && !grid) {
        indexedSongList()
        return
    }
    val browser by produceState<DeviceGroups?>(null, snapshot, group, storage, reverse) {
        value = null
        if (snapshot == null) return@produceState
        value = withContext(Dispatchers.Default) {
            val roots = if (storage == DeviceStorage.ALL) emptyList() else ContextCompat.getExternalFilesDirs(context, null)
                .filterNotNull().filter { Environment.isExternalStorageRemovable(it) }.map { it.path.substringBefore("/Android/") + "/" }
            val songs = snapshot.filteredSongs.let { source ->
                if (storage == DeviceStorage.ALL) source else source.filter { song ->
                    val removable = roots.any { root -> song.path?.startsWith(root) == true }
                    removable == (storage == DeviceStorage.REMOVABLE)
                }
            }.let { if (reverse) it.asReversed() else it }
            val groups = if (group == DeviceGroup.SONGS) emptyMap() else songs.groupBy { song ->
                when (group) {
                    DeviceGroup.ALBUMS -> song.albumName?.takeUnless { it.isBlank() || it == "<unknown>" } ?: "Unknown album"
                    DeviceGroup.ARTISTS -> song.artist
                    DeviceGroup.FOLDERS -> song.path?.let { File(it).parent } ?: "Unknown folder"
                    DeviceGroup.SONGS -> error("Songs have no group")
                }
            }
            DeviceGroups(songs, groups)
        }
    }
    val current = browser ?: return
    val titles = remember(current) { current.groups.keys.toList() }
    val browsingGroups = group != DeviceGroup.SONGS && folder == null
    val tracks = folder?.let { current.groups[it].orEmpty() } ?: current.tracks
    val count = if (browsingGroups) titles.size else tracks.size
    if (count == 0) {
        Text("No matching songs", modifier = Modifier.padding(16.dp))
        return
    }
    key(folder, group, storage, grid) {
        LazyVerticalGrid(columns = if (grid) GridCells.Adaptive(126.dp) else GridCells.Fixed(1),
            contentPadding = PaddingValues(start = 12.dp, end = 12.dp, bottom = 100.dp)) {
            items(count) { index ->
                val groupTitle = if (browsingGroups) titles[index] else null
                val song = groupTitle?.let { current.groups.getValue(it).first() } ?: tracks[index]
                val title = groupTitle ?: song.title
                val subtitle = groupTitle?.let { "${current.groups.getValue(it).size} tracks" } ?: song.artist
                val click = Modifier.fillMaxWidth().combinedClickable(
                    onClick = { if (groupTitle != null) folder = groupTitle else onPlay(tracks, index) },
                    onLongClick = if (groupTitle == null) ({ actions.onCollectionLongClick(tracks, index) }) else null
                ).padding(6.dp)
                val art: @Composable () -> Unit = {
                    AsyncImage(song.getArtworkModel(), null, modifier = Modifier.size(if (grid) 104.dp else 48.dp),
                        contentScale = ContentScale.Crop, error = painterResource(R.drawable.ic_music_note))
                }
                val label: @Composable () -> Unit = {
                    Column(Modifier.padding(6.dp)) {
                        Text(title, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleSmall)
                        Text(subtitle, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall)
                    }
                }
                if (grid) Column(click) { art(); label() } else Row(click) { art(); label() }
            }
        }
    }
}
