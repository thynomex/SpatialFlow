package com.codetrio.spatialflow.service.dsp

enum class DspPreset(val displayName: String, private val gains: FloatArray, private val preamp: Float = 0f) {
    FLAT("Flat", floatArrayOf(0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f)),
    BASS_BOOST("Bass Boost", floatArrayOf(6f, 8f, 4f, 1f, 0f, 0f, 0f, 0f, 0f, 0f), -3f),
    VOCAL_CLARITY("Vocal Clarity", floatArrayOf(-2f, -2f, -1f, 0f, 2f, 4f, 3f, 1f, 0f, 0f), -2f),
    AUDIOPHILE("Audiophile", floatArrayOf(1f, 1f, 0f, -1f, 0f, 1f, 1f, 0f, 1f, 1f), -1f),
    ROCK("Rock", floatArrayOf(4f, 3f, 2f, -1f, -2f, 1f, 3f, 4f, 3f, 2f), -3f),
    ELECTRONIC("Electronic", floatArrayOf(5f, 4f, 2f, 0f, -2f, 0f, 2f, 3f, 4f, 3f), -3f),
    ACOUSTIC("Acoustic", floatArrayOf(1f, 1f, 2f, 2f, 1f, 2f, 3f, 2f, 1f, 1f), -2f),
    LATE_NIGHT("Late Night", floatArrayOf(-4f, -3f, -1f, 1f, 3f, 3f, 2f, 0f, -2f, -3f), -3f);

    private val bands = DspBands(gains)

    fun applyTo(config: DspConfig): DspConfig = config.copy(eqEnabled = true, bands = bands, preampDb = preamp)
    fun matches(config: DspConfig): Boolean = config.eqEnabled && config.bands == bands && config.preampDb == preamp
}
