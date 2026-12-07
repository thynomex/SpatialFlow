package com.codetrio.spatialflow.service.dsp

import kotlin.math.abs

internal fun finiteRange(value: Float, minimum: Float, maximum: Float, fallback: Float): Float =
    if (value.isFinite()) value.coerceIn(minimum, maximum) else fallback

class DspBands(gains: FloatArray = FloatArray(COUNT), quality: FloatArray = FloatArray(COUNT) { 0.707f }) {
    private val gains = FloatArray(COUNT) { finiteRange(gains.getOrElse(it) { 0f }, -12f, 12f, 0f) }
    private val quality = FloatArray(COUNT) { finiteRange(quality.getOrElse(it) { 0.707f }, 0.1f, 10f, 0.707f) }

    fun gainDb(index: Int): Float = gains[index]
    fun q(index: Int): Float = quality[index]
    fun withGain(index: Int, gainDb: Float): DspBands = DspBands(gains.copyOf().apply { this[index] = gainDb }, quality)
    fun withQ(index: Int, q: Float): DspBands = DspBands(gains, quality.copyOf().apply { this[index] = q })
    internal fun hasGain(): Boolean = gains.any { abs(it) > SILENCE_DB }
    override fun equals(other: Any?): Boolean = other is DspBands && gains.contentEquals(other.gains) && quality.contentEquals(other.quality)
    override fun hashCode(): Int = 31 * gains.contentHashCode() + quality.contentHashCode()

    companion object {
        const val COUNT = 10
        const val SILENCE_DB = 0.05f
        val FREQUENCIES_HZ: List<Float> = java.util.Collections.unmodifiableList(listOf(31f, 62f, 125f, 250f, 500f, 1000f, 2000f, 4000f, 8000f, 16000f))
    }
}

data class BinauralParameters(
    val enabled: Boolean = false,
    val strength: Float = 0.5f,
    val roomSize: Float = 0.3f,
    val crossfeedEnabled: Boolean = true
) {
    internal fun sanitized() = copy(strength = finiteRange(strength, 0f, 1f, 0.5f), roomSize = finiteRange(roomSize, 0f, 1f, 0.3f))
}

data class Realtime8DParameters(
    val enabled: Boolean = false,
    val speedHz: Float = 0.14f,
    val depth: Float = 0.75f,
    val reverbWet: Float = 0.15f
) {
    internal fun sanitized() = copy(
        speedHz = finiteRange(speedHz, 0.05f, 0.5f, 0.14f),
        depth = finiteRange(depth, 0f, 1f, 0.75f),
        reverbWet = finiteRange(reverbWet, 0f, 0.6f, 0.15f)
    )
}

data class DspConfig(
    val eqEnabled: Boolean = false,
    val preampDb: Float = 0f,
    val bands: DspBands = DspBands(),
    val binaural: BinauralParameters = BinauralParameters(),
    val realtime8D: Realtime8DParameters = Realtime8DParameters(),
    val reverb: ReverbParameters = ReverbParameters()
) {
    val processingRequested: Boolean
        get() = (eqEnabled && (abs(preampDb) > DspBands.SILENCE_DB || bands.hasGain())) || binaural.enabled || realtime8D.enabled || reverb.active

    fun sanitized(): DspConfig = copy(
        preampDb = finiteRange(preampDb, -12f, 12f, 0f),
        binaural = binaural.sanitized(),
        realtime8D = realtime8D.sanitized(),
        reverb = reverb.sanitized()
    )
}

internal object DspMath {
    fun clean(value: Float): Float = if (!value.isFinite() || abs(value) < 1e-20f) 0f else value

    fun softClip(value: Float): Float {
        val bounded = if (value.isNaN()) 0f else value.coerceIn(-3f, 3f)
        val squared = bounded * bounded
        return (bounded * (27f + squared) / (27f + 9f * squared)).coerceIn(-1f, 1f)
    }
}
