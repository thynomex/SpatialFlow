package com.codetrio.spatialflow.ui.player

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.codetrio.spatialflow.data.lyrics.CustomLyricsStorage
import com.codetrio.spatialflow.data.lyrics.LrcParser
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
    ModalBottomSheet(onDismissRequest = { if (!busy) onDismiss() }, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(Modifier.fillMaxWidth().imePadding().navigationBarsPadding().padding(24.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text("Edit / Paste Lyrics", style = MaterialTheme.typography.headlineSmall)
            OutlinedTextField(value = value, onValueChange = { if (it.length <= 524288) value = it },
                enabled = !busy, label = { Text("LRC or plain lyrics") }, modifier = Modifier.fillMaxWidth().heightIn(min = 180.dp, max = 320.dp))
            Text(preview, style = MaterialTheme.typography.bodySmall)
            error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Button(onClick = { persist(false) }, enabled = !busy && value.isNotBlank()) { Text("Save lyrics") }
                TextButton(onClick = { persist(true) }, enabled = !busy) { Text("Clear override") }
            }
        }
    }
}
