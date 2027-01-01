package com.novarion.velaristv

import org.junit.Assert.*
import org.junit.Test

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
        val g = TvPlaybackCheckpoint()
        g.prepare("episode1",90_000,0)
        assertFalse(g.acceptSample(90_000,false,100))
        assertNull(g.confirmedMs)
        assertFalse(g.acceptSample(0,true,200))
        assertFalse(g.acceptSample(0,true,2300))
        assertEquals(90_000L,g.resumeMs)

        assertTrue(g.acceptSample(90_300,true,2700))
        assertEquals(90_300L,g.confirmedMs)
    }

    @Test fun forwardSeekResetDoesNotEraseLastPosition() {
        val g=TvPlaybackCheckpoint()
        g.prepare("episode1",120_000,0)
        assertTrue(g.acceptSample(120_000,true,100))
        val target=policy.jumpTarget(120_000L,1_000_000,true)
        g.request(target,200)
        assertFalse(g.acceptSample(0,false,300))
        assertFalse(g.acceptSample(0,true,400))
        assertFalse(g.acceptSample(0,true,2500))
        assertEquals(120_000L,g.confirmedMs)
        assertEquals(135_000L,g.resumeMs)

        assertTrue(g.acceptSample(135_100,true,2800))
        assertEquals(135_100L,g.confirmedMs)
    }

    @Test fun validKeyframeAdjustmentDoesNotRestartTheStream() {
        val g=TvPlaybackCheckpoint()
        g.prepare("episode",243_500,0)
        g.noteAdjustment(238_000)
        assertFalse(g.acceptSample(0,false,9_000))
        assertTrue(g.acceptSample(238_200,true,10_000))
        assertEquals(238_200L,g.confirmedMs)
        g.request(253_200,10_100)
        // Nearby settled landing, even without SEEK_ADJUSTMENT.
        assertFalse(g.acceptSample(250_500,true,10_400))
        assertTrue(g.acceptSample(250_500,true,11_200))

    }

    @Test fun nativeBufferingDoesNotRequestAnotherStreamOrLoseConfirmedPosition() {
        val g=TvPlaybackCheckpoint()
        g.prepare("episode",600_000,0)
        assertFalse(g.acceptSample(0,false,30_000))
        assertFalse(g.acceptSample(0,false,90_000))
        assertTrue(g.acceptSample(600_200,true,90_100))
        g.request(615_200,90_200)
        assertFalse(g.acceptSample(600_200,false,130_000))
        assertEquals(600_200L,g.confirmedMs)
        assertTrue(g.acceptSample(615_100,true,130_100))
    }

    @Test fun bufferingBreaksTheContinuousMismatchWindow() {
        val g=TvPlaybackCheckpoint()
        g.prepare("episode",600_000,0)
        assertFalse(g.acceptSample(0,true,500))
        assertFalse(g.acceptSample(0,false,20_000))
        assertFalse(g.acceptSample(0,true,30_000))
        assertTrue(g.acceptSample(600_100,true,30_200))
    }

    @Test fun adjustmentToZeroCannotEraseARealResume() {
        val g=TvPlaybackCheckpoint()
        g.prepare("episode",9_000,0)
        g.noteAdjustment(0)
        assertFalse(g.acceptSample(0,true,500))
        assertNull(g.confirmedMs)
        assertFalse(g.acceptSample(0,true,2_600))
    }

    @Test fun explicitSeekToBeginningAndEpisodeSwitchAreAllowed() {
        val g=TvPlaybackCheckpoint()
        g.prepare("episode1",300_000,0)
        g.acceptSample(300_000,true,100)
        g.request(0,200)
        assertTrue(g.acceptSample(0,true,300))
        assertEquals(0L,g.confirmedMs)
        g.request(8_000,400)
        g.acceptSample(8_000,true,500)
        g.prepare("episode2",0,600)
        assertNull(g.confirmedMs)
        assertTrue(g.acceptSample(0,true,700))
        assertEquals(0L,g.resumeMs)
    }

    @Test fun unexpectedResetWithoutSeekIsNotReported() {
        val g=TvPlaybackCheckpoint()
        g.prepare("episode1",88_000,0)
        g.acceptSample(88_000,true,100)
        assertFalse(g.acceptSample(0,true,500))
        assertFalse(g.acceptSample(0,true,2600))
        assertEquals(88_000L,g.resumeMs)
        assertEquals(88_000L,g.confirmedMs)
    }

    @Test fun jumpTargetsAreCalculatedFromNativePositionAndClamped() {
        val g=TvPlaybackCheckpoint()
        g.prepare("episode1",100_000,0)
        g.request(240_000,100)
        // The real playback position, not the pending checkpoint, is the
        // basis of a new native jump.
        assertEquals(115_000L,policy.jumpTarget(100_000,300_000,true))
        g.request(115_000,200)
        assertEquals(115_000L,g.resumeMs)
        assertEquals(300_000L,policy.jumpTarget(298_000,300_000,true))
        assertEquals(0L,policy.jumpTarget(3_000,300_000,false))
    }

    @Test fun absoluteTimelineDoesNotCarryPositiveHlsStartTicks() {
        assertEquals("https://server/master.m3u8?api_key=t&PlaySessionId=s",
            policy.fullTimelineUrl("https://server/master.m3u8?api_key=t&StartTimeTicks=100000&PlaySessionId=s"))
        assertEquals("/master.m3u8?StartTimeTicks=0",policy.fullTimelineUrl("/master.m3u8?StartTimeTicks=0"))
        assertEquals("/stream.mp4?StartTimeTicks=10",policy.fullTimelineUrl("/stream.mp4?StartTimeTicks=10"))
    }
    @Test fun persistentMismatchOnlySuppressesReportsAndNeverChangesCheckpoint() {
        val g=TvPlaybackCheckpoint()
        g.prepare("episode1",90_000,0)
        assertFalse(g.acceptSample(0,true,100))
        assertFalse(g.acceptSample(1_000,true,2_200,true))
        assertFalse(g.acceptSample(30_000,true,40_000,true))
        assertFalse(g.acceptSample(50_000,true,600_000,true))
        assertEquals(90_000L,g.resumeMs)
        assertNull(g.confirmedMs)
        // A subsequent real seek is free to establish a new checkpoint.
        g.request(120_000,601_000)
        assertTrue(g.acceptSample(120_100,true,601_250))
        assertEquals(120_100L,g.confirmedMs)
    }
    @Test fun watchedPlaybackEventuallyReplacesAnUnreachableTarget() {
        val g=TvPlaybackCheckpoint()
        g.prepare("episode1",90_000,0)
        // Paused at the wrong position for minutes: nothing is concluded.
        for(t in 0L..300_000L step 250L)assertFalse(g.acceptSample(0,true,t,false))
        var now=300_250L
        var position=0L
        while(!g.acceptSample(position,true,now,true)) {
            assertEquals(90_000L,g.resumeMs)
            assertTrue("Progress would be withheld forever",position<=31_000L)
            now+=250L;position+=250L
        }
        assertTrue("Protection ended too early",position>=29_000L)
        assertEquals(position,g.confirmedMs)
        assertEquals(position,g.resumeMs)
        assertTrue(g.acceptSample(position+250L,true,now+250L,true))
    }
    @Test fun newSeekRestartsTheProtectionWindow() {
        val g=TvPlaybackCheckpoint()
        g.prepare("episode1",90_000,0)
        for(t in 0L..25_000L step 250L)assertFalse(g.acceptSample(t,true,t,true))
        g.request(200_000,25_100)
        for(t in 25_250L..50_000L step 250L)assertFalse(g.acceptSample(t,true,t,true))
        assertEquals(200_000L,g.resumeMs)
    }
    @Test fun unconfirmedSeekPreservesConfirmedProgressOnStop() {
        val g=TvPlaybackCheckpoint()
        g.prepare("episode",40_000,0)
        assertTrue(g.acceptSample(40_000,true,100))
        g.request(55_000,200)
        assertFalse(g.acceptSample(0,true,300))
        assertFalse(g.acceptSample(10_000,true,30_000))
        assertEquals(40_000L,g.confirmedMs)
        // An intentional jump to zero is not a reset.
        g.request(0,30_100)
        assertTrue(g.acceptSample(0,true,30_200))
        assertEquals(0L,g.confirmedMs)
    }
}
