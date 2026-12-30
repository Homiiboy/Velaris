package com.novarion.velaristv

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class TvSeasonSelectionPolicyTest {
    private val policy=TvSeasonSelectionPolicy
    private val seasons=(0..4).map{JSONObject().put("Id","season$it").put("IndexNumber",it)}
    private fun episode(id:String,number:Int,date:String?=null,played:Boolean=false,ticks:Long=0L):JSONObject {
        val user=JSONObject().put("Played",played).put("PlaybackPositionTicks",ticks)
        if(date!=null)user.put("LastPlayedDate",date)
        return JSONObject().put("Id",id).put("IndexNumber",number).put("UserData",user)
    }

    @Test fun noHistoryOpensSeasonOneNotSpecials() {
        assertNull(policy.mostRecent(seasons,emptyMap()))
        assertEquals(1,policy.initialIndex(seasons,null,null,false))
        assertEquals(-1,policy.initialIndex(emptyList(),null,null,false))
    }

    @Test fun mostRecentDateWinsEvenWhenRewatchingAnEarlierSeason() {
        val viewed=policy.mostRecent(seasons,mapOf(
            "season2" to listOf(episode("rewatched",5,"2026-12-30T16:30:00Z",true)),
            "season4" to listOf(episode("old",21,"2026-12-25T18:00:00Z",true))
        ))
        assertEquals("rewatched",viewed?.episodeId)
        assertEquals(2,policy.initialIndex(seasons,viewed,null,false))
    }

    @Test fun partialEpisodesAndOffsetTimestampsCount() {
        val viewed=policy.mostRecent(seasons,mapOf(
            "season1" to listOf(episode("old",1,"2026-12-30T15:00:00Z",true)),
            "season3" to listOf(episode("partial",9,"2026-12-30T17:42:00+01:00",ticks=10_000_000))
        ))
        assertEquals("partial",viewed?.episodeId)
        assertEquals(3,viewed?.seasonIndex)
    }

    @Test fun pendingLocalProgressCanBeatOlderServerDate() {
        val viewed=policy.mostRecent(seasons,mapOf(
            "season2" to listOf(episode("old",1,"2026-12-29T12:00:00Z",true)),
            "season3" to listOf(episode("pending",1))
        ),mapOf("pending" to java.time.Instant.parse("2026-12-30T12:00:00Z").toEpochMilli()))
        assertEquals(3,viewed?.seasonIndex)
    }

    @Test fun withoutDatesUsesActualViewedEpisodesNotUnwatchedOnes() {
        val viewed=policy.mostRecent(seasons,mapOf(
            "season1" to listOf(episode("watched",2,played=true)),
            "season3" to listOf(episode("partial",1,ticks=50_000_000),episode("unwatched",20)),
            "season4" to listOf(episode("future",1))
        ))
        assertEquals("partial",viewed?.episodeId)
    }

    @Test fun preservesManualSelectionOnRefreshButFollowsPlaybackAcrossSeasonBoundary() {
        val viewed=policy.viewedEpisode(seasons,mapOf("season4" to listOf(episode("actual",1))),"actual")
        assertEquals(2,policy.initialIndex(seasons,viewed,"season2",false))
        assertEquals(4,policy.initialIndex(seasons,viewed,"season2",true))
        assertNull(policy.viewedEpisode(seasons,emptyMap(),"foreign"))
    }

    @Test fun datedSpecialCanBeTheActualLastViewedSeason() {
        val viewed=policy.mostRecent(seasons,mapOf("season0" to listOf(episode("special",1,"2026-12-30T18:00:00Z",true))))
        assertEquals(0,policy.initialIndex(seasons,viewed,null,false))
    }
}
