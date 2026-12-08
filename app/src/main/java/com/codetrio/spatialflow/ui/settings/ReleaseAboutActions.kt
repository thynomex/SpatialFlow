package com.codetrio.spatialflow.ui.settings

import android.content.Context
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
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
    Surface(
        shape = RoundedCornerShape(22.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        modifier = Modifier.fillMaxWidth().padding(top = 12.dp)
    ) {
        ListItem(
            headlineContent = { Text("App Icon") },
            supportingContent = { Text("Choose from 6 launcher icon styles") },
            colors = ListItemDefaults.colors(containerColor = Color.Transparent),
            modifier = Modifier.clickable { open = true }
        )
    }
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
        prefs.edit {
            putString(
                "canvas_provider_order",
                if (order.startsWith("spotify")) "apple_music,spotify" else "spotify,apple_music"
            )
        }
    }
    val floating = if (nav.isBlank()) quality != "off" else nav == "floating"

    Surface(
        shape = RoundedCornerShape(22.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        modifier = Modifier.fillMaxWidth().padding(bottom = 12.dp)
    ) {
        Column {
            ListItem(
                headlineContent = { Text("Floating Navigation Bar") },
                supportingContent = { Text("Expressive floating pill navigation + detached Search FAB") },
                trailingContent = {
                    Switch(floating, { prefs.edit { putString("nav_style", if (it) "floating" else "docked") } })
                },
                colors = ListItemDefaults.colors(containerColor = Color.Transparent)
            )
            val toggles = listOf(
                Triple("slide_nav_on_scroll", "Slide Navigation on Scroll", true),
                Triple("tab_switch_blur", "Blur Tab Transitions", false),
                Triple("navigation_blur", "Blur Screen Transitions", false),
                Triple("show_animated_art", "Animated Album Art", true),
                Triple("now_playing_background_effect", "Pan Blurred Cover Artwork", false)
            )
            toggles.forEach { (key, title, initial) ->
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.2f))
                val selected by prefs.observeKey(key, initial)
                ListItem(
                    headlineContent = { Text(title) },
                    trailingContent = { Switch(selected, { prefs.edit { putBoolean(key, it) } }) },
                    colors = ListItemDefaults.colors(containerColor = Color.Transparent)
                )
            }
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.2f))
            ListItem(
                headlineContent = { Text("Animated Album Art Priority") },
                supportingContent = { Text(if (order.startsWith("spotify")) "#1 Spotify → #2 Apple Music" else "#1 Apple Music → #2 Spotify") },
                colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                modifier = Modifier.clickable { toggleOrder() }
            )
        }
    }
}

@Composable
internal fun ReleaseAboutActions(onOpenUrl: (String) -> Unit, onOpenLogs: () -> Unit) {
    val context = LocalContext.current
    val prefs = remember(context) { context.getSharedPreferences("AppSettings", Context.MODE_PRIVATE) }
    val supporter by prefs.observeKey("is_supporter", false)
    var support by remember { mutableStateOf(false) }

    Surface(
        shape = RoundedCornerShape(22.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        modifier = Modifier.fillMaxWidth().padding(top = 16.dp)
    ) {
        Column {
            ListItem(
                headlineContent = { Text("Contributors", style = MaterialTheme.typography.titleMedium) },
                colors = ListItemDefaults.colors(containerColor = Color.Transparent)
            )
            for ((name, account) in listOf("4nx3b (yuki)" to "4nx3b", "vossgraves" to "vossgraves")) {
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.2f))
                ListItem(
                    headlineContent = { Text(name) },
                    supportingContent = { Text("github.com/$account") },
                    colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                    modifier = Modifier.clickable { onOpenUrl("https://github.com/$account") }
                )
            }
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.2f))
            ListItem(
                headlineContent = { Text(if (supporter) "SpatialFlow Supporter" else "Support SpatialFlow") },
                colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                modifier = Modifier.clickable { support = true }
            )
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.2f))
            ListItem(
                headlineContent = { Text("Developer Logger") },
                colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                modifier = Modifier.clickable(onClick = onOpenLogs)
            )
        }
    }
    if (support) SupportBottomSheet(supporter, { support = false }) {
        prefs.edit { putBoolean("awaiting_supporter_reward", true) }
        onOpenUrl("https://supportspatialflow.vercel.app")
    }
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

    Surface(
        shape = RoundedCornerShape(22.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        modifier = Modifier.fillMaxWidth().padding(top = 12.dp)
    ) {
        Column {
            ListItem(
                headlineContent = { Text("SpatialFlow Live Presence") },
                supportingContent = { Text("Count this device while music is playing") },
                trailingContent = {
                    Switch(sharePresence, {
                        SpatialFlowLiveManager.setPresenceEnabled(context, it)
                        sharePresence = it
                    })
                },
                colors = ListItemDefaults.colors(containerColor = Color.Transparent)
            )
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.2f))
            ListItem(
                headlineContent = { Text("Live Community Status") },
                supportingContent = {
                    Text(
                        if (offline) "Unavailable in offline mode"
                        else if (sharePresence) "Active • Heartbeat sending • Tap to view"
                        else "Tap to view active listeners & regions worldwide"
                    )
                },
                colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                modifier = Modifier.clickable(enabled = !offline) { live = true }
            )
        }
    }
    if (live) SpatialFlowLiveBottomSheet { live = false }
}
