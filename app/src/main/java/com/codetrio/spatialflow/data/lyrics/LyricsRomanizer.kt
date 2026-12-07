package com.codetrio.spatialflow.data.lyrics

object LyricsRomanizer {
    private val kana = arrayOf("a", "a", "i", "i", "u", "u", "e", "e", "o", "o", "ka", "ga", "ki", "gi", "ku", "gu", "ke", "ge", "ko", "go", "sa", "za", "shi", "ji", "su", "zu", "se", "ze", "so", "zo", "ta", "da", "chi", "ji", "", "tsu", "zu", "te", "de", "to", "do", "na", "ni", "nu", "ne", "no", "ha", "ba", "pa", "hi", "bi", "pi", "fu", "bu", "pu", "he", "be", "pe", "ho", "bo", "po", "ma", "mi", "mu", "me", "mo", "ya", "ya", "yu", "yu", "yo", "yo", "ra", "ri", "ru", "re", "ro", "wa", "wa", "wi", "we", "o", "n", "vu", "ka", "ke")
    private val initials = arrayOf("g", "kk", "n", "d", "tt", "r", "m", "b", "pp", "s", "ss", "", "j", "jj", "ch", "k", "t", "p", "h")
    private val vowels = arrayOf("a", "ae", "ya", "yae", "eo", "e", "yeo", "ye", "o", "wa", "wae", "oe", "yo", "u", "wo", "we", "wi", "yu", "eu", "ui", "i")
    private val finals = arrayOf("", "k", "k", "ks", "n", "nj", "nh", "t", "l", "lk", "lm", "lb", "ls", "lt", "lp", "lh", "m", "p", "ps", "t", "t", "ng", "t", "t", "k", "t", "p", "h")
    private fun hiragana(character: Char): Char = if (character in '\u30A1'..'\u30F6') character - 0x60 else character

    @JvmStatic fun romanize(text: String): String = romanize(text, LyricsQolState(romanizationEnabled = true))

    fun romanize(text: String, state: LyricsQolState): String = romanizeWith(text, state, ::transliterate)

    internal fun romanizeWith(text: String, state: LyricsQolState, convert: (String) -> String): String {
        if (!state.romanizationEnabled) return text
        val converted = romanizeKanaHangul(text, state)
        return buildString(converted.length) {
            var start = 0
            while (start < converted.length) {
                val script = Character.UnicodeScript.of(converted.codePointAt(start))
                var end = start + Character.charCount(converted.codePointAt(start))
                while (end < converted.length) {
                    val next = converted.codePointAt(end)
                    val nextScript = Character.UnicodeScript.of(next)
                    if (nextScript != script && nextScript != Character.UnicodeScript.INHERITED) break
                    end += Character.charCount(next)
                }
                val enabled = when (script) {
                    Character.UnicodeScript.HIRAGANA, Character.UnicodeScript.KATAKANA -> state.romanizeJapanese
                    Character.UnicodeScript.HANGUL -> state.romanizeKorean
                    Character.UnicodeScript.HAN -> state.romanizeChinese
                    Character.UnicodeScript.DEVANAGARI -> state.romanizeHindi
                    Character.UnicodeScript.LATIN, Character.UnicodeScript.COMMON,
                    Character.UnicodeScript.INHERITED, Character.UnicodeScript.UNKNOWN -> false
                    else -> state.romanizeOther
                }
                val run = converted.substring(start, end)
                append(if (enabled) convert(run) else run)
                start = end
            }
        }
    }

    private val transliterator by lazy {
        if (android.os.Build.VERSION.SDK_INT >= 29) runCatching { android.icu.text.Transliterator.getInstance("Any-Latin; Latin-ASCII") }.getOrNull() else null
    }
    private fun transliterate(text: String): String = if (android.os.Build.VERSION.SDK_INT >= 29) {
        synchronized(this) { transliterator?.transliterate(text) ?: text }
    } else text

    private fun romanizeKanaHangul(text: String, state: LyricsQolState): String = buildString(text.length * 2) {
        var index = 0
        var doubleNext = false
        while (index < text.length) {
            val character = hiragana(text[index])
            when {
                state.romanizeKorean && character in '\uAC00'..'\uD7A3' -> {
                    val syllable = character.code - 0xAC00
                    append(initials[syllable / 588]).append(vowels[syllable % 588 / 28]).append(finals[syllable % 28])
                }
                state.romanizeJapanese && character == 'っ' -> doubleNext = true
                state.romanizeJapanese && character == 'ー' -> lastOrNull { it in "aeiou" }?.let { append(it) }
                state.romanizeJapanese && character in '\u3041'..'\u3096' -> {
                    var sound = kana.getOrNull(character.code - 0x3041).orEmpty()
                    val next = text.getOrNull(index + 1)?.let(::hiragana)
                    if (sound.endsWith('i') && next != null && next in "ゃゅょ") {
                        val ending = when (next) { 'ゃ' -> "a"; 'ゅ' -> "u"; else -> "o" }
                        sound = when (sound) { "shi" -> "sh"; "chi" -> "ch"; "ji" -> "j"; else -> sound.dropLast(1) + "y" } + ending
                        index++
                    } else if (next != null && next in "ぁぃぅぇぉ" && character in "ふゔてでしじち") {
                        sound = when (character) { 'ふ' -> "f"; 'ゔ' -> "v"; 'て' -> "t"; 'で' -> "d"; 'し' -> "sh"; 'じ' -> "j"; else -> "ch" } + kana[next.code - 0x3041]
                        index++
                    }
                    if (doubleNext && sound.isNotEmpty() && sound.first() !in "aeioun") append(if (sound.startsWith("ch")) 't' else sound.first())
                    doubleNext = false
                    append(sound)
                }
                else -> { append(text[index]); doubleNext = false }
            }
            index++
        }
    }

    @JvmStatic @JvmOverloads fun romanizeLines(lines: List<LyricLine>, enabled: Boolean = true): List<LyricLine> =
        romanizeLines(lines, LyricsQolState(romanizationEnabled = enabled))

    fun romanizeLines(lines: List<LyricLine>, state: LyricsQolState): List<LyricLine> = if (!state.romanizationEnabled) lines else lines.map { line ->
        val converted = romanize(line.content, state)
        line.copy(romanizedContent = converted.takeIf { it != line.content }, backgroundVocals = romanizeLines(line.backgroundVocals, state))
    }
}
