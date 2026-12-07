package com.codetrio.spatialflow.ui.components

import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AdaptiveLayoutTest {
    @Test fun phonePortraitUsesBottomNavigationAndSinglePane() {
        val info = computeAdaptiveInfo(393, 851)
        assertEquals(SpatialWidthSizeClass.Compact, info.widthSizeClass)
        assertEquals(SpatialHeightSizeClass.Medium, info.heightSizeClass)
        assertFalse(info.isLandscape)
        assertFalse(info.useNavigationRail)
        assertFalse(info.useTwoPanePlayer)
        assertEquals(2, info.gridColumns)
        assertEquals(393.dp, info.contentMaxWidth)
        assertEquals(393, info.screenWidthDp)
        assertEquals(851, info.screenHeightDp)
    }

    @Test fun phoneLandscapeUsesAvailableWindowWidth() {
        val info = computeAdaptiveInfo(640, 360)
        assertTrue(info.isLandscape)
        assertTrue(info.useNavigationRail)
        assertFalse(info.useTwoPanePlayer)
        assertEquals(SpatialWidthSizeClass.Medium, info.widthSizeClass)
        assertEquals(SpatialHeightSizeClass.Compact, info.heightSizeClass)
        assertEquals(4, info.gridColumns)
    }

    @Test fun narrowLandscapePhoneKeepsBottomNavigation() {
        val info = computeAdaptiveInfo(480, 320)
        assertTrue(info.isLandscape)
        assertFalse(info.useNavigationRail)
        assertFalse(info.useTwoPanePlayer)
    }

    @Test fun unfoldedFoldableUsesRailAndTwoPanes() {
        val info = computeAdaptiveInfo(768, 1024)
        assertEquals(SpatialWidthSizeClass.Medium, info.widthSizeClass)
        assertEquals(SpatialHeightSizeClass.Expanded, info.heightSizeClass)
        assertTrue(info.useNavigationRail)
        assertTrue(info.useTwoPanePlayer)
        assertEquals(4, info.gridColumns)
    }

    @Test fun tenInchTabletCapsContentAndGrid() {
        val info = computeAdaptiveInfo(1280, 800)
        assertEquals(SpatialWidthSizeClass.Expanded, info.widthSizeClass)
        assertTrue(info.isLandscape)
        assertTrue(info.useNavigationRail)
        assertTrue(info.useTwoPanePlayer)
        assertEquals(6, info.gridColumns)
        assertEquals(1200.dp, info.contentMaxWidth)
    }

    @Test fun portraitTabletStillUsesRailAndTwoPanes() {
        val info = computeAdaptiveInfo(800, 1280)
        assertFalse(info.isLandscape)
        assertTrue(info.useNavigationRail)
        assertTrue(info.useTwoPanePlayer)
        assertEquals(800.dp, info.contentMaxWidth)
    }

    @Test fun compactWidthEndsAt599() = assertWidth(599, SpatialWidthSizeClass.Compact, false, false)
    @Test fun mediumWidthStartsAt600() = assertWidth(600, SpatialWidthSizeClass.Medium, true, false)
    @Test fun singlePaneEndsAt719() = assertWidth(719, SpatialWidthSizeClass.Medium, true, false)
    @Test fun twoPanesStartAt720() = assertWidth(720, SpatialWidthSizeClass.Medium, true, true)
    @Test fun mediumWidthEndsAt839() = assertWidth(839, SpatialWidthSizeClass.Medium, true, true)
    @Test fun expandedWidthStartsAt840() = assertWidth(840, SpatialWidthSizeClass.Expanded, true, true)

    @Test fun heightBreakpointsAreExact() {
        assertEquals(SpatialHeightSizeClass.Compact, computeAdaptiveInfo(400, 479).heightSizeClass)
        assertEquals(SpatialHeightSizeClass.Medium, computeAdaptiveInfo(400, 480).heightSizeClass)
        assertEquals(SpatialHeightSizeClass.Medium, computeAdaptiveInfo(400, 899).heightSizeClass)
        assertEquals(SpatialHeightSizeClass.Expanded, computeAdaptiveInfo(400, 900).heightSizeClass)
    }

    @Test fun squareWindowIsNotLandscape() {
        assertFalse(computeAdaptiveInfo(720, 720).isLandscape)
    }

    @Test fun invalidDimensionsAreClampedWithoutOverflow() {
        val info = computeAdaptiveInfo(Int.MIN_VALUE, -1)
        assertEquals(0, info.screenWidthDp)
        assertEquals(0, info.screenHeightDp)
        assertEquals(0.dp, info.contentMaxWidth)
        assertEquals(1, info.gridColumns)
        assertFalse(info.useNavigationRail)
        assertEquals(6, computeAdaptiveInfo(Int.MAX_VALUE, Int.MAX_VALUE).gridColumns)
    }

    @Test fun gridUsesWholeTilesAndAtLeastOneColumn() {
        mapOf(-1 to 1, 0 to 1, 159 to 1, 160 to 1, 319 to 1, 320 to 2, 599 to 3,
            600 to 3, 719 to 4, 720 to 4, 839 to 5, 840 to 5, 960 to 6, 2000 to 6
        ).forEach { (width, columns) -> assertEquals("width=$width", columns, adaptiveGridColumns(width)) }
    }

    @Test fun customGridTileAndColumnCapsAreRespected() {
        assertEquals(4, adaptiveGridColumns(1000, minTileDp = 200, maxColumns = 4))
        assertEquals(3, adaptiveGridColumns(601, minTileDp = 200, maxColumns = 8))
        assertEquals(1, adaptiveGridColumns(2000, maxColumns = 1))
        assertEquals(Int.MAX_VALUE, adaptiveGridColumns(Int.MAX_VALUE, 1, Int.MAX_VALUE))
    }

    @Test(expected = IllegalArgumentException::class)
    fun gridRejectsZeroTileWidth() { adaptiveGridColumns(400, minTileDp = 0) }

    @Test(expected = IllegalArgumentException::class)
    fun gridRejectsNegativeTileWidth() { adaptiveGridColumns(400, minTileDp = -1) }

    @Test(expected = IllegalArgumentException::class)
    fun gridRejectsZeroColumnCap() { adaptiveGridColumns(400, maxColumns = 0) }

    @Test(expected = IllegalArgumentException::class)
    fun gridRejectsNegativeColumnCap() { adaptiveGridColumns(400, maxColumns = -1) }

    @Test fun listColumnsFollowWidthClass() {
        assertEquals(1, adaptiveListColumns(-1))
        assertEquals(1, adaptiveListColumns(599))
        assertEquals(2, adaptiveListColumns(600))
        assertEquals(2, adaptiveListColumns(839))
        assertEquals(2, adaptiveListColumns(840))
        assertEquals(2, adaptiveListColumns(Int.MAX_VALUE))
    }

    @Test fun foldAndMultiWindowResizeRecomputePolicy() {
        val unfolded = computeAdaptiveInfo(840, 900)
        val folded = computeAdaptiveInfo(420, 900)
        assertTrue(unfolded.useTwoPanePlayer)
        assertFalse(folded.useTwoPanePlayer)
        assertFalse(folded.useNavigationRail)
        assertEquals(folded, computeAdaptiveInfo(420, 900))
    }

    private fun assertWidth(width: Int, expected: SpatialWidthSizeClass, rail: Boolean, twoPane: Boolean) {
        val info = computeAdaptiveInfo(width, 900)
        assertEquals(expected, info.widthSizeClass)
        assertEquals(rail, info.useNavigationRail)
        assertEquals(twoPane, info.useTwoPanePlayer)
    }
}
