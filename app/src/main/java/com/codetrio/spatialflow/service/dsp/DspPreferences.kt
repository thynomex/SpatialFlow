package com.codetrio.spatialflow.service.dsp

import android.content.SharedPreferences

object DspPreferences {
    const val PREFS_NAME = "AppSettings"
    const val PREFIX = "float_dsp_"

    fun isDspKey(key: String?): Boolean = key == null || key.startsWith(PREFIX)

    fun load(preferences: SharedPreferences): DspConfig {
        val gains = FloatArray(DspBands.COUNT) { preferences.safeFloat("gain_$it", 0f) }
        val quality = FloatArray(DspBands.COUNT) { preferences.safeFloat("q_$it", 0.707f) }
        return DspConfig(
            eqEnabled = preferences.safeBoolean("eq", false),
            preampDb = preferences.safeFloat("preamp", 0f),
            bands = DspBands(gains, quality),
            binaural = BinauralParameters(
                preferences.safeBoolean("binaural", false), preferences.safeFloat("strength", 0.5f),
                preferences.safeFloat("room", 0.3f), preferences.safeBoolean("crossfeed", true)
            ),
            realtime8D = Realtime8DParameters(
                preferences.safeBoolean("orbit", false), preferences.safeFloat("speed", 0.14f),
                preferences.safeFloat("depth", 0.75f), preferences.safeFloat("wet", 0.15f)
            )
        ).sanitized()
    }

    fun save(preferences: SharedPreferences, config: DspConfig) {
        val safe = config.sanitized()
        val editor = preferences.edit()
            .putBoolean(PREFIX + "eq", safe.eqEnabled).putFloat(PREFIX + "preamp", safe.preampDb)
            .putBoolean(PREFIX + "binaural", safe.binaural.enabled).putFloat(PREFIX + "strength", safe.binaural.strength)
            .putFloat(PREFIX + "room", safe.binaural.roomSize).putBoolean(PREFIX + "crossfeed", safe.binaural.crossfeedEnabled)
            .putBoolean(PREFIX + "orbit", safe.realtime8D.enabled).putFloat(PREFIX + "speed", safe.realtime8D.speedHz)
            .putFloat(PREFIX + "depth", safe.realtime8D.depth).putFloat(PREFIX + "wet", safe.realtime8D.reverbWet)
        for (band in 0 until DspBands.COUNT) {
            editor.putFloat(PREFIX + "gain_$band", safe.bands.gainDb(band))
            editor.putFloat(PREFIX + "q_$band", safe.bands.q(band))
        }
        editor.apply()
    }

    private fun SharedPreferences.safeFloat(key: String, fallback: Float): Float =
        try { getFloat(PREFIX + key, fallback) } catch (_: ClassCastException) { fallback }

    private fun SharedPreferences.safeBoolean(key: String, fallback: Boolean): Boolean =
        try { getBoolean(PREFIX + key, fallback) } catch (_: ClassCastException) { fallback }
}
