package com.codetrio.spatialflow.data.lyrics

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.sin
import kotlin.math.sqrt

enum class SpicyVisualStyle(val prefValue: String, val label: String) {
    BLOOM("bloom", "Bloom"),
    SPRING("spring", "Spring"),
    CLASSIC("classic", "Classic");

    companion object {
        fun fromPreference(value: String?): SpicyVisualStyle =
            entries.firstOrNull { it.prefValue == value || it.name == value } ?: BLOOM
    }
}

/**
 * Pure draw-phase animation physics ported directly from Spikerko/spicy-lyrics
 * (Shared.ts, LyricsAnimator.ts, Mixed.css). Zero heap allocations per frame.
 */
object SpicyLyricsPhysics {
    const val IDLE_LINE_SCALE = 0.95f
    const val ACTIVE_LINE_SCALE = 1.0f
    const val BLUR_MULTIPLIER_DP = 1.25f
    const val MAX_DISTANCE_BLUR_DP = 5.0f

    const val ACTIVE_LINE_OPACITY = 1.0f
    const val SUNG_LINE_OPACITY = 0.497f
    const val NOT_SUNG_LINE_OPACITY = 0.45f

    // Bloom fixed-width gradient feather: --SLR_FadeWidth: 0.882em
    const val BLOOM_FADE_EM = 0.882f

    // Bloom stiff barely-underdamped spring lift: Em = 0.0588, Omega = 5, Damping = 0.93
    private const val LIFT_EM = 0.0588f
    private const val LIFT_OMEGA = 5.0f
    private const val LIFT_DAMPING = 0.93f

    // Held-word bloom emphasis: FromMs = 1000, ToMs = 2000, GlowAlpha = 0.50
    private const val EMPHASIS_FROM_MS = 1000f
    private const val EMPHASIS_TO_MS = 2000f
    private const val EMPHASIS_MAX_GLOW_ALPHA = 0.50f
    private const val EMPHASIS_MAX_SCALE = 0.08f

    /** Progressive cinema bokeh blur scaled by distance from the currently active line. */
    fun distanceBlurDp(distanceFromActive: Int): Float {
        if (distanceFromActive <= 0) return 0f
        return (distanceFromActive * BLUR_MULTIPLIER_DP).coerceAtMost(MAX_DISTANCE_BLUR_DP)
    }

    fun lineTargetScale(isActive: Boolean): Float =
        if (isActive) ACTIVE_LINE_SCALE else IDLE_LINE_SCALE

    fun lineTargetAlpha(
        isActive: Boolean,
        isPast: Boolean,
        isBackground: Boolean,
        fadePrevious: Boolean
    ): Float = when {
        isActive -> ACTIVE_LINE_OPACITY
        isBackground -> 0f
        isPast -> if (fadePrevious) 0f else SUNG_LINE_OPACITY
        else -> NOT_SUNG_LINE_OPACITY
    }

    /**
     * Exact Spicy Lyrics Bloom closed-form damped harmonic spring lift (negative = upward in em).
     */
    fun bloomLiftEm(elapsedMs: Float): Float {
        if (elapsedMs <= 0f) return 0f
        val t = elapsedMs / 1000f
        val decay = exp((-LIFT_DAMPING * LIFT_OMEGA * t).toDouble()).toFloat()
        if (decay < 1e-4f) return -LIFT_EM
        val wd = LIFT_OMEGA * sqrt(1f - LIFT_DAMPING * LIFT_DAMPING)
        val unit = 1f - decay * (cos((wd * t).toDouble()).toFloat() + ((LIFT_DAMPING * LIFT_OMEGA) / wd) * sin((wd * t).toDouble()).toFloat())
        return -LIFT_EM * unit.coerceIn(0f, 1.05f)
    }

    /**
     * Spicy Lyrics Bloom held-word luminous glow alpha (0..0.50).
     * Short words get a subtle shimmer (0.16); held words >= 1s bloom up to 0.50.
     */
    fun bloomGlowAlpha(progress: Float, durationMs: Float): Float {
        if (progress <= 0f || progress >= 1f) return 0f
        val envelope = sin(progress.coerceIn(0f, 1f) * PI).toFloat()
        val holdStrength = ((durationMs - EMPHASIS_FROM_MS) / (EMPHASIS_TO_MS - EMPHASIS_FROM_MS)).coerceIn(0f, 1f)
        val peak = 0.18f + (EMPHASIS_MAX_GLOW_ALPHA - 0.18f) * holdStrength
        return (peak * envelope).coerceIn(0f, EMPHASIS_MAX_GLOW_ALPHA)
    }

    fun bloomWordScale(progress: Float, durationMs: Float): Float {
        if (progress <= 0f || progress >= 1f) return 1f
        val holdStrength = ((durationMs - EMPHASIS_FROM_MS) / (EMPHASIS_TO_MS - EMPHASIS_FROM_MS)).coerceIn(0f, 1f)
        if (holdStrength <= 0f) return 1f
        val envelope = sin(progress.coerceIn(0f, 1f) * PI).toFloat()
        return 1f + EMPHASIS_MAX_SCALE * holdStrength * envelope
    }

    /** Spicy Lyrics Spring renderer word Y-offset in em: +0.01 -> -0.0167 -> 0. */
    fun springWordYOffsetEm(progress: Float): Float {
        val p = progress.coerceIn(0f, 1f)
        return if (p < 0.9f) {
            val t = p / 0.9f
            val ease = sin(t * PI * 0.5).toFloat()
            0.01f + (-0.0167f - 0.01f) * ease
        } else {
            val t = (p - 0.9f) / 0.1f
            -0.0167f * (1f - t)
        }
    }

    /** Spicy Lyrics Spring renderer word scale: 0.95 -> 1.04 -> 1.0. */
    fun springWordScale(progress: Float): Float {
        val p = progress.coerceIn(0f, 1f)
        return if (p < 0.7f) {
            val t = p / 0.7f
            0.95f + (1.04f - 0.95f) * sin(t * PI * 0.5).toFloat()
        } else {
            val t = (p - 0.7f) / 0.3f
            1.04f - 0.04f * t
        }
    }

    /** Spicy Lyrics Spring renderer word glow envelope (0..0.42): ramps 0..0.15, holds 0.15..0.60, fades 0.60..1.0. */
    fun springWordGlowAlpha(progress: Float): Float {
        val p = progress.coerceIn(0f, 1f)
        val unit = when {
            p <= 0f || p >= 1f -> 0f
            p < 0.15f -> p / 0.15f
            p <= 0.60f -> 1f
            else -> (1f - p) / 0.40f
        }
        return (unit * 0.42f).coerceIn(0f, 0.42f)
    }

    /**
     * Exact Spicy Lyrics 3-dot musical interlude animation (`DotAnimations` in LyricsAnimator.ts).
     * Returns packed Triple(scale, yOffsetFraction, opacity) for dotIndex in 0..2.
     */
    fun interludeDotScale(dotIndex: Int, overallProgress: Float): Float {
        val local = ((overallProgress * 3f) - dotIndex).coerceIn(0f, 1f)
        return if (local <= 0f) 0.75f
        else if (local < 0.7f) 0.75f + (1.05f - 0.75f) * sin((local / 0.7f) * PI * 0.5).toFloat()
        else 1.05f - 0.05f * ((local - 0.7f) / 0.3f)
    }

    fun interludeDotYOffsetFraction(dotIndex: Int, overallProgress: Float): Float {
        val local = ((overallProgress * 3f) - dotIndex).coerceIn(0f, 1f)
        return if (local <= 0f || local >= 1f) 0f
        else if (local < 0.9f) -0.12f * sin((local / 0.9f) * PI * 0.5).toFloat()
        else -0.12f * (1f - (local - 0.9f) / 0.1f)
    }

    fun interludeDotOpacity(dotIndex: Int, overallProgress: Float): Float {
        val local = ((overallProgress * 3f) - dotIndex).coerceIn(0f, 1f)
        return if (local <= 0f) 0.35f
        else if (local < 0.6f) 0.35f + 0.65f * (local / 0.6f)
        else 1.0f
    }
}
