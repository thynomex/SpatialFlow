package com.lumen.audio.service.sponsorblock

import com.lumen.audio.data.innertube.ResolvedStream
import com.lumen.audio.data.innertube.StreamData
import org.junit.Assert.*
import org.junit.Test

class SponsorBlockEngineTest {
    private val engine = SponsorBlockEngine().apply { reset("video") }
    private val intro = SponsorSegment(0, 18_000, SponsorCategory.INTRO, "intro")
    private val sponsor = SponsorSegment(40_000, 47_000, SponsorCategory.SPONSOR, "sponsor")
    private val outro = SponsorSegment(90_000, 99_000, SponsorCategory.OUTRO, "outro")
    private val duration = 100_000L

    @Test fun lateIntroSkipsImmediatelyAndRepeatedCallbacksCannotSkipAgain() {
        assertNull(engine.evaluate(750, duration))
        engine.setSegments(listOf(intro))
        val action = engine.evaluate(750, duration) as SponsorBlockAction.SkipTo
        assertEquals(18_000L, action.targetMs)
        assertSame(intro, action.segment)
        repeat(100) { assertNull(engine.evaluate(750, duration)) }
        assertNull(engine.evaluate(action.targetMs, duration))
    }

    @Test fun prefetchedIntroAtZeroAndMidTrackSegmentHaveIndependentDispositions() {
        engine.setSegments(listOf(intro, sponsor))
        assertEquals(18_000L, (engine.evaluate(0, duration) as SponsorBlockAction.SkipTo).targetMs)
        assertNull(engine.evaluate(39_999, duration))
        assertEquals(47_000L, (engine.evaluate(40_000, duration) as SponsorBlockAction.SkipTo).targetMs)
        assertNull(engine.evaluate(47_000, duration))
        assertNull(engine.evaluate(5_000, duration))
    }

    @Test fun outroWithinOneSecondCompletesOnceAndUnknownDurationUsesOrdinarySeek() {
        engine.setSegments(listOf(outro))
        assertSame(SponsorBlockAction.SkipToNext, engine.evaluate(90_100, duration))
        assertNull(engine.evaluate(90_100, duration))
        for (length in listOf(-1L, 0L, 100_001L)) {
            engine.reset("video")
            engine.setSegments(listOf(outro))
            assertEquals(99_000L, (engine.evaluate(90_100, length) as SponsorBlockAction.SkipTo).targetMs)
        }
    }

    @Test fun undoAtOriginalPositionAndManualSeekBackDoNotBounce() {
        engine.setSegments(listOf(intro, sponsor))
        val original = 3_210L
        assertTrue(engine.evaluate(original, duration) is SponsorBlockAction.SkipTo)
        engine.suppressAt(original)
        assertNull(engine.evaluate(original, duration))
        assertNull(engine.evaluate(17_999, duration))
        assertNull(engine.evaluate(58_000, duration))
        engine.suppressAt(43_000)
        assertNull(engine.evaluate(43_250, duration))
        assertNull(engine.evaluate(40_000, duration))
    }

    @Test fun seekBeforeFetchAndCategoryChangesPreserveTheListenersChoice() {
        engine.suppressAt(42_000)
        engine.setSegments(listOf(intro, sponsor))
        assertNull(engine.evaluate(42_250, duration))
        assertTrue(engine.evaluate(100, duration) is SponsorBlockAction.SkipTo)
        engine.setSegments(emptyList())
        engine.setSegments(listOf(intro.copy(endMs = 20_000), sponsor.copy(startMs = 41_000)))
        assertNull(engine.evaluate(100, duration))
        assertNull(engine.evaluate(44_000, duration))
    }

    @Test fun stopAndNewPlaybackOfSameIdClearSuppressionAndOldSegments() {
        engine.setSegments(listOf(intro))
        engine.suppressAt(0)
        engine.reset()
        engine.setSegments(listOf(intro))
        assertNull(engine.videoId)
        assertTrue(engine.segments.isEmpty())
        assertNull(engine.evaluate(0, duration))
        engine.reset("video")
        engine.setSegments(listOf(intro))
        assertTrue(engine.evaluate(0, duration) is SponsorBlockAction.SkipTo)
        engine.reset("other")
        assertNull(engine.evaluate(0, duration))
    }

    @Test fun repeatRearmsIntroAndOutroAndExpiresThePreviousPlaybacksUndo() {
        engine.setSegments(listOf(intro, outro))
        val originalPlayback = engine.playbackNumber
        engine.suppressAt(0)
        assertSame(SponsorBlockAction.SkipToNext, engine.evaluate(outro.startMs, duration))
        assertTrue(engine.restartForRepeat(duration))
        assertNotEquals(originalPlayback, engine.playbackNumber)
        assertTrue(engine.evaluate(0, duration) is SponsorBlockAction.SkipTo)
        assertSame(SponsorBlockAction.SkipToNext, engine.evaluate(outro.startMs, duration))
    }

    @Test fun wholeTrackSubmissionCannotContinuouslyRestartRepeatOne() {
        engine.setSegments(listOf(intro.copy(endMs = duration)))
        assertSame(SponsorBlockAction.SkipToNext, engine.evaluate(0, duration))
        assertFalse(engine.restartForRepeat(duration))
        assertNull(engine.evaluate(0, duration))
    }

    @Test fun gatingRequiresActualYoutubeResolutionHttpTransportAndOnlinePreference() {
        val url = "https://media.example/audio"
        val youtube = ResolvedStream.from("id", StreamData(url, "audio/webm", 128_000, null, null))
        assertEquals("id", sponsorBlockVideoId(true, false, youtube.youtubeVideoId, "https", null))
        assertNull(sponsorBlockVideoId(true, false, ResolvedStream(url).youtubeVideoId, "https", null))
        for (provider in listOf("Tidal", "Qobuz", "Deezer", "JioSaavn")) {
            assertNull(sponsorBlockVideoId(true, false, "id", "https", provider))
        }
        for (scheme in listOf(null, "file", "content", "innertube", "deezer")) {
            assertNull(sponsorBlockVideoId(true, false, "id", scheme, null))
        }
        assertNull(sponsorBlockVideoId(false, false, "id", "https", null))
        assertNull(sponsorBlockVideoId(true, true, "id", "https", null))
        assertNull(sponsorBlockVideoId(true, false, " ", "http", null))
    }

    @Test fun markerFractionsRespectActualDurationAndClearOnReset() {
        try {
            SponsorBlockUiState.publish(listOf(intro, sponsor, outro), 45_000L)
            assertEquals(listOf(
                SponsorSegmentFraction(0f, 0.4f, SponsorCategory.INTRO),
                SponsorSegmentFraction(40_000f / 45_000f, 1f, SponsorCategory.SPONSOR)
            ), SponsorBlockUiState.segments.value)
            SponsorBlockUiState.publish(listOf(intro), -1L)
            assertTrue(SponsorBlockUiState.segments.value.isEmpty())
        } finally {
            SponsorBlockUiState.publish(emptyList(), 0L)
        }
    }
}
