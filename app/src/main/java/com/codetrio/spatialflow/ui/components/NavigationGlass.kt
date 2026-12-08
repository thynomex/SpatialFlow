package com.codetrio.spatialflow.ui.components

import android.os.Build
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.unit.dp
import com.codetrio.spatialflow.ui.theme.GlassQuality
import com.codetrio.spatialflow.ui.theme.rememberSpatialHazeState
import com.codetrio.spatialflow.ui.theme.spatialHazeEffect
import com.codetrio.spatialflow.ui.theme.spatialHazeSource
import com.kyant.backdrop.backdrops.layerBackdrop
import com.kyant.backdrop.backdrops.rememberLayerBackdrop
import com.kyant.backdrop.drawBackdrop
import com.kyant.backdrop.effects.blur
import com.kyant.backdrop.effects.lens
import com.kyant.backdrop.effects.vibrancy

internal data class NavigationGlass(val source: Modifier, val bar: Modifier)

@Composable
internal fun rememberNavigationGlass(quality: GlassQuality, floating: Boolean): NavigationGlass {
    val shape = if (floating) CircleShape else RectangleShape
    if (quality == GlassQuality.LiquidGlass && Build.VERSION.SDK_INT >= 33) {
        val backdrop = rememberLayerBackdrop()
        return NavigationGlass(Modifier.layerBackdrop(backdrop), Modifier.drawBackdrop(
            backdrop = backdrop, shape = { shape }, effects = {
                vibrancy()
                blur(10.dp.toPx())
                lens(12.dp.toPx(), 18.dp.toPx(), depthEffect = true, chromaticAberration = true)
            }
        ))
    }
    val haze = rememberSpatialHazeState(quality != GlassQuality.Off)
    return if (haze == null) NavigationGlass(Modifier, Modifier) else NavigationGlass(
        Modifier.spatialHazeSource(haze),
        Modifier.spatialHazeEffect(haze, backgroundColor = MaterialTheme.colorScheme.surface, shape = shape)
    )
}
