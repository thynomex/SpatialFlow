package com.codetrio.spatialflow.ui.library

import android.content.Context
import android.net.Uri
import android.text.format.Formatter
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.codetrio.spatialflow.data.personalization.ContentFilterStore
import com.codetrio.spatialflow.model.SongItem
import com.codetrio.spatialflow.service.PlaybackQolPreferences
import com.codetrio.spatialflow.util.LegacyDownload
import com.codetrio.spatialflow.util.SongDownloader
import com.codetrio.spatialflow.viewmodel.PlayerSharedViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private fun LegacyDownload.localSong(): SongItem {
    val source = Uri.parse(uri)
    val base = filename.substringBeforeLast('.').replace(Regex(" \\[[A-Za-z0-9_-]+]$"), "")
    return SongItem(source.lastPathSegment?.toLongOrNull() ?: uri.hashCode().toLong(),
        base.substringBefore(" - "), base.substringAfter(" - ", "Unknown artist"), -1L,
        source.path?.takeIf { source.scheme == "file" }, 0, 0).apply { contentUri = source }
}

@Composable
internal fun DownloadsScreen(player: PlayerSharedViewModel, onFolder: () -> Unit) {
    val context = LocalContext.current
    var tab by rememberSaveable { mutableIntStateOf(0) }
    var revision by remember { mutableIntStateOf(0) }
    val downloading by SongDownloader.downloadProgress.collectAsStateWithLifecycle()
    val result by produceState<Result<List<LegacyDownload>>?>(null, revision, downloading.keys.toSet()) {
        value = try { Result.success(withContext(Dispatchers.IO) { SongDownloader.listDownloadedFiles(context) }) }
        catch (cancelled: CancellationException) { throw cancelled }
        catch (error: Exception) { Result.failure(error) }
    }
    val files = result?.getOrNull().orEmpty()
    val tracks = remember(files) { files.map { it.localSong() } }
    var selected by remember(files) { mutableStateOf(emptySet<String>()) }
    var deleting by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    val remove = rememberMediaDeletion { busy = false; revision++ }
    if (deleting) AlertDialog(
        onDismissRequest = { deleting = false }, title = { Text("Delete ${selected.size} downloaded tracks?") },
        confirmButton = { TextButton(onClick = {
            deleting = false
            busy = true
            remove(selected.map(Uri::parse))
        }) { Text("Delete") } },
        dismissButton = { TextButton(onClick = { deleting = false }) { Text("Cancel") } }
    )
    Column(Modifier.fillMaxSize()) {
        TabRow(tab) {
            listOf("Downloaded music", "Settings").forEachIndexed { index, label ->
                Tab(selected = tab == index, onClick = { tab = index }, text = { Text(label) })
            }
        }
        if (tab == 1) {
            DownloadSettings(context, onFolder)
        } else {
            Text("${files.size} tracks · ${Formatter.formatFileSize(context, files.sumOf { it.bytes })}", Modifier.padding(16.dp))
            if (result == null || busy) LinearProgressIndicator()
            else if (result?.isFailure == true) Text("Couldn't read your downloads", Modifier.padding(16.dp))
            Row {
                TextButton(onClick = { revision++ }) { Text("Refresh") }
                TextButton(enabled = files.isNotEmpty(), onClick = {
                    selected = if (selected.size == files.size) emptySet() else files.map { it.uri }.toSet()
                }) { Text(if (selected.isNotEmpty() && selected.size == files.size) "Deselect all" else "Select all") }
                TextButton(enabled = !busy && selected.isNotEmpty(), onClick = { deleting = true }) { Text("Delete") }
            }
            LazyColumn(contentPadding = PaddingValues(bottom = 100.dp)) {
                itemsIndexed(files, key = { _, file -> file.uri }) { index, file ->
                    Row(Modifier.fillMaxWidth().clickable { player.playQueue(tracks, index) }.padding(8.dp)) {
                        Checkbox(file.uri in selected, { checked -> selected = if (checked) selected + file.uri else selected - file.uri })
                        Column {
                            Text(tracks[index].title, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text("${tracks[index].artist} · ${Formatter.formatFileSize(context, file.bytes)}", style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun DownloadSettings(context: Context, onFolder: () -> Unit) {
    val preferences = remember { PlaybackQolPreferences(context) }
    val appSettings = remember { context.getSharedPreferences("AppSettings", Context.MODE_PRIVATE) }
    var format by remember { mutableStateOf(preferences.downloadFormat) }
    var quality by remember { mutableStateOf(preferences.downloadAudioQuality) }
    var wifi by remember { mutableStateOf(preferences.wifiOnlyDownload) }
    var auto by remember { mutableStateOf(preferences.autoDownloadFavorites) }
    var lyrics by remember { mutableStateOf(appSettings.getBoolean("offline_lyrics", true)) }
    val filters = remember { ContentFilterStore.getInstance(context) }
    val filter by filters.state.collectAsStateWithLifecycle()
    LazyColumn(contentPadding = PaddingValues(16.dp, 12.dp, 16.dp, 100.dp)) {
        item { Text("Audio format"); DownloadFormatPicker(format) { format = it; preferences.downloadFormat = it } }
        item { Text("Download quality"); Row { listOf("High", "Medium", "Low").forEach { value ->
            TextButton(enabled = quality != value, onClick = { quality = value; preferences.downloadAudioQuality = value }) { Text(value) }
        } } }
        item { DownloadToggle("Wi-Fi only", wifi) { wifi = it; preferences.wifiOnlyDownload = it } }
        item { DownloadToggle("Download favorites automatically", auto) { auto = it; preferences.autoDownloadFavorites = it } }
        item { DownloadToggle("Offline lyrics", lyrics) { lyrics = it; appSettings.edit().putBoolean("offline_lyrics", it).apply() } }
        item { DownloadToggle("Offline mode", filter.offlineOnlyMode, filters::setOfflineOnlyMode) }
        item { TextButton(onClick = onFolder) { Text("Download folder") } }
    }
}

@Composable
private fun DownloadToggle(label: String, checked: Boolean, change: (Boolean) -> Unit) {
    Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
        Checkbox(checked, change); Text(label)
    }
}
