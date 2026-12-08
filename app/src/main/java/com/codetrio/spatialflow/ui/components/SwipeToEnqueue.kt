package com.codetrio.spatialflow.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.codetrio.spatialflow.data.innertube.OnlineSong
import com.codetrio.spatialflow.data.innertube.toPlayableSong
import com.codetrio.spatialflow.model.SongItem
import com.codetrio.spatialflow.ui.SnackbarController
import kotlin.math.abs

internal val LocalEnqueueSongs = staticCompositionLocalOf<((List<SongItem>, Boolean) -> Unit)?> { null }

@Composable
internal fun SwipeOnlineSong(song: OnlineSong?, content: @Composable () -> Unit) {
    val enqueue = LocalEnqueueSongs.current
    if (song == null || enqueue == null) content()
    else SwipeToEnqueue(song.videoId, onEnqueue = { next ->
        enqueue(listOf(song.toPlayableSong()), next)
        SnackbarController.showMessage(if (next) "Playing next" else "Added to queue")
    }, content = content)
}

@Composable
internal fun SwipeToEnqueue(identity: Any, onEnqueue: (Boolean) -> Unit, content: @Composable () -> Unit) {
    val direction = if (LocalLayoutDirection.current == LayoutDirection.Rtl) -1 else 1
    val enqueue by rememberUpdatedState(onEnqueue)
    var offset by remember(identity) { mutableFloatStateOf(0f) }
    Box(Modifier.fillMaxWidth().clipToBounds().pointerInput(identity, direction) {
        try {
            detectHorizontalDragGestures(
                onDragCancel = { offset = 0f },
                onDragEnd = {
                    val distance = offset
                    offset = 0f
                    if (abs(distance) >= size.width * 0.28f) enqueue(distance * direction > 0)
                }
            ) { change, delta ->
                change.consume()
                offset = (offset + delta).coerceIn(-size.width.toFloat(), size.width.toFloat())
            }
        } finally { offset = 0f }
    }) {
        if (offset != 0f) {
            val next = offset * direction > 0f
            Box(Modifier.matchParentSize().background(MaterialTheme.colorScheme.secondaryContainer),
                contentAlignment = if (next) Alignment.CenterStart else Alignment.CenterEnd) {
                Text(if (next) "Play next" else "Add to queue", Modifier.padding(horizontal = 12.dp),
                    style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSecondaryContainer)
            }
        }
        Box(Modifier.fillMaxWidth().graphicsLayer { translationX = offset }) { content() }
    }
}
