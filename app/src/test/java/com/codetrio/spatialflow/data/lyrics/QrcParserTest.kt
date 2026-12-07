package com.codetrio.spatialflow.data.lyrics

import org.junit.Assert.*
import org.junit.Test

class QrcParserTest {
    @Test fun parsesAbsoluteSyllableTimingAndRanges() {
        val line = QrcParser.parse("[1000,2000]Hello(1000,500) world(1500,1000)").single()
        assertEquals("Hello world", line.content)
        assertEquals(3000L, line.endTimeMs)
        assertEquals(listOf(1000L, 1500L), line.words.map { it.absoluteStartTimeMs })
        assertEquals(listOf(0..4, 6..10), line.words.map { it.charRange })
    }
    @Test fun detectsXmlWrapperAndFiltersCredits() {
        val raw = """<QrcInfos><Lyric_1 LyricContent="[0,1000]作词：Someone
[1000,2000]Song(1000,1000)"/></QrcInfos>"""
        assertTrue(QrcParser.isQrc(raw))
        assertEquals("Song", QrcParser.parse(raw).single().content)
        assertTrue(QrcParser.isMetadataOrCreditLine("Composer: Someone"))
        assertTrue(QrcParser.isMetadataOrCreditLine("[ar:Singer]"))
        assertFalse(QrcParser.isMetadataOrCreditLine("I sing a song"))
    }
    @Test fun insertsInterludesAfterLineEndsAndAtIntro() {
        val lines = QrcParser.parse("[6000,2000]A(6000,2000)\n[15000,1000]B(15000,1000)")
        assertEquals(listOf(0L, 8000L), lines.filter { it.isInterlude }.map { it.startTimeMs })
        assertEquals(listOf(6000L, 15000L), lines.filter { it.isInterlude }.map { it.endTimeMs })
    }
    @Test fun longHeldWordDoesNotCreateFalseInterlude() {
        val lines = QrcParser.parse("[0,10000]Held(0,10000)\n[11000,1000]Next(11000,1000)")
        assertFalse(lines.any { it.isInterlude })
    }
    @Test fun lrcDispatchesQrcAndRejectsInvalidNumbers() {
        assertTrue(LrcParser.parse("[1000,1000]Word(1000,1000)").single().isWordByWord)
        assertTrue(QrcParser.parse("[9999999999999999999999999,12]Broken").isEmpty())
    }
}

