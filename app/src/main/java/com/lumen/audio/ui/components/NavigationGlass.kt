package com.lumen.audio.ui.components

import android.os.Build
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.unit.dp
import com.lumen.audio.ui.theme.GlassQuality
import com.lumen.audio.ui.theme.rememberSpatialHazeState
import com.lumen.audio.ui.theme.rememberSpatialHazeStyle
import com.lumen.audio.ui.theme.spatialHazeEffect
import com.lumen.audio.ui.theme.spatialHazeSource
import com.kyant.backdrop.backdrops.layerBackdrop
import com.kyant.backdrop.backdrops.rememberLayerBackdrop
import com.kyant.backdrop.drawBackdrop
import com.kyant.backdrop.effects.blur
import com.kyant.backdrop.effects.lens
import com.kyant.backdrop.effects.vibrancy

import com.kyant.backdrop.Backdrop
import dev.chrisbanes.haze.HazeState

internal data class NavigationGlass(
    val source: Modifier,
    val bar: Modifier,
    val hazeState: HazeState? = null,
    val backdrop: Backdrop? = null
)

@Composable
internal fun rememberNavigationGlass(quality: GlassQuality, floating: Boolean): NavigationGlass {
    val shape = if (floating) CircleShape else RectangleShape
    val haze = rememberSpatialHazeState(quality != GlassQuality.Off)
    if (quality == GlassQuality.LiquidGlass && Build.VERSION.SDK_INT >= 33) {
        val backdrop = rememberLayerBackdrop()
        return NavigationGlass(
            source = Modifier.layerBackdrop(backdrop).then(if (haze != null) Modifier.spatialHazeSource(haze) else Modifier),
            bar = Modifier.drawBackdrop(
                backdrop = backdrop, shape = { shape }, effects = {
                    vibrancy()
                    blur(10.dp.toPx())
                    lens(12.dp.toPx(), 18.dp.toPx(), depthEffect = true, chromaticAberration = true)
                }
            ),
            hazeState = haze,
            backdrop = backdrop
        )
    }
    if (haze == null) return NavigationGlass(Modifier, Modifier, null, null)
    val surfaceColor = MaterialTheme.colorScheme.surface
    val hazeStyle = if (quality == GlassQuality.LiquidGlass) {
        rememberSpatialHazeStyle(
            backgroundColor = surfaceColor,
            blurRadius = 10.dp,
            tint = surfaceColor.copy(alpha = 0.24f)
        )
    } else {
        rememberSpatialHazeStyle(
            backgroundColor = surfaceColor,
            blurRadius = 22.dp,
            tint = surfaceColor.copy(alpha = 0.62f)
        )
    }
    return NavigationGlass(
        source = Modifier.spatialHazeSource(haze),
        bar = Modifier.spatialHazeEffect(haze, style = hazeStyle, backgroundColor = surfaceColor, shape = shape),
        hazeState = haze,
        backdrop = null
    )
}
