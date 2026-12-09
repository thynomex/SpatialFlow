package com.codetrio.spatialflow.ui.player

import android.content.Context
import android.content.Intent
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ArrowDownward
import androidx.compose.material.icons.rounded.ArrowUpward
import androidx.compose.material.icons.rounded.CloudQueue
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import com.codetrio.spatialflow.BuildConfig
import com.codetrio.spatialflow.data.deezer.DeezerAudioProvider
import com.codetrio.spatialflow.data.sourcepool.AudioProviderAccounts
import com.codetrio.spatialflow.data.sourcepool.HiFiProvider
import com.codetrio.spatialflow.data.sourcepool.SourcePoolAccounts
import com.codetrio.spatialflow.data.sourcepool.TidalDeviceAuth
import com.codetrio.spatialflow.ui.theme.observeKey
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject

@Composable
internal fun HiFiSourceSettings() {
    val context = LocalContext.current
    val prefs = remember(context) { context.getSharedPreferences("AppSettings", Context.MODE_PRIVATE) }
    var enabled by remember { mutableStateOf(prefs.getBoolean("source_pool_lossless_streaming", true)) }
    var showSources by remember { mutableStateOf(false) }
    val prioritySummary = remember(showSources) {
        HiFiProvider.ordered(prefs.getString("lossless_priority_order", null)).joinToString(" → ") { it.label }
    }

    Column(verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(top = 8.dp)) {
        Surface(
            shape = RoundedCornerShape(20.dp),
            color = MaterialTheme.colorScheme.surfaceContainerLow,
            modifier = Modifier.fillMaxWidth()
        ) {
            Column {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable {
                            enabled = !enabled
                            prefs.edit().putBoolean("source_pool_lossless_streaming", enabled).apply()
                        }
                        .padding(horizontal = 16.dp, vertical = 14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Icon(Icons.Rounded.GraphicEq, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                    Column(modifier = Modifier.weight(1f)) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Text("Lossless Audio Streaming", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                            Surface(shape = CircleShape, color = MaterialTheme.colorScheme.primaryContainer) {
                                Text(
                                    "FLAC",
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = FontWeight.Bold,
                                    color = MaterialTheme.colorScheme.onPrimaryContainer,
                                    modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp)
                                )
                            }
                        }
                        Text(
                            "Try enabled lossless providers in order before falling back to YouTube Music",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Switch(
                        checked = enabled,
                        onCheckedChange = {
                            enabled = it
                            prefs.edit().putBoolean("source_pool_lossless_streaming", it).apply()
                        }
                    )
                }
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.2f))
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { showSources = true }
                        .padding(horizontal = 16.dp, vertical = 14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Icon(Icons.Rounded.Tune, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Lossless Provider Priority & Accounts", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                        Text(
                            prioritySummary,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    Icon(Icons.Rounded.ChevronRight, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
        SourcePoolStatus()
        val offline by prefs.observeKey("offline_only_mode", false)
        SourcePoolAccessCard(offline)
    }
    if (showSources) SourcePicker { showSources = false }
}

@Composable
private fun SourcePoolAccessCard(offline: Boolean) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var hasPersonalToken by remember(context) { mutableStateOf<Boolean?>(null) }
    var openPoolTokenDialog by remember { mutableStateOf(false) }
    var savingPoolToken by remember { mutableStateOf(false) }
    var tokenRevision by remember { mutableIntStateOf(0) }
    val counts by SourcePoolAccounts.counts.collectAsState()
    LaunchedEffect(context, tokenRevision) {
        hasPersonalToken = withContext(Dispatchers.IO) { SourcePoolAccounts.hasPersonalToken(context) }
    }
    LaunchedEffect(context, offline, tokenRevision) {
        if (!offline) SourcePoolAccounts.refresh(context)
    }
    Surface(
        shape = RoundedCornerShape(18.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Icon(Icons.Rounded.CloudQueue, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
            Column(modifier = Modifier.weight(1f)) {
                Text("Source Pool Access", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                Text(
                    when (hasPersonalToken) {
                        true -> "Personal token active"
                        false -> "Community Gateway · Default"
                        null -> "Loading account…"
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                val (tidal, qobuz, deezer) = counts
                if (!offline && tidal + qobuz + deezer > 0) {
                    Text("$tidal TIDAL · $qobuz Qobuz · $deezer Deezer leased",
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            TextButton(enabled = hasPersonalToken != null, onClick = { openPoolTokenDialog = true }) {
                Text(if (hasPersonalToken == true) "Update" else "Connect")
            }
        }
    }
    if (openPoolTokenDialog) {
        var token by remember { mutableStateOf("") }
        var error by remember { mutableStateOf<String?>(null) }
        AlertDialog(
            onDismissRequest = { if (!savingPoolToken) openPoolTokenDialog = false },
            title = { Text("SourcePool Access Token") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(token, { token = it.trim().take(8192) }, singleLine = true, enabled = !savingPoolToken,
                        label = { Text("API Token") }, placeholder = { Text("atp_...") },
                        visualTransformation = PasswordVisualTransformation())
                    Text("Leave blank to use the Community Gateway.", style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                    error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                }
            },
            confirmButton = {
                TextButton(enabled = !savingPoolToken, onClick = {
                    savingPoolToken = true
                    scope.launch {
                        try {
                            SourcePoolAccounts.replacePersonalToken(context, token)
                            hasPersonalToken = token.isNotBlank()
                            tokenRevision++
                            openPoolTokenDialog = false
                        } catch (cancelled: CancellationException) {
                            throw cancelled
                        } catch (e: Exception) {
                            error = e.localizedMessage ?: "Could not save token"
                        } finally { savingPoolToken = false }
                    }
                }) { Text("Update Token") }
            },
            dismissButton = { TextButton(enabled = !savingPoolToken, onClick = { openPoolTokenDialog = false }) { Text("Close") } }
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SourcePicker(dismiss: () -> Unit) {
    val context = LocalContext.current
    val prefs = remember(context) { context.getSharedPreferences("AppSettings", Context.MODE_PRIVATE) }
    var order by remember { mutableStateOf(HiFiProvider.ordered(prefs.getString("lossless_priority_order", null))) }
    var disabled by remember { mutableStateOf(prefs.getStringSet("lossless_disabled_providers", emptySet()).orEmpty().toSet()) }
    var account by remember { mutableStateOf<HiFiProvider?>(null) }
    fun move(index: Int, offset: Int) {
        order = order.toMutableList().apply { add(index + offset, removeAt(index)) }
        prefs.edit().putString("lossless_priority_order", order.joinToString(",") { it.id }).apply()
    }
    ModalBottomSheet(onDismissRequest = dismiss) {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp)
            .navigationBarsPadding().padding(bottom = 16.dp)) {
            Text("Stream sources", style = MaterialTheme.typography.headlineSmall)
            order.forEachIndexed { index, source ->
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(source.id !in disabled, onCheckedChange = {
                        disabled = if (it) disabled - source.id else disabled + source.id
                        prefs.edit().putStringSet("lossless_disabled_providers", disabled).apply()
                    })
                    Text(source.label, modifier = Modifier.weight(1f))
                    IconButton(enabled = index > 0, onClick = { move(index, -1) }) {
                        Icon(Icons.Rounded.ArrowUpward, "Raise ${source.label} priority")
                    }
                    IconButton(enabled = index < order.lastIndex, onClick = { move(index, 1) }) {
                        Icon(Icons.Rounded.ArrowDownward, "Lower ${source.label} priority")
                    }
                }
            }
            Text("Accounts", style = MaterialTheme.typography.titleMedium)
            listOf(HiFiProvider.DEEZER, HiFiProvider.TIDAL, HiFiProvider.QOBUZ).forEach {
                TextButton(onClick = { account = it }) { Text(it.label) }
            }
        }
    }
    account?.let { source -> SourceAccountDialog(source) { account = null } }
}

@Composable
private fun SourceAccountDialog(provider: HiFiProvider, dismiss: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var token by remember { mutableStateOf("") }
    var name by remember { mutableStateOf<String?>(null) }
    var status by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    var code by remember { mutableStateOf<TidalDeviceAuth.Code?>(null) }
    LaunchedEffect(provider) {
        name = withContext(Dispatchers.IO) { runCatching { AudioProviderAccounts.read(context, provider.id)?.optString("name", provider.label) }.getOrNull() }
    }
    fun action(block: suspend () -> Unit) {
        busy = true
        status = null
        scope.launch {
            try { block() } catch (e: CancellationException) { throw e } catch (_: Exception) {
                status = "The account could not be connected. Check the credentials and try again."
            } finally { busy = false }
        }
    }
    AlertDialog(onDismissRequest = dismiss, title = { Text(provider.label) }, text = {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            name?.let { Text("Connected · $it") }
            if (provider == HiFiProvider.QOBUZ && (BuildConfig.QOBUZ_APP_ID.isBlank() || BuildConfig.QOBUZ_APP_SECRET.isBlank())) {
                Text("This build needs a registered Qobuz application ID and secret to stream with your account.")
            }
            OutlinedTextField(value = token, onValueChange = { token = it.trim().take(8192) }, singleLine = true,
                visualTransformation = PasswordVisualTransformation(), enabled = !busy,
                label = { Text(if (provider == HiFiProvider.DEEZER) "Account ARL" else "Account access token") })
            if (provider == HiFiProvider.TIDAL && BuildConfig.TIDAL_CLIENT_ID.isNotBlank()) {
                TextButton(enabled = !busy, onClick = { action {
                    val pending = TidalDeviceAuth.begin()
                    code = pending
                    context.startActivity(Intent(Intent.ACTION_VIEW, pending.verificationUrl.toUri()))
                    TidalDeviceAuth.finish(context, pending)
                    dismiss()
                } }) { Text("Sign in with TIDAL") }
                code?.let { Text("Device code · ${it.userCode}") }
            }
            name?.let {
                TextButton(enabled = !busy, onClick = { action {
                    withContext(Dispatchers.IO) {
                        if (provider == HiFiProvider.TIDAL) TidalDeviceAuth.disconnect(context)
                        else {
                            AudioProviderAccounts.save(context, provider.id, null)
                            if (provider == HiFiProvider.DEEZER) DeezerAudioProvider.setManualArl(null)
                        }
                    }
                    dismiss()
                } }) { Text("Disconnect") }
            }
            status?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        }
    }, confirmButton = { TextButton(enabled = token.isNotBlank() && !busy, onClick = { action {
        withContext(Dispatchers.IO) {
            when (provider) {
                HiFiProvider.TIDAL -> TidalDeviceAuth.useBearer(context, token)
                HiFiProvider.DEEZER -> {
                    val info = requireNotNull(DeezerAudioProvider.verifyArl(token))
                    AudioProviderAccounts.save(context, "deezer", JSONObject().put("token", token).put("name", info.name))
                    DeezerAudioProvider.setManualArl(token, info.lossless)
                }
                HiFiProvider.QOBUZ -> AudioProviderAccounts.save(context, "qobuz", JSONObject().put("token", token).put("name", "Qobuz account"))
                else -> error("Unsupported account")
            }
        }
        dismiss()
    } }) { Text("Save") } }, dismissButton = { TextButton(onClick = dismiss) { Text("Close") } })
}
