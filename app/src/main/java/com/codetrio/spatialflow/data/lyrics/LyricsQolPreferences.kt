package com.codetrio.spatialflow.data.lyrics

import android.content.Context
import android.content.SharedPreferences
import androidx.compose.runtime.*

data class LyricsQolState(
    val romanizationEnabled: Boolean = false,
    val romanizeJapanese: Boolean = true,
    val romanizeKorean: Boolean = true,
    val romanizeChinese: Boolean = true,
    val romanizeHindi: Boolean = true,
    val romanizeOther: Boolean = true,
    val lyricsBlurEnabled: Boolean = true,
    val lyricsFilmGrainEnabled: Boolean = true,
    val offlineLyrics: Boolean = true
)

object LyricsQolPreferences {
    const val FILE = "AppSettings"
    val keys = listOf("lyrics_romanization_enabled", "lyrics_romanize_japanese", "lyrics_romanize_korean",
        "lyrics_romanize_chinese", "lyrics_romanize_hindi", "lyrics_romanize_other", "lyrics_blur_enabled",
        "lyrics_film_grain_enabled", "offline_lyrics")
    fun load(preferences: SharedPreferences): LyricsQolState {
        fun flag(index: Int) = try { preferences.getBoolean(keys[index], index != 0) } catch (_: ClassCastException) { index != 0 }
        return LyricsQolState(flag(0), flag(1), flag(2), flag(3), flag(4), flag(5), flag(6), flag(7), flag(8))
    }
    fun setRomanization(context: Context, enabled: Boolean) {
        context.getSharedPreferences(FILE, Context.MODE_PRIVATE).edit().putBoolean(keys[0], enabled).apply()
    }
}

@Composable
fun rememberLyricsQolState(context: Context): LyricsQolState {
    val preferences = remember(context) { context.applicationContext.getSharedPreferences(LyricsQolPreferences.FILE, Context.MODE_PRIVATE) }
    var state by remember(preferences) { mutableStateOf(LyricsQolPreferences.load(preferences)) }
    DisposableEffect(preferences) {
        val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
            if (key == null || key in LyricsQolPreferences.keys) state = LyricsQolPreferences.load(preferences)
        }
        preferences.registerOnSharedPreferenceChangeListener(listener)
        state = LyricsQolPreferences.load(preferences)
        onDispose { preferences.unregisterOnSharedPreferenceChangeListener(listener) }
    }
    return state
}
