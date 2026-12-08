package com.codetrio.spatialflow.service.automix

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.sin

object CrossfadePolicy {
    fun outgoingGain(progress: Float): Float {
        val clamped = progress.coerceIn(0f, 1f)
        return cos(clamped.toDouble() * (PI / 2.0)).toFloat()
    }

    fun incomingGain(progress: Float): Float {
        val clamped = progress.coerceIn(0f, 1f)
        return sin(clamped.toDouble() * (PI / 2.0)).toFloat()
    }

    fun gentleIncomingGain(progress: Float): Float {
        val base = incomingGain(progress)
        return base * base
    }

    fun outgoingVolume(
        progress: Float,
        baseVolume: Float,
        maxGain: Float = 1.0f,
    ): Float = (baseVolume * outgoingGain(progress)).coerceIn(0f, maxGain)

    fun incomingVolume(
        progress: Float,
        baseVolume: Float,
        maxGain: Float = 1.0f,
    ): Float = (baseVolume * incomingGain(progress)).coerceIn(0f, maxGain)

    fun gentleIncomingVolume(
        progress: Float,
        baseVolume: Float,
        maxGain: Float = 1.0f,
    ): Float = (baseVolume * gentleIncomingGain(progress)).coerceIn(0f, maxGain)

    fun incomingVolume(progress: Float, baseVolume: Float, plan: AutoMixPlan?): Float =
        if (plan == null) incomingVolume(progress, baseVolume) else gentleIncomingVolume(progress, baseVolume)

    fun incomingSpeed(userSpeed: Float, plan: AutoMixPlan?): Float =
        if (plan == null) userSpeed else (userSpeed * plan.incomingPlaybackRate).coerceIn(0.05, 8.0).toFloat()

    fun usesAutomaticDuration(mode: String?, hasStoredDuration: Boolean): Boolean =
        if (mode == null) !hasStoredDuration else mode == "auto"

    fun automaticWindowMs(configuredMs: Long, trackDurationMs: Long): Long {
        if (configuredMs <= 0L || trackDurationMs <= 0L) return 0L
        return minOf(configuredMs, trackDurationMs / 10L).coerceAtLeast(1_000L)
    }

    fun applyFilters(
        plan: AutoMixPlan?,
        progress: Float,
        outgoing: AutoMixFilterProcessor,
        incoming: AutoMixFilterProcessor?,
    ) {
        if (incoming == null) return
        val cutoffs = filterCutoffs(plan, progress)
        outgoing.setCutoffs(cutoffs.outgoingLowPass, cutoffs.outgoingHighPass)
        incoming.setCutoffs(OPEN_LOW_PASS, cutoffs.incomingHighPass)
    }

    private val OPEN_LOW_PASS = AutoMixFilterProcessor.OPEN_HZ.toDouble()
    private val OFF_HIGH_PASS = AutoMixFilterProcessor.OFF_HZ.toDouble()

    internal data class FilterCutoffs(
        val outgoingLowPass: Double = OPEN_LOW_PASS,
        val outgoingHighPass: Double = OFF_HIGH_PASS,
        val incomingHighPass: Double = OFF_HIGH_PASS,
    )

    private val openFilters = FilterCutoffs()

    internal fun filterCutoffs(plan: AutoMixPlan?, progress: Float): FilterCutoffs {
        val fraction = progress.toDouble().coerceIn(0.0, 1.0)
        return when (plan?.style) {
            AutoMixStyle.DJ_FILTER -> {
                val sweep = plan.filterSweep.coerceIn(0.0, 1.0)
                if (sweep == 0.0) return openFilters
                val floor = glide(OPEN_LOW_PASS, 300.0, sweep)
                val entry = glide(OPEN_LOW_PASS, 7_000.0, sweep)
                val relax = (1.0 - fraction / 0.6).coerceIn(0.0, 1.0)
                FilterCutoffs(
                    outgoingLowPass = glide(OPEN_LOW_PASS, floor, fraction.pow(0.75)),
                    incomingHighPass = glide(OFF_HIGH_PASS, entry, sweep * relax),
                )
            }
            AutoMixStyle.DJ_BLEND -> {
                val clash = plan.vocalOverlap.coerceIn(0.0, 1.0)
                if (plan.bassSwap) return bassHandover(plan.bassSwapFraction, fraction, clash)
                if (clash == 0.0) return openFilters
                val floor = glide(OPEN_LOW_PASS, 1_600.0, clash)
                val relax = (1.0 - fraction / 0.45).coerceIn(0.0, 1.0)
                FilterCutoffs(
                    outgoingLowPass = glide(OPEN_LOW_PASS, floor, fraction.pow(0.75)),
                    incomingHighPass = glide(OFF_HIGH_PASS, 700.0, clash * relax),
                )
            }
            else -> openFilters
        }
    }

    private fun bassHandover(swapFraction: Double, fraction: Double, clash: Double): FilterCutoffs {
        val swapAt = swapFraction.coerceIn(0.05, 0.95)
        val handover = ((fraction - swapAt) / 0.20 + 0.5).coerceIn(0.0, 1.0)
        val entry = glide(520.0, 950.0, clash)
        val entryHighPass = glide(OFF_HIGH_PASS, entry, 1.0 - fraction / 0.45)
        val exitStart = glide(0.30, 0.12, clash)
        val exitProgress = (fraction - exitStart) / (1.0 - exitStart)
        return FilterCutoffs(
            outgoingLowPass = glide(OPEN_LOW_PASS, glide(2_200.0, 1_100.0, clash), exitProgress),
            outgoingHighPass = glide(OFF_HIGH_PASS, 200.0, handover),
            incomingHighPass = maxOf(entryHighPass, glide(OFF_HIGH_PASS, 200.0, 1.0 - handover)),
        )
    }

    private fun glide(from: Double, to: Double, fraction: Double): Double =
        from * (to / from).pow(fraction.coerceIn(0.0, 1.0))

    fun resolveTargetIndex(
        repeatOne: Boolean,
        currentIndex: Int,
        nextIndex: Int,
        itemCount: Int,
        unsetIndex: Int = -1,
    ): Int? {
        if (itemCount <= 0 || currentIndex !in 0 until itemCount) return null
        val target = if (repeatOne) currentIndex else nextIndex
        if (target == unsetIndex || target !in 0 until itemCount) return null
        if (!repeatOne && target == currentIndex) return null
        return target
    }

    fun effectiveDurationMs(
        requestedMs: Long,
        trackDurationMs: Long,
        endGuardMs: Long,
        minDurationMs: Long,
        unsetTime: Long = -1L,
    ): Long? {
        if (trackDurationMs == unsetTime || trackDurationMs <= 0L) return null
        val maxDuration = trackDurationMs - endGuardMs
        if (maxDuration < minDurationMs) return null
        return requestedMs.coerceIn(minDurationMs, maxDuration)
    }

    data class ReadinessSnapshot(
        val isReady: Boolean,
        val isIdle: Boolean,
        val isEnded: Boolean,
        val hasError: Boolean,
        val bufferedEnough: Boolean,
    )

    fun isReadyForFadeStart(snapshot: ReadinessSnapshot): Boolean =
        !snapshot.hasError && !snapshot.isEnded && snapshot.isReady && snapshot.bufferedEnough

    fun mustAbortReadiness(snapshot: ReadinessSnapshot): Boolean = snapshot.hasError || snapshot.isEnded

    data class AudioAdvancementSnapshot(
        val isReady: Boolean,
        val isPlaying: Boolean,
        val hasError: Boolean,
        val positionMs: Long,
        val previousPositionMs: Long,
    )

    fun hasAudioAdvanced(snapshot: AudioAdvancementSnapshot): Boolean =
        !snapshot.hasError &&
            snapshot.isReady &&
            snapshot.isPlaying &&
            snapshot.positionMs > snapshot.previousPositionMs

    data class PromotionSnapshot(
        val generationMatches: Boolean,
        val targetIndex: Int,
        val hasError: Boolean,
        val isIdle: Boolean,
        val isEnded: Boolean,
        val unsetIndex: Int = -1,
    )

    fun mayPromote(snapshot: PromotionSnapshot): Boolean =
        snapshot.generationMatches &&
            snapshot.targetIndex != snapshot.unsetIndex &&
            !snapshot.hasError &&
            !snapshot.isIdle &&
            !snapshot.isEnded
}
