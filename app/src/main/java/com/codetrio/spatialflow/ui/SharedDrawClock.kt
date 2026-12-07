package com.codetrio.spatialflow.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.runtime.withFrameNanos
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

private class DrawClock(private val scope: CoroutineScope) {
    val millis = mutableLongStateOf(0L)
    private var consumers = 0
    private var frames: Job? = null

    fun acquire() {
        if (consumers++ != 0) return
        frames = scope.launch {
            var origin = 0L
            while (isActive) withFrameNanos { now ->
                if (origin == 0L) origin = now
                millis.longValue = (now - origin) / 1_000_000L
            }
        }
    }

    fun release() {
        if (--consumers == 0) {
            frames?.cancel()
            frames = null
        }
    }
}

private val LocalDrawClock = staticCompositionLocalOf<DrawClock?> { null }

/** One frame callback for every attached shimmer/equalizer, stopped when there are none. */
@Composable
internal fun SharedDrawClock(content: @Composable () -> Unit) {
    val scope = rememberCoroutineScope()
    val clock = remember(scope) { DrawClock(scope) }
    CompositionLocalProvider(LocalDrawClock provides clock, content = content)
}

@Composable
internal fun rememberDrawTimeMillis(): () -> Long {
    val shared = LocalDrawClock.current
    val clock = if (shared != null) shared else {
        val scope = rememberCoroutineScope()
        remember(scope) { DrawClock(scope) }
    }
    DisposableEffect(clock) {
        clock.acquire()
        onDispose { clock.release() }
    }
    return remember(clock) { { clock.millis.longValue } }
}

internal fun trianglePulse(millis: Long, halfPeriodMillis: Long): Float {
    val phase = (millis.coerceAtLeast(0L) % (halfPeriodMillis * 2)).toFloat() / halfPeriodMillis
    return if (phase <= 1f) phase else 2f - phase
}
