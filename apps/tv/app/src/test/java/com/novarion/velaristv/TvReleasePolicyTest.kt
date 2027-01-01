package com.novarion.velaristv

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class TvReleasePolicyTest {
    @Test fun catalogPagingPreservesFirstQueryFieldAndEncodesOffsets() {
        val path="/Items?Limit=3&ParentId=anime&Recursive=true&StartIndex=7&EnableTotalRecordCount=false"
        assertEquals("/Items?ParentId=anime&Recursive=true&StartIndex=1100&Limit=100&EnableTotalRecordCount=true",
            TvCatalogPaging.path(path,1100))
        assertEquals("/Shows/series/Episodes?StartIndex=0&Limit=100&EnableTotalRecordCount=true",
            TvCatalogPaging.path("/Shows/series/Episodes",0))
    }

    @Test fun completeSeriesBeyondThousandEpisodesAndSeasonBoundary() {
        val paging=TvCatalogPaging()
        repeat(13){page->
            val items=(0 until 100).map{index->
                val i=page*100+index+1
                JSONObject().put("Id","episode$i").put("ParentIndexNumber",(i-1)/100+1)
                    .put("IndexNumber",(i-1)%100+1)
            }
            assertEquals(page<12,paging.append(items,1300))
        }
        assertEquals(1300,paging.offset)
        val episodes=TvCatalogPaging.orderedEpisodes(paging.result().reversed())
        assertEquals("episode1001",episodes[1000].optString("Id"))
        assertEquals(100,TvCatalogPaging.episodesForSeason(episodes,JSONObject().put("IndexNumber",11).put("Id","season11")).size)
        assertEquals("episode1000",episodes[999].optString("Id"))
        assertEquals("episode1300",episodes.last().optString("Id"))
    }

    @Test(expected=IllegalStateException::class)
    fun repeatedPageDoesNotLoopForever() {
        val page=listOf(JSONObject().put("Id","duplicate"))
        val paging=TvCatalogPaging(1)
        paging.append(page,-1)
        paging.append(page,-1)
    }

    @Test fun shortLastPageAndMissingEpisodes() {
        val paging=TvCatalogPaging(2)
        assertTrue(paging.append(listOf(JSONObject().put("Id","a"),JSONObject().put("Id","b")),-1))
        assertFalse(paging.append(listOf(JSONObject().put("Id","c").put("IsMissing",true)),-1))
        assertEquals(2,TvCatalogPaging.orderedEpisodes(paging.result()).size)
    }

    @Test fun explicitSeasonIdWinsOverDisplayNumber() {
        val season=JSONObject().put("Id","ab-cd").put("IndexNumber",1)
        val matching=JSONObject().put("Id","episode").put("SeasonId","abcd").put("ParentIndexNumber",3)
        val different=JSONObject().put("Id","other").put("SeasonId","different").put("ParentIndexNumber",1)
        assertEquals(listOf(matching),TvCatalogPaging.episodesForSeason(listOf(matching,different),season))
    }

    @Test fun nonPlayableSeriesOrCollectionsNeverEnterPlayback() {
        assertTrue(TvCatalogPaging.playable("Movie"))
        assertTrue(TvCatalogPaging.playable("Episode"))
        assertFalse(TvCatalogPaging.playable("Series"))
        assertFalse(TvCatalogPaging.playable("BoxSet"))
    }

    @Test fun staleScreensAndProfilesNeverReceiveResults() {
        val a=TvCatalogSession("http://server","a","token")
        val b=TvCatalogSession("http://server","b","token")
        val ticket=TvRouteTicket(7,a)
        assertTrue(ticket.matches(7,a,true))
        assertFalse(ticket.matches(8,a,true))
        assertFalse(ticket.matches(7,b,true))
        assertFalse(ticket.matches(7,a.copy(token="new"),true))
        assertFalse(ticket.matches(7,a,false))
    }

    @Test fun tvGeometryAllowsCardsAndSearchOnCompactAndLargeScreens() {
        for(width in listOf(640,720,854,960,1280,1920)){
            val count=TvLayoutPolicy.gridColumns(width)
            assertTrue(count*(TvLayoutPolicy.gridCardWidth(width)+16)+128<=width)
            val card=TvLayoutPolicy.normalRailCardWidth(width)
            val available=width-188
            assertTrue(card+16<=available)
            if(available>=4*136)assertTrue(4*(card+16)<=available)
            val left=TvLayoutPolicy.searchLeftWidth(width-64)
            assertTrue(left>0 && width-64-left>=200)
            assertTrue(TvLayoutPolicy.profileRailWidth(width)<width)
            assertTrue(TvLayoutPolicy.heroCopyWidth(width)+104<=width)
        }
        assertEquals(2,TvLayoutPolicy.searchFilterColumns(300))
        assertEquals(4,TvLayoutPolicy.searchFilterColumns(500))
        assertEquals(3,TvLayoutPolicy.playerRailColumns(720,1f))
        assertEquals(5,TvLayoutPolicy.playerRailColumns(1280,1f))
        assertEquals(3,TvLayoutPolicy.playerRailColumns(960,1.3f))
        assertTrue(TvLayoutPolicy.heroHeight(480,1.3f)>TvLayoutPolicy.heroHeight(480,1f))
        assertEquals(398,TvLayoutPolicy.detailHeroMinHeight(480,440))
        assertEquals(398,TvLayoutPolicy.detailHeroMinHeight(480,415))
        assertEquals(440,TvLayoutPolicy.detailHeroMinHeight(720,440))
        assertEquals(1,TvLayoutPolicy.detailHeroMinHeight(82,440))
    }

    @Test fun fixedTextLinesGrowWithTheSystemFont() {
        assertEquals(0,TvLayoutPolicy.textExtraDp(33,1f))
        assertEquals(0,TvLayoutPolicy.textExtraDp(33,0.85f))
        assertEquals(9,TvLayoutPolicy.textExtraDp(33,1.25f))
        assertEquals(33,TvLayoutPolicy.textExtraDp(33,3f))
    }

    @Test fun headerChipReservesFullScaledLabelAndPadding() {
        assertEquals(82,TvLayoutPolicy.headerChipWidthPx(39.1f,82,36))
        assertEquals(83,TvLayoutPolicy.headerChipWidthPx(46.1f,82,36))
        assertEquals(112,TvLayoutPolicy.headerChipWidthPx(75.2f,82,36))
        assertEquals(185,TvLayoutPolicy.headerChipWidthPx(112.5f,144,72))
    }

    @Test fun oldServerPositionCannotOverwriteMoreRecentCard() {
        val p=TvPlaybackRecoveryPolicy
        val recent=p.ticks(600_000)
        assertEquals(recent,p.resumeTicks(recent,200,TvPlaybackRecoveryPolicy.Resume(p.ticks(200_000),100),null,250))
    }
}
