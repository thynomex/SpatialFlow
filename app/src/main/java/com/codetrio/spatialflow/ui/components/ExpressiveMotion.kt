package com.codetrio.spatialflow.ui.components

import android.database.ContentObserver
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import androidx.compose.animation.core.SnapSpec
import androidx.compose.animation.core.SpringSpec
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext

val ExpressiveFastSpatial: SpringSpec<Float> = spring(dampingRatio = 0.9f, stiffness = 1400f)
val ExpressiveDefaultSpatial: SpringSpec<Float> = spring(dampingRatio = 0.9f, stiffness = 700f)
val ExpressiveSlowSpatial: SpringSpec<Float> = spring(dampingRatio = 0.9f, stiffness = 300f)
val ExpressiveFastEffects: SpringSpec<Float> = spring(dampingRatio = 1f, stiffness = 1400f)
val ExpressiveDefaultEffects: SpringSpec<Float> = spring(dampingRatio = 1f, stiffness = 700f)
val ExpressiveSnap: SnapSpec<Float> = snap()

fun resolveMotionScale(animatorDurationScale: Float, reduceMotionPref: Boolean): Float = when {
    reduceMotionPref -> 0f
    !animatorDurationScale.isFinite() || animatorDurationScale < 0f -> 1f
    else -> animatorDurationScale
}

@Composable
fun rememberReducedMotion(reduceMotionPref: Boolean = false): Boolean {
    val resolver = LocalContext.current.contentResolver
    val readScale = remember(resolver) {
        {
            try {
                Settings.Global.getFloat(resolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f)
            } catch (_: SecurityException) {
                1f
            }
        }
    }
    val durationScale = remember(resolver) { mutableFloatStateOf(readScale()) }
    DisposableEffect(resolver) {
        val observer = object : ContentObserver(Handler(Looper.getMainLooper())) {
            override fun onChange(selfChange: Boolean) {
                durationScale.floatValue = readScale()
            }
        }
        val registered = try {
            resolver.registerContentObserver(
                Settings.Global.getUriFor(Settings.Global.ANIMATOR_DURATION_SCALE), false, observer
            )
            true
        } catch (_: SecurityException) {
            false
        }
        durationScale.floatValue = readScale()
        onDispose {
            if (registered) resolver.unregisterContentObserver(observer)
        }
    }
    return resolveMotionScale(durationScale.floatValue, reduceMotionPref) == 0f
}
