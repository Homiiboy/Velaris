package com.novarion.velaristv

import org.junit.Assert.*
import org.junit.Test
import com.novarion.velaristv.PlaybackSegmentPolicy.Kind
import com.novarion.velaristv.PlaybackSegmentPolicy.Segment

class PlaybackSegmentPolicyTest {
    private val duration = 1_800_000L

    @Test fun recognizesDistinctActionsAndRejectsBadMetadata() {
        val recap = PlaybackSegmentPolicy.fromTicks("Recap", 0, 100_000_000L)!!
        val intro = PlaybackSegmentPolicy.fromTicks("Intro", 100_000_000L, 400_000_000L)!!
        assertEquals(Kind.RECAP, recap.kind)
        assertEquals("Rückblick überspringen", recap.kind.label)
        assertEquals(10_000L, recap.endMs)
        assertEquals("Intro überspringen", intro.kind.label)
        assertEquals(setOf(Kind.RECAP), PlaybackSegmentPolicy.active(9_999, listOf(recap, intro)).keys)
        assertEquals(setOf(Kind.INTRO), PlaybackSegmentPolicy.active(10_000, listOf(recap, intro)).keys)
        assertTrue(PlaybackSegmentPolicy.active(40_000, listOf(recap, intro)).isEmpty())
        assertNull(PlaybackSegmentPolicy.fromTicks("Commercial", 0, 100_000_000))
        assertNull(PlaybackSegmentPolicy.fromTicks("Intro", -1, 100_000_000))
        assertNull(PlaybackSegmentPolicy.fromTicks("Intro", 100, 100))
        assertEquals(Kind.OUTRO, PlaybackSegmentPolicy.fromTicks("Credits", 0, 100_000_000)!!.kind)
    }

    @Test fun offersAtPreviewAndOutroEvenSeveralMinutesBeforeEnd() {
        val preview = Segment(Kind.PREVIEW, 1_560_000, 1_630_000)
        val outro = Segment(Kind.OUTRO, 1_700_000, duration)
        val segments = listOf(preview, outro)
        fun offer(pos: Long) = PlaybackSegmentPolicy.nextOffer(pos, duration, segments, true, false, true)
        assertFalse(offer(1_559_999).visible)
        assertTrue(offer(1_560_000).visible)
        assertNull(offer(1_560_000).countdownSeconds)
        assertFalse(offer(1_630_000).visible) // Do not cover intervening episode content.
        assertTrue(offer(1_700_000).visible)
        assertEquals(10, offer(duration - 10_000).countdownSeconds)
        assertFalse(offer(duration).visible)
    }

    @Test fun openingPreviewIsNotAnEndCueAndFallbackDoesNotRequireMetadata() {
        val teaser = Segment(Kind.PREVIEW, 0, 30_000)
        fun offer(pos: Long, durationMs: Long = duration) =
            PlaybackSegmentPolicy.nextOffer(pos, durationMs, listOf(teaser), true, false, true)
        assertFalse(offer(1_000).visible)
        assertFalse(offer(duration - 60_001).visible)
        assertTrue(offer(duration - 60_000).visible)
        assertNull(offer(duration - 60_000).countdownSeconds)
        assertFalse(offer(100_000, 120_000).visible)
        assertTrue(offer(108_000, 120_000).visible)
    }

    @Test fun respectsDismissalNoNextEpisodeAndAutoplayPreference() {
        val pos = duration - 5_000
        fun offer(next: Boolean, dismissed: Boolean, auto: Boolean) =
            PlaybackSegmentPolicy.nextOffer(pos, duration, emptyList(), next, dismissed, auto)
        assertFalse(offer(false, false, true).visible)
        assertFalse(offer(true, true, true).visible)
        assertTrue(offer(true, false, false).visible)
        assertNull(offer(true, false, false).countdownSeconds)
        assertEquals(5, offer(true, false, true).countdownSeconds)
        assertFalse(PlaybackSegmentPolicy.nextOffer(100, -1, emptyList(), true, false, true).visible)
    }

    @Test fun overlappingRecapAndIntroKeepSeparateActions() {
        val recap = Segment(Kind.RECAP, 0, 20_000)
        val intro = Segment(Kind.INTRO, 10_000, 40_000)
        val longerIntro = Segment(Kind.INTRO, 10_000, 50_000)
        val actions = PlaybackSegmentPolicy.active(15_000, listOf(recap, intro, longerIntro))
        assertEquals(setOf(Kind.RECAP, Kind.INTRO), actions.keys)
        assertEquals(longerIntro, actions[Kind.INTRO])
    }

    @Test fun rewindingIntoAnIntroIsNotSkippedAgain() {
        val intro = Segment(Kind.INTRO, 60_000, 90_000)
        val recap = Segment(Kind.RECAP, 0, 30_000)
        val gate = PlaybackSegmentPolicy.AutoSkipGate()
        gate.onPosition(listOf(intro))
        assertTrue("Normal playback skips", gate.allows(intro))
        gate.onPosition(emptyList())
        gate.onBackwardSeek()
        gate.onPosition(listOf(intro))
        assertFalse(gate.allows(intro))
        assertTrue(gate.allows(recap))
        gate.onPosition(listOf(intro))
        assertFalse("Stays exempt while inside", gate.allows(intro))
        gate.onPosition(emptyList())
        gate.onPosition(listOf(intro))
        assertTrue("Exemption ends after leaving", gate.allows(intro))
        gate.onBackwardSeek()
        gate.onPosition(listOf(intro))
        gate.reset()
        assertTrue("A new title starts without exemptions", gate.allows(intro))
    }
}
