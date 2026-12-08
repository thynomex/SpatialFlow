package com.codetrio.spatialflow.ui.player

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.SecureFlagPolicy
import com.codetrio.spatialflow.data.lyrics.JapaneseLanguagePackManager
import com.codetrio.spatialflow.data.lyrics.JapaneseLanguagePackState
import com.codetrio.spatialflow.data.lyrics.providers.UnifiedLyricsAccess
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
internal fun LyricsProviderSettings() {
    val context = LocalContext.current.applicationContext
    val scope = rememberCoroutineScope()
    var setup by remember { mutableStateOf(false) }
    var connected by remember { mutableStateOf(false) }
    val pack by JapaneseLanguagePackManager.state.collectAsState()
    LaunchedEffect(context) {
        withContext(Dispatchers.IO) {
            JapaneseLanguagePackManager.initialize(context)
            connected = UnifiedLyricsAccess.read(context) != null
        }
    }
    Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text("Japanese dictionary", style = MaterialTheme.typography.titleMedium)
        when (val status = pack) {
            is JapaneseLanguagePackState.Installed -> {
                Text(if (status.sizeBytes == 0L) "Bundled Kuromoji dictionary" else "Downloaded Kuromoji dictionary", style = MaterialTheme.typography.bodySmall)
                if (status.sizeBytes > 0L) TextButton(onClick = { scope.launch { JapaneseLanguagePackManager.remove() } }) { Text("Remove download") }
            }
            is JapaneseLanguagePackState.Downloading -> Text("Downloading ${status.progressPercent}%")
            else -> {
                if (status is JapaneseLanguagePackState.Failed) Text(status.message, color = MaterialTheme.colorScheme.error)
                TextButton(onClick = { scope.launch { JapaneseLanguagePackManager.install() } }) { Text("Download Japanese readings") }
            }
        }
        Text("BetterLyrics", style = MaterialTheme.typography.titleMedium)
        Text("Portato, Musixmatch, GoLyrics and Legato use your BetterLyrics access token.", style = MaterialTheme.typography.bodySmall)
        TextButton(onClick = { setup = true }) { Text(if (connected) "Manage access token" else "Connect BetterLyrics") }
    }
    if (setup) {
        var input by remember { mutableStateOf("") }
        var error by remember { mutableStateOf<String?>(null) }
        var saving by remember { mutableStateOf(false) }
        fun save(token: String) {
            saving = true
            scope.launch {
                try {
                    withContext(Dispatchers.IO) { UnifiedLyricsAccess.write(context, token) }
                    connected = token.isNotBlank()
                    setup = false
                } catch (failure: Exception) { error = failure.localizedMessage ?: "Could not save token" }
                finally { saving = false }
            }
        }
        AlertDialog(onDismissRequest = { setup = false }, properties = DialogProperties(securePolicy = SecureFlagPolicy.SecureOn),
            title = { Text("BetterLyrics access") },
            text = { Column {
                OutlinedTextField(input, { input = it }, singleLine = true, label = { Text("BetterLyrics API token") },
                    visualTransformation = PasswordVisualTransformation())
                error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                if (connected) TextButton(onClick = { save("") }, enabled = !saving) { Text("Disconnect") }
            } },
            confirmButton = { TextButton(onClick = { save(input) }, enabled = input.isNotBlank() && !saving) { Text("Save") } },
            dismissButton = { TextButton(onClick = { setup = false }) { Text("Cancel") } })
    }
}
