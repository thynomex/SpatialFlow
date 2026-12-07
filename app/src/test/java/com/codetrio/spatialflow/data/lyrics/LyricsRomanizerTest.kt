package com.codetrio.spatialflow.data.lyrics

import org.junit.Assert.*
import org.junit.Test

class LyricsRomanizerTest {
    @Test fun hiraganaAndKatakanaMatch() {
        assertEquals("konnichiha", LyricsRomanizer.romanize("こんにちは"))
        assertEquals("katakana", LyricsRomanizer.romanize("カタカナ"))
        assertEquals("konnichiha", LyricsRomanizer.romanize("コンニチハ"))
    }
    @Test fun digraphsGeminationAndLongVowels() {
        assertEquals("kyatto", LyricsRomanizer.romanize("キャット"))
        assertEquals("gakkou", LyricsRomanizer.romanize("がっこう"))
        assertEquals("koohii", LyricsRomanizer.romanize("コーヒー"))
        assertEquals("faito", LyricsRomanizer.romanize("ファイト"))
    }
    @Test fun hangulDecompositionAndMixedText() {
        assertEquals("hangeul", LyricsRomanizer.romanize("한글"))
        assertEquals("annyeonghaseyo", LyricsRomanizer.romanize("안녕하세요"))
        assertEquals("A hangeul! 123", LyricsRomanizer.romanize("A 한글! 123"))
        assertEquals("힣".let { "hih" }, LyricsRomanizer.romanize("힣"))
    }
    @Test fun disabledConversionReturnsSameListAndBackingVocalsAreConverted() {
        val lines = listOf(LyricLine(0, "かな", backgroundVocals = listOf(LyricLine(0, "한글"))))
        assertSame(lines, LyricsRomanizer.romanizeLines(lines, false))
        val converted = LyricsRomanizer.romanizeLines(lines).single()
        assertEquals("kana", converted.romanizedContent)
        assertEquals("hangeul", converted.backgroundVocals.single().romanizedContent)
    }
    @Test(timeout = 5000) fun linearConversionThroughputForLargeLyrics() {
        val input = "ひらがなカタカナ한글 ".repeat(10000)
        val output = LyricsRomanizer.romanize(input)
        assertEquals("hiraganakatakanahangeul ".repeat(10000), output)
    }
}

