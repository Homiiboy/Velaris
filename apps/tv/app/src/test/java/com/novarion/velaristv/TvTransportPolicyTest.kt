package com.novarion.velaristv

import org.junit.Assert.*
import org.junit.Test

class TvTransportPolicyTest {
    @Test fun timelineIsOneSecondAndJumpIsFifteenSeconds() {
        assertEquals(1_000L, TvTransportPolicy.TIMELINE_STEP_MS)
        assertEquals(15_000L, TvTransportPolicy.JUMP_STEP_MS)
    }

    @Test fun onlyActiveSeekableMediaCanBeScrubbed() {
        for (ready in listOf(false, true))
            for (seekable in listOf(false, true))
                for (command in listOf(false, true))
                    assertEquals(ready && seekable && command,
                        TvTransportPolicy.canSeek(ready, seekable, command))
    }

    @Test fun downFromPlaybackOpensTimelineWithoutInterceptingOtherControls() {
        val down = TvTransportPolicy.Direction.DOWN
        assertTrue(TvTransportPolicy.opensTimeline(down, false, false, false, false))
        assertTrue(TvTransportPolicy.opensTimeline(down, true, true, false, false))
        assertFalse(TvTransportPolicy.opensTimeline(down, true, false, false, false))
        assertFalse(TvTransportPolicy.opensTimeline(down, false, false, true, false))
    }

    @Test fun timelineNavigationDoesNotStealFocusFromAnActiveScrubOrLowerControls() {
        val down=TvTransportPolicy.Direction.DOWN
        assertFalse(TvTransportPolicy.opensTimeline(down,true,true,false,false,true))
        assertFalse(TvTransportPolicy.opensTimeline(down,true,false,false,false))
        assertTrue(TvTransportPolicy.opensTimeline(down,true,true,false,false))
    }

    @Test fun seekBufferRetainsFifteenSecondsAndResumesWithoutLongRebufferThreshold() {
        for(lowRam in listOf(false,true)) {
            val plan=TvTransportPolicy.buffering(lowRam)
            assertTrue(plan.backMs>=TvTransportPolicy.JUMP_STEP_MS)
            assertTrue(plan.minMs>=TvTransportPolicy.JUMP_STEP_MS)
            assertTrue(plan.maxMs>=plan.minMs)
            assertTrue(plan.rebufferMs<=1500)
        }
    }

    @Test fun leftCanReturnFromEpisodeActionsWithoutBreakingDismissNavigation() {
        val left = TvTransportPolicy.Direction.LEFT
        assertTrue(TvTransportPolicy.opensTimeline(left, false, false, true, false))
        assertFalse(TvTransportPolicy.opensTimeline(left, false, false, true, true))
        assertTrue(TvTransportPolicy.opensTimeline(left, true, false, true, false))
        assertFalse(TvTransportPolicy.opensTimeline(left, false, true, false, false))
        assertFalse(TvTransportPolicy.opensTimeline(TvTransportPolicy.Direction.OTHER,
            false, true, false, false))
    }
}
