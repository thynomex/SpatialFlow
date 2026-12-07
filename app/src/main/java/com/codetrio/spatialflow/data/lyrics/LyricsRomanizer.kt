package com.codetrio.spatialflow.data.lyrics

object LyricsRomanizer {
    private val kana = arrayOf("a", "a", "i", "i", "u", "u", "e", "e", "o", "o", "ka", "ga", "ki", "gi", "ku", "gu", "ke", "ge", "ko", "go", "sa", "za", "shi", "ji", "su", "zu", "se", "ze", "so", "zo", "ta", "da", "chi", "ji", "", "tsu", "zu", "te", "de", "to", "do", "na", "ni", "nu", "ne", "no", "ha", "ba", "pa", "hi", "bi", "pi", "fu", "bu", "pu", "he", "be", "pe", "ho", "bo", "po", "ma", "mi", "mu", "me", "mo", "ya", "ya", "yu", "yu", "yo", "yo", "ra", "ri", "ru", "re", "ro", "wa", "wa", "wi", "we", "o", "n", "vu", "ka", "ke")
    private val initials = arrayOf("g", "kk", "n", "d", "tt", "r", "m", "b", "pp", "s", "ss", "", "j", "jj", "ch", "k", "t", "p", "h")
    private val vowels = arrayOf("a", "ae", "ya", "yae", "eo", "e", "yeo", "ye", "o", "wa", "wae", "oe", "yo", "u", "wo", "we", "wi", "yu", "eu", "ui", "i")
    private val finals = arrayOf("", "k", "k", "ks", "n", "nj", "nh", "t", "l", "lk", "lm", "lb", "ls", "lt", "lp", "lh", "m", "p", "ps", "t", "t", "ng", "t", "t", "k", "t", "p", "h")
    private fun hiragana(character: Char): Char = if (character in '\u30A1'..'\u30F6') character - 0x60 else character

    @JvmStatic fun romanize(text: String): String = buildString(text.length * 2) {
        var index = 0
        var doubleNext = false
        while (index < text.length) {
            val character = hiragana(text[index])
            when {
                character in '\uAC00'..'\uD7A3' -> {
                    val syllable = character.code - 0xAC00
                    append(initials[syllable / 588]).append(vowels[syllable % 588 / 28]).append(finals[syllable % 28])
                }
                character == 'っ' -> doubleNext = true
                character == 'ー' -> lastOrNull { it in "aeiou" }?.let { append(it) }
                character in '\u3041'..'\u3096' -> {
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

    @JvmStatic @JvmOverloads fun romanizeLines(lines: List<LyricLine>, enabled: Boolean = true): List<LyricLine> = if (!enabled) lines else lines.map { line ->
        val converted = romanize(line.content)
        line.copy(romanizedContent = converted.takeIf { it != line.content }, backgroundVocals = romanizeLines(line.backgroundVocals))
    }
}
