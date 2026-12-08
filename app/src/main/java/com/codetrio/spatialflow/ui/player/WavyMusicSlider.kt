package com.codetrio.spatialflow.ui.player

import android.annotation.SuppressLint
import androidx.compose.animation.core.*
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsDraggedAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.runtime.*
import androidx.compose.ui.draw.drawWithContent
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.codetrio.spatialflow.service.automix.AutoMixUiState
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.max
import kotlin.math.*
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.setProgress
import kotlin.math.roundToInt

/**
 * A highly optimized, custom Bezier curve wavy slider.
 * Flattens out automatically during user scrub operations to aid tracking visual precision.
 */
@OptIn(ExperimentalMaterial3Api::class)
@SuppressLint("UnusedBoxWithConstraintsScope")
@Composable
fun WavyMusicSlider(
    value: Float,
    onValueChange: (Float) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    valueRange: ClosedFloatingPointRange<Float> = 0f..1f,
    onValueChangeFinished: (() -> Unit)? = null,
    interactionSource: MutableInteractionSource = remember { MutableInteractionSource() },
    trackHeight: Dp = 4.dp,
    thumbRadius: Dp = 10.dp,
    activeTrackColor: Color = MaterialTheme.colorScheme.primary,
    inactiveTrackColor: Color = MaterialTheme.colorScheme.surfaceVariant,
    thumbColor: Color = MaterialTheme.colorScheme.primary,
    waveAmplitudeWhenPlaying: Dp = 2.5.dp,
    waveLength: Dp = 48.dp,
    waveAnimationDuration: Int = 2200,
    hideInactiveTrackPortion: Boolean = true,
    isPlaying: Boolean = true,
    thumbLineHeightWhenInteracting: Dp = 20.dp,
    isWaveEligible: Boolean = true,
    semanticsLabel: String? = null,
    semanticsProgressStep: Float = 0.01f,
    seekbarStyle: SeekbarStyle = SeekbarStyle.WAVY,
    showMixWindow: Boolean = false
) {
    val window = if (showMixWindow) AutoMixUiState.transitionWindow.collectAsStateWithLifecycle() else null
    val trackModifier = if (window == null) modifier else modifier.drawWithContent {
        drawContent()
        val marker = window.value ?: return@drawWithContent
        val margin = if (seekbarStyle == SeekbarStyle.APPLE) 0f else thumbRadius.toPx()
        val width = (size.width - margin * 2).coerceAtLeast(0f)
        val left = margin + width * marker.startFraction.coerceIn(0f, 1f)
        val right = margin + width * marker.endFraction.coerceIn(0f, 1f)
        if (right > left) {
            drawLine(activeTrackColor.copy(alpha = 0.65f), Offset(left, center.y), Offset(right, center.y),
                strokeWidth = trackHeight.toPx() + 3.dp.toPx(), cap = StrokeCap.Round)
        }
    }
    if (seekbarStyle == SeekbarStyle.APPLE) {
        AppleMusicSlider(value, onValueChange, trackModifier, enabled, valueRange, onValueChangeFinished,
            interactionSource, activeTrackColor, inactiveTrackColor, thumbColor,
            semanticsLabel = semanticsLabel)
        return
    }
    val isDragged by interactionSource.collectIsDraggedAsState()
    val isPressed by interactionSource.collectIsPressedAsState()
    val isInteracting = isDragged || isPressed

    val thumbInteractionFraction = animateFloatAsState(
        targetValue = if (isInteracting) 1f else 0f,
        animationSpec = tween(250, easing = FastOutSlowInEasing),
        label = "ThumbInteractionAnim"
    )

    val shouldShowWave = seekbarStyle == SeekbarStyle.WAVY && isWaveEligible && isPlaying && !isInteracting

    val animatedWaveAmplitude = animateDpAsState(
        targetValue = if (shouldShowWave) waveAmplitudeWhenPlaying else 0.dp,
        animationSpec = tween(300, easing = FastOutSlowInEasing),
        label = "WaveAmplitudeAnim"
    )

    // Infinitely shifting phase when active
    val phaseShiftAnim = remember { Animatable(0f) }
    LaunchedEffect(shouldShowWave, waveAnimationDuration) {
        if (shouldShowWave && waveAnimationDuration > 0) {
            val fullRotation = (2 * PI).toFloat()
            while (shouldShowWave) {
                val start = (phaseShiftAnim.value % fullRotation).let { if (it < 0f) it + fullRotation else it }
                phaseShiftAnim.snapTo(start)
                phaseShiftAnim.animateTo(
                    targetValue = start + fullRotation,
                    animationSpec = tween(durationMillis = waveAnimationDuration, easing = LinearEasing)
                )
            }
        }
    }

    val trackHeightPx = with(LocalDensity.current) { trackHeight.toPx() }
    val thumbRadiusPx = with(LocalDensity.current) { thumbRadius.toPx() }
    val waveLengthPx = with(LocalDensity.current) { waveLength.toPx() }
    val waveFrequency = if (waveLengthPx > 0f) ((2 * PI) / waveLengthPx).toFloat() else 0f
    
    val thumbLineHeightPxInternal = with(LocalDensity.current) { thumbLineHeightWhenInteracting.toPx() }
    val thumbGapPx = with(LocalDensity.current) { 4.dp.toPx() }

    val sliderVisualHeight = remember(trackHeight, thumbRadius, thumbLineHeightWhenInteracting) {
        max(trackHeight * 2, max(thumbRadius * 2, thumbLineHeightWhenInteracting) + 8.dp)
    }

    val hapticFeedback = LocalHapticFeedback.current
    val context = androidx.compose.ui.platform.LocalContext.current
    val hapticPrefs = remember(context) { context.getSharedPreferences("AppSettings", android.content.Context.MODE_PRIVATE) }
    val clampedValue = value.coerceIn(valueRange.start, valueRange.endInclusive)
    val normalizedValue = if (valueRange.endInclusive == valueRange.start) 0f
        else ((clampedValue - valueRange.start) / (valueRange.endInclusive - valueRange.start)).coerceIn(0f, 1f)

    // Smoothly animate seeking/playback progress using M3 Expressive Motion physics
    val animatedNormalizedValue = animateFloatAsState(
        targetValue = normalizedValue,
        animationSpec = if (normalizedValue == 0f) {
            // Material 3 Slow Spatial spring (Stiffness: 200f, Damping: 0.75f) for hero song transitions
            spring(
                dampingRatio = 0.75f,
                stiffness = 200f
            )
        } else {
            // Material 3 Default Effects spring (Stiffness: 380f, Damping: 1.0f) for linear playback interpolation
            spring(
                dampingRatio = Spring.DampingRatioNoBouncy,
                stiffness = 380f
            )
        },
        label = "ProgressValueAnim"
    )
    // Providers are evaluated only while drawing; animation frames never invalidate composition.
    val progressProvider = { if (isInteracting) normalizedValue else animatedNormalizedValue.value }
    val phaseProvider = { phaseShiftAnim.value }
    val amplitudeProvider = { animatedWaveAmplitude.value }
    val interactionProvider = { thumbInteractionFraction.value }

    val safeSemanticsStep = semanticsProgressStep.coerceIn(0.005f, 0.25f)
    val semanticNormalizedValue = remember(normalizedValue, safeSemanticsStep) {
        ((normalizedValue / safeSemanticsStep).roundToInt() * safeSemanticsStep).coerceIn(0f, 1f)
    }
    val semanticSliderValue = remember(semanticNormalizedValue, valueRange) {
        valueRange.start + semanticNormalizedValue * (valueRange.endInclusive - valueRange.start)
    }

    BoxWithConstraints(modifier = trackModifier.clipToBounds()) {
        val lastHapticStep = remember { mutableIntStateOf(-1) }

        Slider(
            value = clampedValue,
            onValueChange = { newValue ->
                val normalizedNew = if (valueRange.endInclusive == valueRange.start) 0f
                    else ((newValue - valueRange.start) / (valueRange.endInclusive - valueRange.start)).coerceIn(0f, 1f)
                
                // Quantum trigger for drag vibration ticks
                val currentStep = (normalizedNew * 50f).roundToInt()
                if (currentStep != lastHapticStep.intValue) {
                    if (hapticPrefs.getBoolean("haptic_slider_ticks", true) &&
                        hapticPrefs.getBoolean("haptics_enabled", false) && hapticPrefs.getFloat("vibration_strength", 80f) > 0f) {
                        hapticFeedback.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    }
                    lastHapticStep.intValue = currentStep
                }
                onValueChange(newValue)
            },
            modifier = Modifier
                .fillMaxWidth()
                .height(sliderVisualHeight)
                .clearAndSetSemantics {
                    if (!semanticsLabel.isNullOrBlank()) {
                        contentDescription = semanticsLabel
                    }
                    progressBarRangeInfo = ProgressBarRangeInfo(
                        current = semanticSliderValue,
                        range = valueRange.start..valueRange.endInclusive,
                        steps = 0
                    )
                    if (enabled) {
                        setProgress { requested ->
                            val coerced = requested.coerceIn(valueRange.start, valueRange.endInclusive)
                            onValueChange(coerced)
                            onValueChangeFinished?.invoke()
                            true
                        }
                    }
                },
            enabled = enabled,
            valueRange = valueRange,
            onValueChangeFinished = onValueChangeFinished,
            interactionSource = interactionSource,
            colors = SliderDefaults.colors(
                thumbColor = Color.Transparent,
                activeTrackColor = Color.Transparent,
                inactiveTrackColor = Color.Transparent
            )
        )

        Spacer(
            modifier = Modifier
                .fillMaxWidth()
                .height(sliderVisualHeight)
                .drawWithCache {
                    val canvasWidth = size.width
                    val localCenterY = size.height / 2f
                    val localTrackStart = thumbRadiusPx
                    val localTrackEnd = canvasWidth - thumbRadiusPx
                    val localTrackWidth = (localTrackEnd - localTrackStart).coerceAtLeast(0f)
                    val taperDistancePx = 64.dp.toPx()
                    val wavePath = Path()
                    val activeStroke = Stroke(
                        width = trackHeightPx, cap = StrokeCap.Round, join = StrokeJoin.Round, miter = 1f
                    )
                    val activeShader = android.graphics.LinearGradient(
                        0f, 0f, 1f, 0f,
                        intArrayOf(activeTrackColor.copy(alpha = 0.35f).toArgb(), activeTrackColor.toArgb()),
                        null, android.graphics.Shader.TileMode.CLAMP
                    )
                    val activeGradient = ShaderBrush(activeShader)
                    val gradientMatrix = android.graphics.Matrix()
                    val expressiveHeight = 12.dp.toPx()
                    val minimalHeight = 3.dp.toPx()
                    val dotRadius = 3.dp.toPx()
                    val pillWidth = 8.dp.toPx()
                    val pillHeight = 24.dp.toPx()
                    val glowColor = activeTrackColor.copy(alpha = 0.12f)
                    val glowWidth = 10.dp.toPx()

                    onDrawWithContent {
                        val renderNormalizedValue = progressProvider()
                        val phaseShift = phaseProvider()
                        val waveAmplitudePxInternal = amplitudeProvider().toPx()
                        val thumbInteractionFraction = interactionProvider()
                        val currentProgressPxEndVisual = localTrackStart + localTrackWidth * renderNormalizedValue
                        
                        if (seekbarStyle != SeekbarStyle.WAVY) {
                            val height = when (seekbarStyle) {
                                SeekbarStyle.EXPRESSIVE -> expressiveHeight
                                SeekbarStyle.MINIMAL -> minimalHeight
                                else -> trackHeightPx
                            }
                            if (seekbarStyle == SeekbarStyle.CLASSIC) {
                                drawLine(glowColor, Offset(localTrackStart, localCenterY),
                                    Offset(currentProgressPxEndVisual, localCenterY), glowWidth, StrokeCap.Round)
                            }
                            drawLine(inactiveTrackColor, Offset(localTrackStart, localCenterY),
                                Offset(localTrackEnd, localCenterY), height, StrokeCap.Round)
                            drawLine(activeTrackColor, Offset(localTrackStart, localCenterY),
                                Offset(currentProgressPxEndVisual, localCenterY), height, StrokeCap.Round)
                            when (seekbarStyle) {
                                SeekbarStyle.EXPRESSIVE -> {
                                    val width = pillWidth * (1f + 0.75f * thumbInteractionFraction)
                                    val thumbHeight = pillHeight * (1f + 0.15f * thumbInteractionFraction)
                                    drawRoundRect(thumbColor,
                                        Offset(currentProgressPxEndVisual - width / 2f, localCenterY - thumbHeight / 2f),
                                        Size(width, thumbHeight), CornerRadius(width / 2f))
                                }
                                SeekbarStyle.MINIMAL -> drawCircle(thumbColor, dotRadius,
                                    Offset(currentProgressPxEndVisual, localCenterY))
                                else -> drawCircle(thumbColor, thumbRadiusPx,
                                    Offset(currentProgressPxEndVisual, localCenterY))
                            }
                            return@onDrawWithContent
                        }

                        // 1. Draw Inactive Track
                        if (hideInactiveTrackPortion) {
                            if (currentProgressPxEndVisual < localTrackEnd) {
                                drawLine(
                                    color = inactiveTrackColor,
                                    start = Offset(currentProgressPxEndVisual, localCenterY),
                                    end = Offset(localTrackEnd, localCenterY),
                                    strokeWidth = trackHeightPx,
                                    cap = StrokeCap.Round
                                )
                            }
                        } else {
                            drawLine(
                                color = inactiveTrackColor,
                                start = Offset(localTrackStart, localCenterY),
                                end = Offset(localTrackEnd, localCenterY),
                                strokeWidth = trackHeightPx,
                                cap = StrokeCap.Round
                            )
                        }

                        // 2. Draw Active Track (Sinusoidal Wave / Line) with Spatial Gradient
                        if (renderNormalizedValue > 0f) {
                            val activeTrackVisualEnd = currentProgressPxEndVisual - (thumbGapPx * thumbInteractionFraction)
                            gradientMatrix.setScale((activeTrackVisualEnd - localTrackStart).coerceAtLeast(1f), 1f)
                            gradientMatrix.postTranslate(localTrackStart, localCenterY)
                            activeShader.setLocalMatrix(gradientMatrix)

                            if (waveAmplitudePxInternal > 0.01f && waveFrequency > 0f) {
                                wavePath.reset()
                                val waveStartDrawX = localTrackStart
                                val waveEndDrawX = activeTrackVisualEnd.coerceAtLeast(waveStartDrawX)
                                if (waveEndDrawX > waveStartDrawX) {
                                    val periodPx = ((2 * PI) / waveFrequency).toFloat()
                                    val samplesPerCycle = 20f
                                    val waveStep = (periodPx / samplesPerCycle)
                                        .coerceAtLeast(1.2f)
                                        .coerceAtMost(trackHeightPx)

                                    fun yAt(x: Float): Float {
                                        val s = sin(waveFrequency * x + phaseShift)
                                        val breath = 1f
                                        // Taper active wave smoothly from the very start of the track
                                        val taper = ((x - waveStartDrawX) / taperDistancePx).coerceIn(0f, 1f)
                                        val finalAmplitude = waveAmplitudePxInternal * breath * taper

                                        return (localCenterY + finalAmplitude * s)
                                            .coerceIn(
                                                localCenterY - finalAmplitude - trackHeightPx / 2f,
                                                localCenterY + finalAmplitude + trackHeightPx / 2f
                                            )
                                    }

                                    var prevX = waveStartDrawX
                                    var prevY = yAt(prevX)
                                    wavePath.moveTo(prevX, prevY)

                                    var x = prevX + waveStep
                                    while (x < waveEndDrawX) {
                                        val y = yAt(x)
                                        val mX = (prevX + x) * 0.5f
                                        val mY = (prevY + y) * 0.5f
                                        wavePath.quadraticTo(prevX, prevY, mX, mY)
                                        prevX = x
                                        prevY = y
                                        x += waveStep
                                    }
                                    val endY = yAt(waveEndDrawX)
                                    wavePath.quadraticTo(prevX, prevY, waveEndDrawX, endY)

                                    drawPath(
                                        path = wavePath,
                                        brush = activeGradient,
                                        style = activeStroke
                                    )
                                }
                            } else {
                                if (activeTrackVisualEnd > localTrackStart) {
                                    drawLine(
                                        brush = activeGradient,
                                        start = Offset(localTrackStart, localCenterY),
                                        end = Offset(activeTrackVisualEnd, localCenterY),
                                        strokeWidth = trackHeightPx,
                                        cap = StrokeCap.Round
                                    )
                                }
                            }
                        }

                        // 3. Draw Sleek Hollow Halo Ring / Capsule-morphing Thumb
                        val currentThumbCenterX = localTrackStart + localTrackWidth * renderNormalizedValue
                        
                        fun fastLerp(start: Float, stop: Float, fraction: Float): Float {
                            return start + (stop - start) * fraction
                        }

                        val thumbCurrentWidthPx = fastLerp(thumbRadiusPx * 2f, trackHeightPx * 1.2f, thumbInteractionFraction)
                        val thumbCurrentHeightPx = fastLerp(thumbRadiusPx * 2f, thumbLineHeightPxInternal, thumbInteractionFraction)

                        drawRoundRect(
                            color = thumbColor,
                            topLeft = Offset(
                                currentThumbCenterX - thumbCurrentWidthPx / 2f,
                                localCenterY - thumbCurrentHeightPx / 2f
                            ),
                            size = Size(thumbCurrentWidthPx, thumbCurrentHeightPx),
                            cornerRadius = CornerRadius(thumbCurrentWidthPx / 2f)
                        )
                    }
                }
        )
    }
}
