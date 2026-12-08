package com.codetrio.spatialflow.ui.player

import android.content.Context
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.codetrio.spatialflow.BuildConfig
import com.codetrio.spatialflow.data.innertube.SharedHttpClients
import com.codetrio.spatialflow.data.innertube.awaitResponseText
import com.codetrio.spatialflow.ui.theme.observeKey
import kotlinx.coroutines.CancellationException
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.Request
import org.json.JSONObject

private data class SourceHealth(val label: String, val detail: String)

@Composable
internal fun SourcePoolStatus() {
    var open by remember { mutableStateOf(false) }
    TextButton(onClick = { open = true }) { Text("Source pool status") }
    if (!open) return
    val context = LocalContext.current
    val settings = remember(context) { context.getSharedPreferences("AppSettings", Context.MODE_PRIVATE) }
    val offline by settings.observeKey("offline_only_mode", false)
    var refresh by remember { mutableIntStateOf(0) }
    var message by remember { mutableStateOf("") }
    var rows by remember { mutableStateOf(emptyList<SourceHealth>()) }
    val endpoint = remember { BuildConfig.COMMUNITY_GATEWAY_URL.toHttpUrlOrNull()?.takeIf { it.isHttps }?.newBuilder()
        ?.addPathSegments("api/status")?.build() }
    LaunchedEffect(offline, refresh) {
        rows = emptyList()
        message = when {
            offline -> "Unavailable in offline mode"
            endpoint == null -> "This build has no community gateway configured."
            else -> {
                message = "Checking source status…"
                try {
                    val request = Request.Builder().url(endpoint).header("Accept", "application/json").build()
                    val json = JSONObject(SharedHttpClients.api.newCall(request).awaitResponseText())
                    val categories = json.getJSONArray("categories")
                    rows = (0 until categories.length()).mapNotNull { index ->
                        val row = categories.optJSONObject(index) ?: return@mapNotNull null
                        SourceHealth(row.optString("label").ifBlank { row.optString("service") },
                            "${row.optInt("alive")} of ${row.optInt("total")} available · ${row.optString("health", "unknown")}")
                    }
                    if (rows.isEmpty()) "The gateway returned no source categories." else json.optString("generatedAt")
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (e: Exception) {
                    e.localizedMessage ?: "Could not load source status"
                }
            }
        }
    }
    AlertDialog(onDismissRequest = { open = false }, title = { Text("Source pool status") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Text(message)
                for (row in rows) {
                    Spacer(Modifier.height(12.dp))
                    Text(row.label, style = MaterialTheme.typography.titleSmall)
                    Text(row.detail)
                }
            }
        }, dismissButton = {
            if (endpoint != null && !offline) TextButton(onClick = { refresh++ }) { Text("Refresh") }
        }, confirmButton = { TextButton(onClick = { open = false }) { Text("Close") } })
}
