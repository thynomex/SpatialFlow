package com.codetrio.spatialflow.ui.settings

import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Backup
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material.icons.rounded.FileOpen
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.codetrio.spatialflow.model.SongItem
import com.codetrio.spatialflow.util.BackupPart
import com.codetrio.spatialflow.util.PortableBackup
import com.codetrio.spatialflow.util.SongDownloader
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private val backupDirectory = Environment.DIRECTORY_DOWNLOADS + "/SpatialFlow/Backups/"

@Composable
internal fun BackupDocuments(localFile: Uri?, clearLocal: () -> Unit, flushSettings: () -> Unit, reloadSettings: () -> Unit, reloadFavorites: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var document by remember { mutableStateOf<PortableBackup.Document?>(null) }
    var exporting by remember { mutableStateOf(false) }
    var selected by remember { mutableStateOf(BackupPart.entries.toSet()) }
    var replace by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var result by remember { mutableStateOf<String?>(null) }
    var missing by remember { mutableStateOf(emptyList<SongItem>()) }
    var refresh by remember { mutableIntStateOf(0) }
    val recent by produceState(emptyList<Pair<String, Uri>>(), refresh) {
        value = withContext(Dispatchers.IO) { findPublicBackups(context) }
    }

    fun run(action: suspend () -> Unit) {
        if (busy) return
        busy = true
        result = null
        scope.launch {
            try { action() }
            catch (e: CancellationException) { throw e }
            catch (e: Exception) { result = e.localizedMessage ?: "Backup could not be processed" }
            finally { busy = false }
        }
    }
    fun inspect(uri: Uri) = run {
        val backup = PortableBackup.inspect(context, uri)
        selected = backup.counts.keys
        replace = false
        document = backup
    }
    fun export(uri: Uri?) = run {
        flushSettings()
        val json = PortableBackup.snapshot(context, selected)
        withContext(Dispatchers.IO) {
            if (uri != null) requireNotNull(context.contentResolver.openOutputStream(uri, "wt")).bufferedWriter().use { it.write(json.toString()) }
            else writePublicBackup(context, json.toString())
        }
        result = "Backup saved"
        refresh++
    }
    val create = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri -> if (uri != null) export(uri) }
    val open = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> uri?.let(::inspect) }
    LaunchedEffect(localFile) { if (localFile != null) { inspect(localFile); clearLocal() } }

    Column(Modifier.fillMaxWidth().padding(bottom = 12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Surface(
            shape = RoundedCornerShape(22.dp),
            color = MaterialTheme.colorScheme.surfaceContainerLow,
            modifier = Modifier.fillMaxWidth()
        ) {
            Column {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable(enabled = !busy) { exporting = true; selected = BackupPart.entries.toSet() }
                        .padding(horizontal = 16.dp, vertical = 14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Icon(Icons.Rounded.Backup, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Create Local Backup", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                        Text("Save to $backupDirectory", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.2f))
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable(enabled = !busy) { open.launch(arrayOf("application/json", "text/*", "application/octet-stream")) }
                        .padding(horizontal = 16.dp, vertical = 14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Icon(Icons.Rounded.FileOpen, contentDescription = null, tint = MaterialTheme.colorScheme.secondary)
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Import External File", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                        Text("Restore playlists, favorites & settings from a backup JSON", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        }

        Surface(
            shape = RoundedCornerShape(22.dp),
            color = MaterialTheme.colorScheme.surfaceContainerLow,
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = "Available Local Backups (${recent.size})",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold
                )
                if (recent.isEmpty()) {
                    Text(
                        text = "No local backups found in $backupDirectory",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                } else {
                    recent.forEachIndexed { idx, (name, uri) ->
                        if (idx > 0) HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.2f))
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable(enabled = !busy) { inspect(uri) }
                                .padding(vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Icon(Icons.Rounded.Description, null, tint = MaterialTheme.colorScheme.primary)
                            Text(name, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
            }
        }
        if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
        result?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary) }
    }
    if (exporting || document != null) {
        val active = document
        AlertDialog(onDismissRequest = { exporting = false; document = null },
            title = { Text(if (active == null) "Create backup" else "Review backup") },
            text = { Column(Modifier.verticalScroll(rememberScrollState())) {
                val device = active?.json?.get("device")?.takeUnless { it.isJsonNull }?.asString
                if (!device.isNullOrBlank()) Text(device, style = MaterialTheme.typography.bodySmall)
                for (part in active?.counts?.keys ?: BackupPart.entries) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(checked = part in selected, onCheckedChange = {
                            selected = if (it) selected + part else selected - part
                        })
                        Text(part.label + (active?.counts?.get(part)?.let { " ($it)" } ?: ""))
                    }
                }
                if (active != null) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Switch(checked = replace, onCheckedChange = { replace = it })
                        Text("Replace selected data", Modifier.padding(start = 10.dp))
                    }
                    Text(if (replace) "Existing entries in the selected sections will be removed." else "Merge with the current library.", style = MaterialTheme.typography.bodySmall)
                }
            } },
            confirmButton = {
                Column {
                    TextButton(enabled = selected.isNotEmpty(), onClick = {
                        exporting = false
                        document = null
                        if (active == null) create.launch("spatialflow_backup_${System.currentTimeMillis()}.json")
                        else run {
                            flushSettings()
                            missing = PortableBackup.restore(context, active, selected, replace)
                            if (BackupPart.FAVORITES in selected) reloadFavorites()
                            if (BackupPart.SETTINGS in selected) reloadSettings()
                            result = "Backup restored"
                        }
                    }) { Text(if (active == null) "Choose file location" else "Restore") }
                    if (active == null && Build.VERSION.SDK_INT >= 29) TextButton(enabled = selected.isNotEmpty(), onClick = {
                        exporting = false
                        export(null)
                    }) { Text("Save to Downloads") }
                }
            },
            dismissButton = { TextButton(onClick = { exporting = false; document = null }) { Text("Cancel") } })
    }
    if (missing.isNotEmpty()) AlertDialog(onDismissRequest = { missing = emptyList() }, title = { Text("Restore offline downloads") },
        text = { Text("${missing.size} tracks in this backup are missing from this device.") },
        confirmButton = { TextButton(onClick = {
            val songs = missing
            missing = emptyList()
            songs.forEach { SongDownloader.downloadSong(context, it) }
        }) { Text("Download tracks") } },
        dismissButton = { TextButton(onClick = { missing = emptyList() }) { Text("Skip") } })
}

private fun findPublicBackups(context: Context): List<Pair<String, Uri>> {
    if (Build.VERSION.SDK_INT < 29) return emptyList()
    val downloads = MediaStore.Downloads.EXTERNAL_CONTENT_URI
    return runCatching {
        context.contentResolver.query(downloads, arrayOf(MediaStore.MediaColumns._ID, MediaStore.MediaColumns.DISPLAY_NAME),
            "${MediaStore.MediaColumns.RELATIVE_PATH} = ? AND ${MediaStore.MediaColumns.DISPLAY_NAME} LIKE ?",
            arrayOf(backupDirectory, "%.json"), "${MediaStore.MediaColumns.DATE_ADDED} DESC")?.use { cursor ->
            buildList { while (cursor.moveToNext()) add(cursor.getString(1) to ContentUris.withAppendedId(downloads, cursor.getLong(0))) }
        }.orEmpty()
    }.getOrDefault(emptyList())
}

private fun writePublicBackup(context: Context, json: String) {
    check(Build.VERSION.SDK_INT >= 29)
    val resolver = context.contentResolver
    val values = ContentValues().apply {
        put(MediaStore.MediaColumns.DISPLAY_NAME, "spatialflow_backup_${System.currentTimeMillis()}.json")
        put(MediaStore.MediaColumns.MIME_TYPE, "application/json")
        put(MediaStore.MediaColumns.RELATIVE_PATH, backupDirectory)
        put(MediaStore.MediaColumns.IS_PENDING, 1)
    }
    val uri = requireNotNull(resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values))
    try {
        requireNotNull(resolver.openOutputStream(uri, "wt")).bufferedWriter().use { it.write(json) }
        check(resolver.update(uri, ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }, null, null) == 1)
    } catch (e: Exception) { resolver.delete(uri, null, null); throw e }
}
