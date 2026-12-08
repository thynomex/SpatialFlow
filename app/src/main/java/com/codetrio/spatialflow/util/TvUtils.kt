package com.codetrio.spatialflow.util

import android.app.UiModeManager
import android.content.Context
import android.content.pm.PackageManager
import android.content.res.Configuration
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.border
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.runtime.setValue
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp

/**
 * Android TV & Google TV Detection and D-Pad Focus Utilities.
 */
object TvUtils {

    /**
     * Checks whether the current host device is an Android TV / Google TV device.
     */
    @Suppress("DEPRECATION")
    fun isTv(context: Context): Boolean {
        val uiModeManager = context.getSystemService(Context.UI_MODE_SERVICE) as? UiModeManager
        val isUiModeTv = uiModeManager?.currentModeType == Configuration.UI_MODE_TYPE_TELEVISION
        val hasLeanback = context.packageManager.hasSystemFeature(PackageManager.FEATURE_LEANBACK)
        val hasTelevision = context.packageManager.hasSystemFeature(PackageManager.FEATURE_TELEVISION)
        return isUiModeTv || hasLeanback || hasTelevision
    }
}

/**
 * Composable helper returning true if running on Android TV.
 */
@Composable
fun isTvDevice(): Boolean {
    val context = LocalContext.current
    return remember(context) { TvUtils.isTv(context) }
}

/**
 * Adds an expressive D-Pad focus indicator (scaling and glowing border) when focused on Android TV.
 * On mobile/touch devices, this safely behaves as standard Compose without unwanted borders.
 */
fun Modifier.tvFocusHighlight(shape: Shape = RoundedCornerShape(16.dp)): Modifier = composed {
    if (!isTvDevice()) return@composed this
    var focused by remember { androidx.compose.runtime.mutableStateOf(false) }
    val scale by animateFloatAsState(if (focused) 1.04f else 1f, label = "TvFocusScale")
    this.onFocusChanged { focused = it.hasFocus }.scale(scale).then(
        if (focused) Modifier.border(2.dp, androidx.compose.material3.MaterialTheme.colorScheme.primary, shape)
        else Modifier
    )
}
