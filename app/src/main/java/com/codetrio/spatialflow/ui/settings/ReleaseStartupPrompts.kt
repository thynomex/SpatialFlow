package com.codetrio.spatialflow.ui.settings

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.edit
import com.codetrio.spatialflow.SpatialFlowApplication
import com.codetrio.spatialflow.data.spotify.SpotifyRuntime
import com.codetrio.spatialflow.ui.spotify.SpotifyFeatureUpdateBottomSheet
import kotlinx.coroutines.delay

@Composable
internal fun ReleaseStartupPrompts(onboarded: Boolean, onSpotify: () -> Unit, onAccount: () -> Unit) {
    val context = LocalContext.current
    val prefs = context.getSharedPreferences("AppSettings", Context.MODE_PRIVATE)
    var prompt by rememberSaveable { mutableStateOf<String?>(null) }
    LaunchedEffect(onboarded) {
        if (!onboarded || prompt != null || prefs.getBoolean("offline_only_mode", false)) return@LaunchedEffect
        delay(500)
        prompt = when {
            !prefs.getBoolean("has_seen_spotify_announcement_1_8_2", false) &&
                SpotifyRuntime.get(context.applicationContext as SpatialFlowApplication).auth.restoreSession() == null -> "spotify"
            else -> null
        }
    }
    val dismissSpotify = {
        prefs.edit { putBoolean("has_seen_spotify_announcement_1_8_2", true) }
        prompt = null
    }
    if (prompt == "spotify") {
        SpotifyFeatureUpdateBottomSheet(
            onConnectSpotify = { dismissSpotify(); onSpotify() },
            onOpenAccount = { dismissSpotify(); onAccount() },
            onDismiss = dismissSpotify,
        )
    }
}
