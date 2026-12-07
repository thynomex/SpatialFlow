package com.codetrio.spatialflow.ui.theme

import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

enum class GlassQuality { Off, Balanced, LiquidGlass }

@Immutable
data class GlassStyle(
    val darkSurface: Color = Color(0xFF181B24),
    val lightSurface: Color = Color(0xFFF8F9FF),
    val darkSurfaceAlpha: Float = 0.90f,
    val lightSurfaceAlpha: Float = 0.92f,
    val elevationTint: Color = Color(0xFFB9C5FF),
    val elevationTintAlpha: Float = 0.045f,
    val darkHighlightAlpha: Float = 0.28f,
    val lightHighlightAlpha: Float = 0.72f,
    val borderWidth: Dp = 1.dp
) {
    init {
        require(listOf(
            darkSurfaceAlpha, lightSurfaceAlpha, elevationTintAlpha,
            darkHighlightAlpha, lightHighlightAlpha
        ).all { it.isFinite() && it in 0f..1f })
        require(borderWidth.value.isFinite() && borderWidth.value >= 0f)
    }

    fun surfaceColor(quality: GlassQuality, isDark: Boolean): Color {
        val base = if (isDark) darkSurface else lightSurface
        val alpha = when (quality) {
            GlassQuality.Off -> 1f
            GlassQuality.Balanced -> if (isDark) darkSurfaceAlpha else lightSurfaceAlpha
            GlassQuality.LiquidGlass -> if (isDark) darkSurfaceAlpha - 0.12f else lightSurfaceAlpha - 0.10f
        }.coerceIn(0f, 1f)
        return elevationTint.copy(alpha = elevationTintAlpha)
            .compositeOver(base.copy(alpha = 1f)).copy(alpha = alpha)
    }
}

object GlassTokens {
    val Chrome = GlassStyle()
    val Card = GlassStyle(darkSurfaceAlpha = 0.90f, lightSurfaceAlpha = 0.94f)
    val CardRadius = 24.dp
    val NavigationHeight = 80.dp
    val NavigationRailWidth = 88.dp
    val ChromeMargin = 8.dp
    val HorizontalMargin = 16.dp
    val BackdropBlurRadius = 24.dp
    val MaxBackdropBlurRadius = 64.dp
}
