package com.novarion.velaristv

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class TvAlpha2PolicyTest {
    @Test fun verticalRowsMountNearViewportAndEvictWithHysteresis() {
        val h=1080
        assertEquals(0,TvVirtualUiPolicy.verticalDistance(100,300,h))
        assertEquals(120,TvVirtualUiPolicy.verticalDistance(1200,300,h))
        assertEquals(100,TvVirtualUiPolicy.verticalDistance(-400,300,h))
        assertTrue(TvVirtualUiPolicy.shouldMount(1080,h))
        assertFalse(TvVirtualUiPolicy.shouldMount(1081,h))
        assertFalse(TvVirtualUiPolicy.shouldEvict(2160,h))
        assertTrue(TvVirtualUiPolicy.shouldEvict(2161,h))
    }
    @Test fun speculationDisabledForResumeMeteredOrLowRam() {
        assertTrue(TvPreloadPolicy.canPrefetch(0,true,false,false))
        assertFalse(TvPreloadPolicy.canPrefetch(10_000,true,false,false))
        assertFalse(TvPreloadPolicy.canPrefetch(0,false,false,false))
        assertFalse(TvPreloadPolicy.canPrefetch(0,true,true,false))
        assertFalse(TvPreloadPolicy.canPrefetch(0,true,false,true))
    }
    @Test fun nextEpisodeRequiresBufferedPlaybackAndActualClosingWindow() {
        assertTrue(TvPreloadPolicy.canOfferNext(59_000,12_000,true,true,true,false))
        assertTrue(TvPreloadPolicy.canOfferNext(150_000,12_000,true,true,false,true))
        assertFalse(TvPreloadPolicy.canOfferNext(61_000,12_000,true,true,true,false))
        assertFalse(TvPreloadPolicy.canOfferNext(59_000,3_000,true,true,true,false))
        assertFalse(TvPreloadPolicy.canOfferNext(59_000,12_000,false,true,true,false))
        assertFalse(TvPreloadPolicy.canOfferNext(59_000,12_000,true,false,true,false))
        assertFalse(TvPreloadPolicy.canOfferNext(59_000,12_000,true,true,false,false))
    }
    @Test fun previewNegotiationNeverOpensTranscodingOrLiveStream() {
        val preview=TvPreloadPolicy.body("user",8_000_000,false,true)
        for(flag in listOf("IsPlayback","AutoOpenLiveStream","EnableTranscoding","EnableDirectStream"))
            assertFalse(flag,preview.getBoolean(flag))
        assertTrue(preview.getBoolean("EnableDirectPlay"))
        val normal=TvPreloadPolicy.body("user",8_000_000,false,false)
        assertTrue(normal.getBoolean("IsPlayback"))
        assertTrue(normal.getBoolean("EnableTranscoding"))
    }
    @Test fun nonSeekableFallbackDisablesDirectPlayButAllowsStreamCopy() {
        val remux=TvPreloadPolicy.body("user",8_000_000,false,false,true)
        assertFalse(remux.getBoolean("EnableDirectPlay"))
        for(flag in listOf("EnableDirectStream","EnableTranscoding","AllowVideoStreamCopy","AllowAudioStreamCopy"))
            assertTrue(flag,remux.getBoolean(flag))
        val compatible=TvPreloadPolicy.body("user",8_000_000,true,false)
        for(flag in listOf("EnableDirectPlay","EnableDirectStream","AllowVideoStreamCopy","AllowAudioStreamCopy"))
            assertFalse(flag,compatible.getBoolean(flag))
    }
    @Test fun onlyConfirmedDirectFileSourcesAccepted() {
        fun source()=JSONObject().put("SupportsDirectPlay",true).put("Container","mp4").put("Id","source")
        assertEquals("mp4",TvPreloadPolicy.directContainer(source()))
        assertNull(TvPreloadPolicy.directContainer(source().put("SupportsDirectPlay",false)))
        assertNull(TvPreloadPolicy.directContainer(source().put("TranscodingUrl","/hls.m3u8")))
        assertNull(TvPreloadPolicy.directContainer(source().put("RequiresOpening",true)))
        assertNull(TvPreloadPolicy.directContainer(source().put("IsInfiniteStream",true)))
        assertNull(TvPreloadPolicy.directContainer(source().put("Container","mkv")))
    }
    @Test fun matroskaDirectPlayIsNegotiatedWithoutExpandingPreload() {
        val profile=TvPreloadPolicy.deviceProfile(8_000_000).getJSONArray("DirectPlayProfiles")
        val mkv=(0 until profile.length()).map{profile.getJSONObject(it)}.single{it.optString("Container")=="mkv"}
        assertEquals("h264",mkv.getString("VideoCodec"))
        assertEquals("aac,mp3",mkv.getString("AudioCodec"))
        assertTrue(TvPreloadPolicy.isPlaybackDirectContainer("mkv"))
        assertFalse(TvPreloadPolicy.isPlaybackDirectContainer("m3u8"))
    }
    @Test fun ticketRequiresSameSourceUrlAccountPositionAndQuality() {
        val req=TvPreloadPolicy.Candidate("scope-a","id",8_000_000,0L)
        val ticket=TvPreloadPolicy.Ticket(req,"http://example/video","source-a","key",100L)
        fun match(r:TvPreloadPolicy.Candidate=req,url:String=ticket.url,source:String=ticket.sourceId,
                  now:Long=101L,direct:Boolean=true)=TvPreloadPolicy.matches(ticket,r,url,source,now,direct)
        assertTrue(match())
        assertFalse(match(req.copy(scope="scope-b")))
        assertFalse(match(req.copy(id="other")))
        assertFalse(match(req.copy(bitrate=12_000_000)))
        assertFalse(match(req.copy(startTicks=10_000)))
        assertFalse(match(url="http://example/other"))
        assertFalse(match(source="source-b"))
        assertFalse(match(direct=false))
        assertFalse(match(now=100+TvPreloadPolicy.TICKET_TTL_MS))
    }
}
