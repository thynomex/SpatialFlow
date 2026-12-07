package com.codetrio.spatialflow.data.lyrics

import org.junit.Assert.*
import org.junit.Test

class KaraokeSweepTest {
    @Test fun layoutGeometryIsReadOnceAndSpacesBelongToThePreviousWord() {
        var glyphReads = 0
        val sweep = KaraokeSweep(listOf(word(0..1, 1_000).copy(durationMs = 500), word(3..4, 2_000)), 5, 0) { index ->
            glyphReads++
            glyph(index * 10f, index * 10f + 10f)
        }
        assertEquals(2, sweep.spans.size)
        assertEquals(30f, sweep.spans[0].width, 0f)
        assertEquals(20f, sweep.spans[1].width, 0f)
        val progress = sweep.progress
        repeat(120) { sweep.update(1_500f + it) }
        assertEquals(5, glyphReads)
        assertSame(progress, sweep.progress)
        assertEquals(1f, progress[0], 0f)
        assertEquals(0f, progress[1], 0f)
    }

    @Test fun wrappedWordSweepsAcrossVisualLinesInLogicalOrder() {
        val sweep = KaraokeSweep(listOf(word(0..3, 1_000)), 4, 0) { index ->
            val line = index / 2
            KaraokeSweep.Glyph((index % 2) * 10f, (index % 2) * 10f + 10f, line * 20f, line * 20f + 20f, line, false)
        }
        assertEquals(listOf(0, 1), sweep.spans.map { it.visualLine })
        assertEquals(listOf(0f, 20f), sweep.spans.map { it.distance })
        sweep.update(1_100f)
        val progress = sweep.progress.single()
        assertTrue(sweep.spans[0].front(progress) > 0)
        assertTrue(sweep.spans[1].front(progress) < 0)
        sweep.update(2_000f)
        assertEquals(1f, sweep.progress.single(), 0f)
    }

    @Test fun rtlAndMixedRunsKeepTheirPhysicalDirectionAndLogicalTiming() {
        val sweep = KaraokeSweep(listOf(word(0..3, 1_000)), 4, 0) { index ->
            if (index < 2) glyph(index * 10f, index * 10f + 10f)
            else glyph((5 - index) * 10f, (5 - index) * 10f + 10f, rtl = true)
        }
        assertEquals(2, sweep.spans.size)
        assertFalse(sweep.spans[0].rtl)
        assertTrue(sweep.spans[1].rtl)
        assertEquals(20f, sweep.spans[1].distance, 0f)
        sweep.update(1_500f)
        assertTrue(sweep.spans[1].front(sweep.progress[0]) > 0)
    }

    @Test fun bracketOffsetsAndBackwardSeeksDoNotRelightFutureWords() {
        val sweep = KaraokeSweep(listOf(word(0..2, 1_000), word(4..6, 2_000)), 3, 4) { index -> glyph(index * 10f, index * 10f + 10f) }
        assertEquals(1, sweep.spans.size)
        assertEquals(1, sweep.spans.single().word)
        sweep.update(3_000f)
        assertEquals(1f, sweep.progress[1], 0f)
        sweep.update(1_500f)
        assertEquals(0f, sweep.progress[1], 0f)
    }

    @Test fun emptyAndZeroWidthGlyphsAreHarmless() {
        val empty = KaraokeSweep(emptyList(), 10, 0) { error("No glyphs should be queried") }
        empty.update(1_000f)
        assertTrue(empty.spans.isEmpty())
        val zeroWidth = KaraokeSweep(listOf(word(0..1, 0)), 2, 0) { glyph(0f, 0f) }
        zeroWidth.update(0f)
        assertTrue(zeroWidth.spans.isEmpty())
    }

    private fun word(range: IntRange, start: Long) = LyricWord("word", start, 1_000, range)
    private fun glyph(left: Float, right: Float, rtl: Boolean = false) = KaraokeSweep.Glyph(left, right, 0f, 20f, 0, rtl)
}
