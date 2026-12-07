package com.codetrio.spatialflow.data.lyrics

import android.content.Context
import android.content.SharedPreferences
import androidx.compose.runtime.*

enum class RomanizationDisplayMode(val prefValue: String, val label: String) {
    UNDER_LINE("underLine", "Under each line"),
    REPLACE("replace", "Replace the line");

    companion object {
        fun fromPreference(value: String?): RomanizationDisplayMode =
            entries.firstOrNull { it.prefValue == value || it.name == value } ?: UNDER_LINE
    }
}

data class LyricsQolState(
    val romanizationEnabled: Boolean = false,
    val romanizeJapanese: Boolean = true,
    val romanizeKorean: Boolean = true,
    val romanizeChinese: Boolean = true,
    val romanizeHindi: Boolean = true,
    val romanizeOther: Boolean = true,
    val lyricsBlurEnabled: Boolean = true,
    val lyricsFilmGrainEnabled: Boolean = true,
    val offlineLyrics: Boolean = true,
    val romanizationDisplay: RomanizationDisplayMode = RomanizationDisplayMode.UNDER_LINE,
    val visualStyle: SpicyVisualStyle = SpicyVisualStyle.BLOOM,
    val fadePreviousLines: Boolean = false
)

object LyricsQolPreferences {
    const val FILE = "AppSettings"
    const val DISPLAY_KEY = "lyrics_romanization_display"
    const val VISUAL_STYLE_KEY = "lyrics_visual_style"
    const val FADE_PREVIOUS_KEY = "lyrics_fade_sung_lines"
    val keys = listOf(
        "lyrics_romanization_enabled",
        "lyrics_romanize_japanese",
        "lyrics_romanize_korean",
        "lyrics_romanize_chinese",
        "lyrics_romanize_hindi",
        "lyrics_romanize_other",
        "lyrics_blur_enabled",
        "lyrics_film_grain_enabled",
        "offline_lyrics"
    )

    fun load(preferences: SharedPreferences): LyricsQolState {
        fun flag(index: Int) = try {
            preferences.getBoolean(keys[index], index != 0)
        } catch (_: ClassCastException) {
            index != 0
        }
        val display = try {
            RomanizationDisplayMode.fromPreference(preferences.getString(DISPLAY_KEY, RomanizationDisplayMode.UNDER_LINE.prefValue))
        } catch (_: ClassCastException) {
            RomanizationDisplayMode.UNDER_LINE
        }
        val style = try {
            SpicyVisualStyle.fromPreference(preferences.getString(VISUAL_STYLE_KEY, SpicyVisualStyle.BLOOM.prefValue))
        } catch (_: ClassCastException) {
            SpicyVisualStyle.BLOOM
        }
        val fadePrev = try {
            preferences.getBoolean(FADE_PREVIOUS_KEY, false)
        } catch (_: ClassCastException) {
            false
        }
        return LyricsQolState(flag(0), flag(1), flag(2), flag(3), flag(4), flag(5), flag(6), flag(7), flag(8), display, style, fadePrev)
    }

    fun setRomanization(context: Context, enabled: Boolean) {
        context.getSharedPreferences(FILE, Context.MODE_PRIVATE).edit().putBoolean(keys[0], enabled).apply()
    }

    fun setRomanizationDisplay(context: Context, mode: RomanizationDisplayMode) {
        context.getSharedPreferences(FILE, Context.MODE_PRIVATE).edit().putString(DISPLAY_KEY, mode.prefValue).apply()
    }

    fun setVisualStyle(context: Context, style: SpicyVisualStyle) {
        context.getSharedPreferences(FILE, Context.MODE_PRIVATE).edit().putString(VISUAL_STYLE_KEY, style.prefValue).apply()
    }

    fun setFadePreviousLines(context: Context, enabled: Boolean) {
        context.getSharedPreferences(FILE, Context.MODE_PRIVATE).edit().putBoolean(FADE_PREVIOUS_KEY, enabled).apply()
    }
}

@Composable
fun rememberLyricsQolState(context: Context): LyricsQolState {
    val preferences = remember(context) {
        context.applicationContext.getSharedPreferences(LyricsQolPreferences.FILE, Context.MODE_PRIVATE)
    }
    var state by remember(preferences) { mutableStateOf(LyricsQolPreferences.load(preferences)) }
    DisposableEffect(preferences) {
        val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
            if (key == null || key in LyricsQolPreferences.keys ||
                key == LyricsQolPreferences.DISPLAY_KEY ||
                key == LyricsQolPreferences.VISUAL_STYLE_KEY ||
                key == LyricsQolPreferences.FADE_PREVIOUS_KEY
            ) {
                state = LyricsQolPreferences.load(preferences)
            }
        }
        preferences.registerOnSharedPreferenceChangeListener(listener)
        state = LyricsQolPreferences.load(preferences)
        onDispose { preferences.unregisterOnSharedPreferenceChangeListener(listener) }
    }
    return state
}
