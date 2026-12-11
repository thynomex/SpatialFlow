package com.lumen.audio.service

import android.content.Context
import android.content.SharedPreferences
import com.lumen.audio.util.DownloadFormat

class PlaybackQolPreferences(private val preferences: SharedPreferences) {
    constructor(context: Context) : this(context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE))
    private fun boolean(key: String, fallback: Boolean) = try { preferences.getBoolean(key, fallback) } catch (_: ClassCastException) { fallback }
    var skipSilenceEnabled: Boolean
        get() = boolean("skip_silence_enabled", false)
        set(value) { preferences.edit().putBoolean("skip_silence_enabled", value).apply() }
    var sponsorBlockEnabled: Boolean
        get() = boolean(KEY_SPONSOR_BLOCK_ENABLED, true)
        set(value) { preferences.edit().putBoolean(KEY_SPONSOR_BLOCK_ENABLED, value).apply() }
    var sponsorBlockCategories: Set<String>
        get() = try {
            preferences.getStringSet(KEY_SPONSOR_BLOCK_CATEGORIES, null)?.toSet() ?: DEFAULT_SPONSOR_CATEGORIES
        } catch (_: ClassCastException) { DEFAULT_SPONSOR_CATEGORIES }
        set(value) { preferences.edit().putStringSet(KEY_SPONSOR_BLOCK_CATEGORIES, value.toSet()).apply() }
    var sponsorBlockShowToast: Boolean
        get() = boolean(KEY_SPONSOR_BLOCK_SHOW_TOAST, true)
        set(value) { preferences.edit().putBoolean(KEY_SPONSOR_BLOCK_SHOW_TOAST, value).apply() }
    var autoplayEnabled: Boolean
        get() = boolean("autoplay_enabled", true)
        set(value) { preferences.edit().putBoolean("autoplay_enabled", value).apply() }
    var resumeOnConnect: Boolean
        get() = boolean("resume_on_connect", false)
        set(value) { preferences.edit().putBoolean("resume_on_connect", value).apply() }
    var offlineOnlyMode: Boolean
        get() = boolean("offline_only_mode", false)
        set(value) { preferences.edit().putBoolean("offline_only_mode", value).apply() }
    var autoDownloadFavorites: Boolean
        get() = boolean("auto_download_favorites", false)
        set(value) { preferences.edit().putBoolean("auto_download_favorites", value).apply() }
    var wifiOnlyDownload: Boolean
        get() = boolean("wifi_only_download", false)
        set(value) { preferences.edit().putBoolean("wifi_only_download", value).apply() }
    var forceOpus: Boolean
        get() = boolean("force_opus", false)
        set(value) { preferences.edit().putBoolean("force_opus", value).apply() }
    var hapticBatterySaver: Boolean
        get() = boolean("haptic_battery_saver", true)
        set(value) { preferences.edit().putBoolean("haptic_battery_saver", value).apply() }
    var hapticPauseBackground: Boolean
        get() = boolean("haptic_pause_background", true)
        set(value) { preferences.edit().putBoolean("haptic_pause_background", value).apply() }
    var hapticPunchBoost: Boolean
        get() = boolean("haptic_punch_boost", false)
        set(value) { preferences.edit().putBoolean("haptic_punch_boost", value).apply() }
    var downloadAudioQuality: String
        get() = try { preferences.getString("download_audio_quality", "High").takeIf { it in QUALITY } ?: "High" } catch (_: ClassCastException) { "High" }
        set(value) { preferences.edit().putString("download_audio_quality", value.takeIf { it in QUALITY } ?: "High").apply() }
    var downloadFormat: DownloadFormat
        get() = DownloadFormat.fromPreference(preferences.getString("download_audio_format", null))
        set(value) { preferences.edit().putString("download_audio_format", value.name).apply() }
    companion object {
        const val PREFS_NAME = "AppSettings"
        const val KEY_SPONSOR_BLOCK_ENABLED = "sponsorblock_enabled"
        const val KEY_SPONSOR_BLOCK_CATEGORIES = "sponsorblock_categories"
        const val KEY_SPONSOR_BLOCK_SHOW_TOAST = "sponsorblock_show_toast"
        private val DEFAULT_SPONSOR_CATEGORIES = setOf("music_offtopic")
        private val QUALITY = setOf("High", "Medium", "Low")
    }
}
