package com.codetrio.spatialflow.ui.settings

import android.content.Context
import android.content.Intent
import android.net.Uri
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
import com.codetrio.spatialflow.ui.components.TelegramJoinDialog
import com.codetrio.spatialflow.ui.spotify.SpotifyFeatureUpdateBottomSheet
import com.codetrio.spatialflow.util.TelegramHelper
import kotlinx.coroutines.delay
import java.time.LocalDate
import kotlin.random.Random

@Composable
internal fun ReleaseStartupPrompts(onboarded: Boolean, onSpotify: () -> Unit, onAccount: () -> Unit) {
    val context = LocalContext.current
    val prefs = context.getSharedPreferences("AppSettings", Context.MODE_PRIVATE)
    val telegram = context.getSharedPreferences("telegram_prefs", Context.MODE_PRIVATE)
    var prompt by rememberSaveable { mutableStateOf<String?>(null) }
    LaunchedEffect(onboarded) {
        if (!onboarded || prompt != null || prefs.getBoolean("offline_only_mode", false)) return@LaunchedEffect
        delay(500)
        val today = LocalDate.now().toString()
        prompt = when {
            !prefs.getBoolean("has_seen_spotify_announcement_1_8_2", false) &&
                SpotifyRuntime.get(context.applicationContext as SpatialFlowApplication).auth.restoreSession() == null -> "spotify"
            !telegram.getBoolean("has_shown_join_dialog", false) -> "telegram"
            !prefs.getBoolean("is_supporter", false) && prefs.getString("last_support_sheet_date", null) != today &&
                Random.nextFloat() < 0.35f -> {
                delay(2500)
                prefs.edit { putString("last_support_sheet_date", today) }
                "support"
            }
            else -> null
        }
    }
    val dismissSpotify = {
        prefs.edit { putBoolean("has_seen_spotify_announcement_1_8_2", true) }
        prompt = null
    }
    val dismissTelegram = {
        telegram.edit { putBoolean("has_shown_join_dialog", true) }
        prompt = null
    }
    when (prompt) {
        "spotify" -> SpotifyFeatureUpdateBottomSheet(
            onConnectSpotify = { dismissSpotify(); onSpotify() },
            onOpenAccount = { dismissSpotify(); onAccount() }, onDismiss = dismissSpotify)
        "telegram" -> TelegramJoinDialog(onDismiss = dismissTelegram, onJoin = {
            dismissTelegram()
            TelegramHelper.openTelegram(context, domain = "SpatialFlow")
        })
        "support" -> SupportBottomSheet(false, { prompt = null }) {
            prefs.edit { putBoolean("awaiting_supporter_reward", true) }
            prompt = null
            context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://supportspatialflow.vercel.app/")))
        }
    }
}
