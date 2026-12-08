package com.codetrio.spatialflow.ui.library

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.media.MediaScannerConnection
import android.os.Build
import android.os.Environment
import android.text.format.Formatter
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import coil.imageLoader
import com.codetrio.spatialflow.service.AudioPlaybackService
import com.codetrio.spatialflow.ui.SnackbarController
import com.codetrio.spatialflow.viewmodel.PlayerSharedViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import java.util.concurrent.atomic.AtomicInteger
import kotlin.coroutines.resume

internal enum class LibraryCache(val label: String, val directories: Set<String>) {
    AUDIO("Song audio", setOf("media_cache")),
    IMAGES("Images & artwork", setOf("image_cache")),
    CANVAS("Canvas visuals", setOf("canvas-metadata-v1")),
    NETWORK("Network cache", setOf("spotify_cache", "lastfm_cache", "search_results_v1", "lyrics_cache_v3"));

    fun bytes(context: Context): Long = (if (this == CANVAS) com.codetrio.spatialflow.ui.canvas.CanvasMediaCache.bytes(context) else 0L) + directories.sumOf { name ->
        File(context.cacheDir, name).walkTopDown().filter(File::isFile).sumOf(File::length)
    }

    suspend fun clear(context: Context) {
        when (this) {
            AUDIO -> AudioPlaybackService.getCache(context).let { cache -> cache.keys.toList().forEach(cache::removeResource) }
            IMAGES -> { context.imageLoader.memoryCache?.clear(); context.imageLoader.diskCache?.clear() }
            CANVAS -> com.codetrio.spatialflow.ui.canvas.CanvasMediaCache.clear(context)
            NETWORK -> directories.forEach { name ->
                // Durable downloads, backup files and active transfer staging do not live in these directories.
                File(context.cacheDir, name).walkBottomUp().filter { it.isFile && it.extension != "tmp" }.forEach(File::delete)
            }
        }
    }
}

private suspend fun indexAudioFiles(context: Context, paths: List<String>): Boolean = withContext(Dispatchers.IO) {
    val directories = if (paths.isEmpty()) listOf(Environment.DIRECTORY_MUSIC, Environment.DIRECTORY_DOWNLOADS)
        .map(Environment::getExternalStoragePublicDirectory) else paths.map(::File)
    val extensions = setOf("mp3", "flac", "wav", "m4a", "ogg", "aac", "opus", "wma", "amr")
    val unique = linkedSetOf<String>()
    for (dir in directories.filter(File::isDirectory)) {
        for (file in dir.walkTopDown().onEnter { it.toFileWithoutLinks() }) {
            currentCoroutineContext().ensureActive()
            if (file.isFile && file.extension.lowercase() in extensions) unique.add(file.absolutePath)
        }
    }
    for (chunk in unique.chunked(100)) {
        val completed = withTimeoutOrNull(15_000L) {
            suspendCancellableCoroutine { continuation ->
                val remaining = AtomicInteger(chunk.size)
                MediaScannerConnection.scanFile(context, chunk.toTypedArray(), null) { _, _ ->
                    if (remaining.decrementAndGet() == 0 && continuation.isActive) continuation.resume(true)
                }
            }
        }
        if (completed == null) return@withContext false
    }
    true
}

private fun File.toFileWithoutLinks(): Boolean =
    Build.VERSION.SDK_INT < 26 || !java.nio.file.Files.isSymbolicLink(toPath())

@Composable
internal fun LibraryMaintenancePanel(player: PlayerSharedViewModel, paths: List<String>) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var revision by remember { mutableIntStateOf(0) }
    var busy by remember { mutableStateOf(false) }
    var rebuild by remember { mutableStateOf(false) }
    var rebuildAfterPermission by remember { mutableStateOf(false) }
    var clear by remember { mutableStateOf<Set<LibraryCache>>(emptySet()) }
    val sizes by produceState<Map<LibraryCache, Long>>(emptyMap(), revision) {
        value = withContext(Dispatchers.IO) { LibraryCache.entries.associateWith { it.bytes(context) } }
    }
    fun scan(rebuildFirst: Boolean) {
        if (busy) return
        busy = true
        scope.launch {
            try {
                if (rebuildFirst) withContext(Dispatchers.IO) { LibraryCache.AUDIO.clear(context); LibraryCache.IMAGES.clear(context) }
                val complete = indexAudioFiles(context, paths)
                val indexed = scanLocalFiles(context, player, force = true)
                SnackbarController.showMessage(if (!indexed) "Couldn't read the device library" else if (complete) "Library scan complete" else "MediaStore is still indexing files")
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (error: Exception) { SnackbarController.showMessage("Couldn't finish the library scan") }
            finally { busy = false; revision++ }
        }
    }
    val permission = if (Build.VERSION.SDK_INT >= 33) Manifest.permission.READ_MEDIA_AUDIO else Manifest.permission.READ_EXTERNAL_STORAGE
    val request = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) scan(rebuildAfterPermission) else SnackbarController.showMessage("Music access is required to scan the library")
    }
    fun requestScan(rebuildFirst: Boolean) {
        rebuildAfterPermission = rebuildFirst
        if (ContextCompat.checkSelfPermission(context, permission) == PackageManager.PERMISSION_GRANTED) scan(rebuildFirst)
        else request.launch(permission)
    }
    Column {
        if (sizes.isNotEmpty()) {
            Text("Total cache  ${Formatter.formatFileSize(context, sizes.values.sum())}", style = MaterialTheme.typography.titleMedium)
            for ((category, bytes) in sizes) {
                TextButton(enabled = !busy && bytes > 0, onClick = { clear = setOf(category) }) {
                    Text("${category.label}  ${Formatter.formatFileSize(context, bytes)}")
                }
            }
        }
        Row {
            TextButton(enabled = !busy, onClick = { revision++ }) { Text("Refresh") }
            TextButton(enabled = !busy, onClick = { clear = LibraryCache.entries.toSet() }) { Text("Clear all caches") }
        }
        Text("Database & scanning", style = MaterialTheme.typography.titleMedium)
        Row {
            TextButton(enabled = !busy, onClick = { requestScan(false) }) { Text("Full library rescan") }
            TextButton(enabled = !busy, onClick = { rebuild = true }) { Text("Rebuild database") }
        }
        if (busy) LinearProgressIndicator()
    }
    if (rebuild || clear.isNotEmpty()) AlertDialog(
        onDismissRequest = { rebuild = false; clear = emptySet() },
        title = { Text(if (rebuild) "Rebuild the library?" else "Clear ${clear.singleOrNull()?.label?.lowercase() ?: "all caches"}?") },
        text = { Text(if (rebuild) "Clear audio and artwork caches and scan the library again." else "Cached content will be downloaded again when needed.") },
        confirmButton = {
            TextButton(onClick = {
                if (rebuild) { rebuild = false; requestScan(true) }
                else {
                    val categories = clear
                    clear = emptySet()
                    busy = true
                    scope.launch {
                        try { withContext(Dispatchers.IO) { categories.forEach { it.clear(context) } } }
                        catch (cancelled: CancellationException) { throw cancelled }
                        catch (error: Exception) { SnackbarController.showMessage("Couldn't clear the cache") }
                        finally { busy = false; revision++ }
                    }
                }
            }) { Text(if (rebuild) "Rebuild" else "Clear") }
        },
        dismissButton = { TextButton(onClick = { rebuild = false; clear = emptySet() }) { Text("Cancel") } }
    )
}
