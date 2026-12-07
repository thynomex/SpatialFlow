package com.codetrio.spatialflow.ui.player

internal fun isFullPlayerLayerVisible(expansion: Float): Boolean = expansion > 0.01f

internal fun isMiniPlayerLayerVisible(expansion: Float): Boolean = expansion < 0.99f

internal fun isQueueLayerVisible(expanded: Boolean, offset: Float, hiddenOffset: Float): Boolean =
    expanded || offset < hiddenOffset - 1f
