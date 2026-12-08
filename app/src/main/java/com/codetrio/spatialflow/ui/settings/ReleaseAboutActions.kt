package com.codetrio.spatialflow.ui.settings

import android.content.Context
import androidx.compose.foundation.clickable
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.edit
import com.codetrio.spatialflow.service.live.SpatialFlowLiveManager
import com.codetrio.spatialflow.ui.account.AppIconPickerBottomSheet
import com.codetrio.spatialflow.ui.components.CrashReportBottomSheet
import com.codetrio.spatialflow.ui.theme.observeKey
import com.codetrio.spatialflow.util.CrashHandler
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@Composable
internal fun AppIconPreference() {
    var open by remember { mutableStateOf(false) }
    ListItem(headlineContent = { Text("App icon") }, modifier = Modifier.clickable { open = true })
    if (open) AppIconPickerBottomSheet { open = false }
}

@Composable
internal fun ReleaseAppearancePreferences() {
    val context = LocalContext.current
    val prefs = remember(context) { context.getSharedPreferences("AppSettings", Context.MODE_PRIVATE) }
    val quality by prefs.observeKey("glass_quality", "balanced")
    val nav by prefs.observeKey("nav_style", "")
    val order by prefs.observeKey("canvas_provider_order", "spotify,apple_music")
    fun toggleOrder() {
        prefs.edit { putString("canvas_provider_order",
            if (order.startsWith("spotify")) "apple_music,spotify" else "spotify,apple_music") }
    }
    val floating = if (nav.isBlank()) quality != "off" else nav == "floating"
    ListItem(headlineContent = { Text("Floating navigation bar") },
        trailingContent = { Switch(floating, { prefs.edit { putString("nav_style", if (it) "floating" else "docked") } }) })
    for ((key, title, initial) in listOf(
        Triple("slide_nav_on_scroll", "Slide navigation bar on scroll", true),
        Triple("tab_switch_blur", "Blur tab transitions", false),
        Triple("navigation_blur", "Blur screen transitions", false),
        Triple("show_animated_art", "Animated cover artwork", true),
        Triple("now_playing_background_effect", "Pan blurred cover artwork", false)
    )) {
        val selected by prefs.observeKey(key, initial)
        ListItem(headlineContent = { Text(title) }, trailingContent = {
            Switch(selected, { prefs.edit { putBoolean(key, it) } })
        })
    }
    ListItem(headlineContent = { Text("Canvas provider priority") },
        supportingContent = { Text(if (order.startsWith("spotify")) "Spotify, then Apple Music" else "Apple Music, then Spotify") },
        modifier = Modifier.clickable { toggleOrder() })
}

@Composable
internal fun ReleaseAboutActions(onOpenUrl: (String) -> Unit, onOpenLogs: () -> Unit) {
    val context = LocalContext.current
    val prefs = remember(context) { context.getSharedPreferences("AppSettings", Context.MODE_PRIVATE) }
    val supporter by prefs.observeKey("is_supporter", false)
    var support by remember { mutableStateOf(false) }

    ListItem(headlineContent = { Text("Contributors", style = MaterialTheme.typography.titleMedium) })
    for ((name, account) in listOf("4nx3b (yuki)" to "4nx3b", "vossgraves" to "vossgraves")) {
        ListItem(headlineContent = { Text(name) }, supportingContent = { Text("github.com/$account") },
            modifier = Modifier.clickable { onOpenUrl("https://github.com/$account") })
    }
    ListItem(headlineContent = { Text(if (supporter) "SpatialFlow supporter" else "Support SpatialFlow") },
        modifier = Modifier.clickable { support = true })
    if (support) SupportBottomSheet(supporter, { support = false }) {
        prefs.edit { putBoolean("awaiting_supporter_reward", true) }
        onOpenUrl("https://supportspatialflow.vercel.app")
    }
    ListItem(headlineContent = { Text("Developer logs") }, modifier = Modifier.clickable(onClick = onOpenLogs))
}

@Composable
internal fun PreviousCrashReport() {
    val context = LocalContext.current
    var report by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(context) { report = withContext(Dispatchers.IO) { CrashHandler.getCrashReport(context) } }
    report?.let { log ->
        val consume = { CrashHandler.clearCrashReport(context); report = null }
        CrashReportBottomSheet(log, onDismiss = consume, onReport = consume)
    }
}

@Composable
internal fun ListenerPresencePreferences() {
    val context = LocalContext.current
    val prefs = remember(context) { context.getSharedPreferences("AppSettings", Context.MODE_PRIVATE) }
    val offline by prefs.observeKey("offline_only_mode", false)
    var sharePresence by remember { mutableStateOf(SpatialFlowLiveManager.isPresenceEnabled(context)) }
    var live by remember { mutableStateOf(false) }

    ListItem(headlineContent = { Text("SpatialFlow Live") },
        supportingContent = { Text(if (offline) "Unavailable in offline mode" else "View active listeners and regions") },
        modifier = Modifier.clickable(enabled = !offline) { live = true })
    ListItem(headlineContent = { Text("Share listener presence") },
        supportingContent = { Text("Count this device while music is playing") },
        trailingContent = { Switch(sharePresence, {
            SpatialFlowLiveManager.setPresenceEnabled(context, it)
            sharePresence = it
        }) })
    if (live && !offline) SpatialFlowLiveBottomSheet { live = false }

}
