package com.novarion.velaristv

import org.junit.Assert.*
import org.junit.Test
import com.novarion.velaristv.TvPlaybackPositionGuard.Observation.*

class TvPlaybackRecoveryPolicyTest {
    private val policy = TvPlaybackRecoveryPolicy

    @Test fun resumeNeverAcceptsDefaultZeroWithoutNewerEvidence() {
        val saved = policy.ticks(300_000)
        assertEquals(saved,policy.resumeTicks(saved,100,TvPlaybackRecoveryPolicy.Resume(0,100),null,200))
        assertEquals(0L,policy.resumeTicks(saved,100,TvPlaybackRecoveryPolicy.Resume(0,150),null,200))
        assertEquals(0L,policy.resumeTicks(saved,100,TvPlaybackRecoveryPolicy.Resume(0,100,true),null,200))
        assertEquals(saved,policy.resumeTicks(saved,100,null,null,200))
        assertEquals(policy.ticks(400_000),policy.resumeTicks(saved,100,TvPlaybackRecoveryPolicy.Resume(policy.ticks(400_000),150),null,200))
    }

    @Test fun pendingProgressMustBeNewerAndNotExpired() {
        val saved = policy.ticks(60_000)
        val pending = TvPlaybackRecoveryPolicy.Checkpoint(policy.ticks(95_000),200)
        assertEquals(pending.ticks,policy.resumeTicks(saved,100,TvPlaybackRecoveryPolicy.Resume(saved,100),pending,250))
        assertEquals(saved,policy.resumeTicks(saved,100,TvPlaybackRecoveryPolicy.Resume(saved,220),pending,250))
        assertEquals(saved,policy.resumeTicks(saved,100,null,pending,201+policy.CHECKPOINT_TTL_MS))
        assertEquals(0L,policy.resumeTicks(saved,100,null,TvPlaybackRecoveryPolicy.Checkpoint(0,200),250))
    }

    @Test fun initialResumeMustBeConfirmedBeforeReporting() {
        val g = TvPlaybackPositionGuard()
        g.prepare("episode1",90_000,0)
        assertEquals(WAIT,g.observe(90_000,false,100))
        assertNull(g.confirmedMs)
        assertEquals(WAIT,g.observe(0,true,200))
        assertEquals(CORRECT,g.observe(0,true,2300))
        assertEquals(90_000L,g.retryMs)
        assertTrue(g.markCorrection(2400))
        assertFalse(g.markCorrection(2450))
        assertEquals(ACCEPT,g.observe(90_300,true,2700))
        assertEquals(90_300L,g.confirmedMs)
    }

    @Test fun forwardSeekResetDoesNotEraseLastPosition() {
        val g=TvPlaybackPositionGuard()
        g.prepare("episode1",120_000,0)
        assertEquals(ACCEPT,g.observe(120_000,true,100))
        val target=policy.jumpTarget(g.retryMs,1_000_000,true)
        g.seek(target,200)
        assertEquals(WAIT,g.observe(0,false,300))
        assertEquals(WAIT,g.observe(0,true,400))
        assertEquals(CORRECT,g.observe(0,true,2500))
        assertEquals(120_000L,g.confirmedMs)
        assertEquals(135_000L,g.retryMs)
        assertTrue(g.markCorrection(2600))
        assertEquals(ACCEPT,g.observe(135_100,true,2800))
        assertEquals(135_100L,g.confirmedMs)
    }

    @Test fun validKeyframeAdjustmentDoesNotRestartTheStream() {
        val g=TvPlaybackPositionGuard()
        g.prepare("episode",243_500,0)
        g.noteAdjustment(238_000)
        assertEquals(WAIT,g.observe(0,false,9_000))
        assertEquals(ACCEPT,g.observe(238_200,true,10_000))
        assertEquals(238_200L,g.confirmedMs)
        g.seek(253_200,10_100)
        // Nearby settled landing, even without SEEK_ADJUSTMENT.
        assertEquals(WAIT,g.observe(250_500,true,10_400))
        assertEquals(ACCEPT,g.observe(250_500,true,11_200))
        assertFalse(g.correctionAttempted)
    }

    @Test fun nativeBufferingDoesNotRequestAnotherStreamOrLoseConfirmedPosition() {
        val g=TvPlaybackPositionGuard()
        g.prepare("episode",600_000,0)
        assertEquals(WAIT,g.observe(0,false,30_000))
        assertEquals(WAIT,g.observe(0,false,90_000))
        assertEquals(ACCEPT,g.observe(600_200,true,90_100))
        g.seek(615_200,90_200)
        assertEquals(WAIT,g.observe(600_200,false,130_000))
        assertEquals(600_200L,g.confirmedMs)
        assertEquals(ACCEPT,g.observe(615_100,true,130_100))
    }

    @Test fun bufferingBreaksTheContinuousMismatchWindow() {
        val g=TvPlaybackPositionGuard()
        g.prepare("episode",600_000,0)
        assertEquals(WAIT,g.observe(0,true,500))
        assertEquals(WAIT,g.observe(0,false,20_000))
        assertEquals(WAIT,g.observe(0,true,30_000))
        assertEquals(ACCEPT,g.observe(600_100,true,30_200))
    }

    @Test fun adjustmentToZeroCannotEraseARealResume() {
        val g=TvPlaybackPositionGuard()
        g.prepare("episode",9_000,0)
        g.noteAdjustment(0)
        assertEquals(WAIT,g.observe(0,true,500))
        assertNull(g.confirmedMs)
        assertEquals(CORRECT,g.observe(0,true,2_600))
    }

    @Test fun explicitSeekToBeginningAndEpisodeSwitchAreAllowed() {
        val g=TvPlaybackPositionGuard()
        g.prepare("episode1",300_000,0)
        g.observe(300_000,true,100)
        g.seek(0,200)
        assertEquals(ACCEPT,g.observe(0,true,300))
        assertEquals(0L,g.confirmedMs)
        g.seek(8_000,400)
        g.observe(8_000,true,500)
        g.prepare("episode2",0,600)
        assertNull(g.confirmedMs)
        assertEquals(ACCEPT,g.observe(0,true,700))
        assertEquals(0L,g.retryMs)
    }

    @Test fun unexpectedResetWithoutSeekIsNotReported() {
        val g=TvPlaybackPositionGuard()
        g.prepare("episode1",88_000,0)
        g.observe(88_000,true,100)
        assertEquals(WAIT,g.observe(0,true,500))
        assertEquals(CORRECT,g.observe(0,true,2600))
        assertEquals(88_000L,g.retryMs)
        assertEquals(88_000L,g.confirmedMs)
    }

    @Test fun secondSeekUsesPendingTargetAndTargetsAreClamped() {
        val g=TvPlaybackPositionGuard()
        g.prepare("episode1",100_000,0)
        g.seek(policy.jumpTarget(g.retryMs,300_000,true),100)
        g.seek(policy.jumpTarget(g.retryMs,300_000,true),200)
        assertEquals(130_000L,g.retryMs)
        assertEquals(300_000L,policy.jumpTarget(298_000,300_000,true))
        assertEquals(0L,policy.jumpTarget(3_000,300_000,false))
    }

    @Test fun absoluteTimelineDoesNotCarryPositiveHlsStartTicks() {
        assertEquals("https://server/master.m3u8?api_key=t&PlaySessionId=s",
            policy.fullTimelineUrl("https://server/master.m3u8?api_key=t&StartTimeTicks=100000&PlaySessionId=s"))
        assertEquals("/master.m3u8?StartTimeTicks=0",policy.fullTimelineUrl("/master.m3u8?StartTimeTicks=0"))
        assertEquals("/stream.mp4?StartTimeTicks=10",policy.fullTimelineUrl("/stream.mp4?StartTimeTicks=10"))
    }
    @Test fun repeatedMismatchAfterOneInPlaceCorrectionDoesNotLoop() {
        val g=TvPlaybackPositionGuard()
        g.prepare("episode1",90_000,0)
        assertEquals(WAIT,g.observe(0,true,100))
        assertEquals(CORRECT,g.observe(0,true,2200))
        assertTrue(g.markCorrection(2300))
        assertEquals(WAIT,g.observe(0,true,2400))
        assertEquals(UNCONFIRMED,g.observe(0,true,4500))
        assertFalse(g.markCorrection(4600))
        assertEquals(90_000L,g.retryMs)
        assertNull(g.confirmedMs)
        // A new deliberate seek gets its own correction budget.
        g.seek(120_000,4700)
        assertFalse(g.correctionAttempted)
    }
}
