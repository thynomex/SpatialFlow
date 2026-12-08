package com.codetrio.spatialflow.ui.canvas

import android.app.Application
import android.content.Context
import android.graphics.Bitmap
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.platform.LocalContext
import com.codetrio.spatialflow.model.SongItem
import com.codetrio.spatialflow.ui.theme.observeKey

internal class PlayerCanvas(val url: String, val cacheOnly: Boolean = false) {
    var frame by mutableStateOf<Bitmap?>(null)
}

internal val LocalPlayerCanvas = staticCompositionLocalOf<PlayerCanvas?> { null }

@Composable
internal fun ProvidePlayerCanvas(song: SongItem?, active: Boolean, content: @Composable () -> Unit) {
    val app = LocalContext.current.applicationContext as Application
    val prefs = remember(app) { app.getSharedPreferences("AppSettings", Context.MODE_PRIVATE) }
    val enabled by prefs.observeKey("show_animated_art", true)
    val offline by prefs.observeKey("offline_only_mode", false)
    val dataSaver by prefs.observeKey("data_saver", false)
    val order by prefs.observeKey("canvas_provider_order", "spotify,apple_music")
    val visible = active && enabled && (!dataSaver || offline) && rememberCanvasForeground()
    val resolver = remember(app) { TrackCanvasResolver(app) }
    var canvas by remember(song?.videoId, song?.id, song?.title, song?.artist, order, visible, offline) { mutableStateOf<PlayerCanvas?>(null) }
    LaunchedEffect(song?.id, song?.videoId, song?.title, song?.artist, order, visible, offline) {
        if (visible && song != null) canvas = resolver.resolve(song, order, offline)?.let { PlayerCanvas(it, offline) }
    }
    CompositionLocalProvider(LocalPlayerCanvas provides canvas, content = content)
}
