package com.codetrio.spatialflow.data.lyrics

import org.junit.Assert.*
import org.junit.Test

class LyricsRomanizerTest {
    @Test fun hiraganaAndKatakanaMatch() {
        assertEquals("konnichiha", LyricsRomanizer.romanize("こんにちは"))
        assertEquals("katakana", LyricsRomanizer.romanize("カタカナ"))
        assertEquals("konnichiha", LyricsRomanizer.romanize("コンニチハ"))
    }

    @Test fun digraphsGeminationLongVowelsAndRubyFurigana() {
        assertEquals("kyatto", LyricsRomanizer.romanize("キャット"))
        assertEquals("gakkou", LyricsRomanizer.romanize("がっこう"))
        assertEquals("koohii", LyricsRomanizer.romanize("コーヒー"))
        assertEquals("faito", LyricsRomanizer.romanize("ファイト"))
        assertEquals("sonna", LyricsRomanizer.romanize("ｿﾝﾅ"))
        assertEquals("kabukeba", LyricsRomanizer.romanize("傾(かぶ)けば"))
    }

    @Test fun spicyLyricsContextualKoreanPhonetics() {
        assertEquals("hangeul", LyricsRomanizer.romanize("한글"))
        assertEquals("annyeonghaseyo", LyricsRomanizer.romanize("안녕하세요"))
        assertEquals("saranghae", LyricsRomanizer.romanize("사랑해"))
        assertEquals("joa", LyricsRomanizer.romanize("좋아"))
        assertEquals("jota", LyricsRomanizer.romanize("좋다"))
        assertEquals("silla", LyricsRomanizer.romanize("신라"))
        assertEquals("gachi", LyricsRomanizer.romanize("같이"))
        assertEquals("guji", LyricsRomanizer.romanize("굳이"))
        assertEquals("meongneun", LyricsRomanizer.romanize("먹는"))
        assertEquals("eopseo", LyricsRomanizer.romanize("없어"))
        assertEquals("A hangeul! 123", LyricsRomanizer.romanize("A 한글! 123"))
        assertEquals("hit", LyricsRomanizer.romanize("힣"))
    }

    @Test fun cyrillicUkrainianAndGreekRomanization() {
        assertEquals("Privet mir", LyricsRomanizer.romanize("Привет мир"))
        assertEquals("Pryvit svit", LyricsRomanizer.romanize("Привіт світ"))
        assertEquals("Kalimera", LyricsRomanizer.romanize("Καλημέρα"))
    }

    @Test fun duplicateSuppressionSkipsLatinLinesAndPreservesSyllableTimings() {
        val latin = LyricLine(0, "Hello world")
        val koreanSplit = LyricLine(
            startTimeMs = 1000,
            content = "같이 먹는",
            isWordByWord = true,
            words = listOf(
                LyricWord("같", 1000, 300, 0..0),
                LyricWord("이 ", 1300, 300, 1..2),
                LyricWord("먹", 1600, 300, 3..3),
                LyricWord("는", 1900, 300, 4..4)
            )
        )
        val out = LyricsRomanizer.romanizeLines(listOf(latin, koreanSplit))
        assertNull("Latin line should not show redundant romanized row", out[0].romanizedContent)
        assertEquals("gachi meongneun", out[1].romanizedContent)
        assertEquals(listOf("ga", "chi", "meong", "neun"), out[1].romanizedWords.map { it.text })
        assertEquals(listOf(1000L, 1300L, 1600L, 1900L), out[1].romanizedWords.map { it.absoluteStartTimeMs })
        // Verify each romanized word's charRange indexes cleanly into romanizedContent
        val text = out[1].romanizedContent!!
        out[1].romanizedWords.forEach { w ->
            assertEquals(w.text, text.substring(w.charRange))
        }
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
