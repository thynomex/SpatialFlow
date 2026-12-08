package com.codetrio.spatialflow.ui.player

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.codetrio.spatialflow.data.lyrics.CustomLyricsStorage
import com.codetrio.spatialflow.data.lyrics.LrcParser
import com.codetrio.spatialflow.data.lyrics.LyricsFileFormat
import com.codetrio.spatialflow.data.lyrics.providers.PublicLyricsHttp
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.CancellationException

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CustomLyricsEditorSheet(trackKey: String, initialLyrics: String = "", onDismiss: () -> Unit, onSaved: () -> Unit) {
    val context = LocalContext.current
    val storage = remember(context) { CustomLyricsStorage.getInstance(context) }
    val scope = rememberCoroutineScope()
    var value by remember(trackKey) { mutableStateOf(initialLyrics) }
    var busy by remember(trackKey) { mutableStateOf(true) }
    var error by remember(trackKey) { mutableStateOf<String?>(null) }
    var preview by remember(trackKey) { mutableStateOf("") }
    LaunchedEffect(trackKey) {
        val custom = withContext(Dispatchers.IO) { storage.awaitLoaded(); storage.loadCustomLyrics(trackKey) }
        if (custom != null) value = custom
        busy = false
    }
    LaunchedEffect(value) {
        preview = withContext(Dispatchers.Default) {
            val parsed = LrcParser.parseWithTiming(value)
            val count = parsed.lines.count { it.content.isNotBlank() }
            "$count lines / " + if (parsed.isSynced) "Synced LRC" else "Plain lyrics"
        }
    }
    var format by remember { mutableStateOf(LyricsFileFormat.LRC) }
    var formatMenu by remember { mutableStateOf(false) }
    var importUrl by remember { mutableStateOf<String?>(null) }
    val clipboard = remember(context) { context.getSystemService(android.content.ClipboardManager::class.java) }
    fun io(action: suspend () -> Unit) {
        error = null
        busy = true
        scope.launch {
            try { action() }
            catch (cancelled: CancellationException) { throw cancelled }
            catch (failure: Exception) { error = failure.localizedMessage ?: "Could not read or write lyrics" }
            finally { busy = false }
        }
    }
    fun acceptImport(text: String) {
        require(text.isNotBlank() && text.length <= LyricsFileFormat.MAX_CHARS) { "Lyrics must be between 1 and 524288 characters" }
        value = text
    }
    val open = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) io {
            val text = withContext(Dispatchers.IO) {
                requireNotNull(context.contentResolver.openInputStream(uri)).bufferedReader().use { reader ->
                    val buffer = CharArray(8192)
                    buildString {
                        while (true) {
                            val count = reader.read(buffer)
                            if (count < 0) break
                            require(length + count <= LyricsFileFormat.MAX_CHARS) { "Lyrics file exceeds 524288 characters" }
                            append(buffer, 0, count)
                        }
                    }
                }
            }
            acceptImport(text)
        }
    }
    val save = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/plain")) { uri ->
        if (uri != null) io {
            withContext(Dispatchers.IO) {
                val output = format.encode(value, LrcParser.parseWithTiming(value))
                requireNotNull(context.contentResolver.openOutputStream(uri, "wt")).bufferedWriter().use { it.write(output) }
            }
        }
    }
    fun persist(clear: Boolean) {
        busy = true; error = null
        scope.launch {
            try {
                withContext(Dispatchers.IO) {
                    if (clear) storage.deleteCustomLyrics(trackKey) else storage.saveCustomLyrics(trackKey, value)
                    storage.awaitWrites()
                }
                onSaved(); onDismiss()
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (_: Exception) { error = "Could not save lyrics. Try again." }
            finally { busy = false }
        }
    }
    ModalBottomSheet(
        onDismissRequest = { if (!busy) onDismiss() },
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        modifier = Modifier.statusBarsPadding()
    ) {
        Column(Modifier.fillMaxWidth().imePadding().navigationBarsPadding().verticalScroll(rememberScrollState()).padding(24.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text("Edit / Paste Lyrics", style = MaterialTheme.typography.headlineSmall)
            OutlinedTextField(value = value, onValueChange = { if (it.length <= 524288) value = it },
                enabled = !busy, label = { Text("Lyrics") }, modifier = Modifier.fillMaxWidth().heightIn(min = 160.dp, max = 300.dp))
            Text(preview, style = MaterialTheme.typography.bodySmall)
            Row(Modifier.horizontalScroll(rememberScrollState())) {
                TextButton(enabled = !busy, onClick = { open.launch(arrayOf("*/*")) }) { Text("Import file") }
                TextButton(enabled = !busy, onClick = { io { acceptImport(clipboard?.primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.text?.toString().orEmpty()) } }) { Text("Paste") }
                TextButton(enabled = !busy, onClick = { importUrl = "" }) { Text("Import URL") }
            }
            Row(Modifier.horizontalScroll(rememberScrollState())) {
                Box {
                    TextButton(onClick = { formatMenu = true }, enabled = !busy) { Text(format.label + " ▾") }
                    DropdownMenu(expanded = formatMenu, onDismissRequest = { formatMenu = false }) {
                        LyricsFileFormat.entries.forEach { item ->
                            DropdownMenuItem(text = { Text(item.label) }, onClick = { format = item; formatMenu = false })
                        }
                    }
                }
                TextButton(enabled = !busy && value.isNotBlank(), onClick = { save.launch("lyrics." + format.extension) }) { Text("Export file") }
                TextButton(enabled = !busy && value.isNotBlank(), onClick = {
                    io {
                        val text = withContext(Dispatchers.Default) { format.encode(value, LrcParser.parseWithTiming(value)) }
                        clipboard?.setPrimaryClip(android.content.ClipData.newPlainText("Lyrics", text))
                    }
                }) { Text("Copy") }
            }
            error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Button(onClick = { persist(false) }, enabled = !busy && value.isNotBlank()) { Text("Save lyrics") }
                TextButton(onClick = { persist(true) }, enabled = !busy) { Text("Clear override") }
            }
        }
    }
    if (importUrl != null) AlertDialog(onDismissRequest = { importUrl = null },
        title = { Text("Import lyrics from URL") },
        text = { OutlinedTextField(importUrl.orEmpty(), { importUrl = it }, label = { Text("HTTPS URL") }, singleLine = true) },
        confirmButton = { TextButton(onClick = {
            val url = importUrl.orEmpty().trim().toHttpUrlOrNull()
            importUrl = null
            io {
                require(url != null && url.isHttps) { "Enter an HTTPS URL" }
                val text = withContext(Dispatchers.IO) { PublicLyricsHttp.get(url) }
                acceptImport(text ?: error("Could not fetch lyrics"))
            }
        }) { Text("Import") } },
        dismissButton = { TextButton(onClick = { importUrl = null }) { Text("Cancel") } })
}
