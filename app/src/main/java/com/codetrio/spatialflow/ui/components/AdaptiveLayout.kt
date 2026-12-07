package com.codetrio.spatialflow.ui.components

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.widthIn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.codetrio.spatialflow.ui.theme.GlassQuality
import com.codetrio.spatialflow.ui.theme.GlassTokens

enum class SpatialWidthSizeClass { Compact, Medium, Expanded }
enum class SpatialHeightSizeClass { Compact, Medium, Expanded }

@Immutable
data class SpatialAdaptiveInfo(
    val screenWidthDp: Int,
    val screenHeightDp: Int,
    val widthSizeClass: SpatialWidthSizeClass,
    val heightSizeClass: SpatialHeightSizeClass,
    val isLandscape: Boolean,
    val useNavigationRail: Boolean,
    val useTwoPanePlayer: Boolean,
    val gridColumns: Int,
    val contentMaxWidth: Dp
)

fun adaptiveGridColumns(widthDp: Int, minTileDp: Int = 160, maxColumns: Int = 6): Int {
    require(minTileDp > 0)
    require(maxColumns > 0)
    return (widthDp.coerceAtLeast(0) / minTileDp).coerceIn(1, maxColumns)
}

fun adaptiveListColumns(widthDp: Int): Int = if (widthDp < 600) 1 else 2

fun computeAdaptiveInfo(widthDp: Int, heightDp: Int): SpatialAdaptiveInfo {
    val width = widthDp.coerceAtLeast(0)
    val height = heightDp.coerceAtLeast(0)
    val widthClass = when {
        width < 600 -> SpatialWidthSizeClass.Compact
        width < 840 -> SpatialWidthSizeClass.Medium
        else -> SpatialWidthSizeClass.Expanded
    }
    val heightClass = when {
        height < 480 -> SpatialHeightSizeClass.Compact
        height < 900 -> SpatialHeightSizeClass.Medium
        else -> SpatialHeightSizeClass.Expanded
    }
    return SpatialAdaptiveInfo(
        screenWidthDp = width,
        screenHeightDp = height,
        widthSizeClass = widthClass,
        heightSizeClass = heightClass,
        isLandscape = width > height,
        useNavigationRail = width >= 600,
        useTwoPanePlayer = width >= 720,
        gridColumns = adaptiveGridColumns(width),
        contentMaxWidth = width.coerceAtMost(1200).dp
    )
}

@Composable
fun rememberSpatialAdaptiveInfo(): SpatialAdaptiveInfo {
    val configuration = LocalConfiguration.current
    val width = configuration.screenWidthDp
    val height = configuration.screenHeightDp
    return remember(width, height) { computeAdaptiveInfo(width, height) }
}

@Composable
fun AdaptiveNavigationScaffold(
    selectedRoute: String?,
    onNavigate: (String) -> Unit,
    modifier: Modifier = Modifier,
    destinations: List<GlassNavDestination> = GlassNavigationDefaults.destinations,
    adaptiveInfo: SpatialAdaptiveInfo = rememberSpatialAdaptiveInfo(),
    quality: GlassQuality = GlassQuality.Balanced,
    isDark: Boolean = isSystemInDarkTheme(),
    showLabels: Boolean = true,
    translationY: () -> Float = { 0f },
    playerExpansionFraction: () -> Float = { 0f },
    slideDistancePx: Float? = null,
    reduceMotionPref: Boolean = false,
    content: @Composable (PaddingValues) -> Unit
) {
    val direction = LocalLayoutDirection.current
    val safePadding = WindowInsets.safeDrawing.asPaddingValues()
    val start = safePadding.calculateStartPadding(direction)
    val end = safePadding.calculateEndPadding(direction)
    val top = safePadding.calculateTopPadding()
    val bottom = safePadding.calculateBottomPadding()
    val navBottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    val hasDestinations = destinations.isNotEmpty()
    val contentPadding = remember(adaptiveInfo.useNavigationRail, hasDestinations, start, end, top, bottom, navBottom) {
        PaddingValues(
            start = start + if (hasDestinations && adaptiveInfo.useNavigationRail) {
                GlassTokens.NavigationRailWidth + GlassTokens.ChromeMargin * 2
            } else 0.dp,
            top = top,
            end = end,
            bottom = if (hasDestinations && !adaptiveInfo.useNavigationRail) {
                maxOf(bottom, navBottom + GlassTokens.NavigationHeight + GlassTokens.ChromeMargin * 2)
            } else bottom
        )
    }
    Box(modifier.fillMaxSize()) {
        content(contentPadding)
        if (adaptiveInfo.useNavigationRail) {
            GlassNavigationRail(
                selectedRoute = selectedRoute,
                onNavigate = onNavigate,
                destinations = destinations,
                quality = quality,
                isDark = isDark,
                showLabels = showLabels,
                modifier = Modifier.align(Alignment.CenterStart).padding(
                    start = start + GlassTokens.ChromeMargin,
                    top = top + GlassTokens.ChromeMargin,
                    bottom = bottom + GlassTokens.ChromeMargin
                )
            )
        } else {
            GlassFloatingNavBar(
                selectedRoute = selectedRoute,
                onNavigate = onNavigate,
                destinations = destinations,
                quality = quality,
                isDark = isDark,
                showLabels = showLabels,
                translationY = translationY,
                playerExpansionFraction = playerExpansionFraction,
                slideDistancePx = slideDistancePx,
                reduceMotionPref = reduceMotionPref,
                modifier = Modifier.align(Alignment.BottomCenter).padding(start = start, end = end)
            )
        }
    }
}

@Composable
fun TwoPanePlayerLayout(
    modifier: Modifier = Modifier,
    adaptiveInfo: SpatialAdaptiveInfo = rememberSpatialAdaptiveInfo(),
    paneSpacing: Dp = 24.dp,
    artwork: @Composable BoxScope.() -> Unit,
    controls: @Composable BoxScope.() -> Unit
) {
    Box(modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        if (adaptiveInfo.useTwoPanePlayer) {
            Row(
                Modifier.widthIn(max = adaptiveInfo.contentMaxWidth).fillMaxSize(),
                horizontalArrangement = Arrangement.spacedBy(paneSpacing)
            ) {
                Box(Modifier.weight(1f).fillMaxHeight(), contentAlignment = Alignment.Center, content = artwork)
                Box(Modifier.weight(1f).fillMaxHeight(), content = controls)
            }
        } else {
            Column(
                Modifier.widthIn(max = adaptiveInfo.contentMaxWidth).fillMaxSize(),
                verticalArrangement = Arrangement.spacedBy(paneSpacing)
            ) {
                Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center, content = artwork)
                Box(Modifier.weight(1f).fillMaxWidth(), content = controls)
            }
        }
    }
}
