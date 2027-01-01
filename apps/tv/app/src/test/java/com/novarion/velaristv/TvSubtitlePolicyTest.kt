package com.novarion.velaristv

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class TvSubtitlePolicyTest {
    @Test fun germanForcedWinsOverFullAndOtherLanguages() {
        val tracks=listOf(
            TvSubtitlePolicy.Track("0","deu","Deutsch",false),
            TvSubtitlePolicy.Track("1","eng","Forced",true),
            TvSubtitlePolicy.Track("2","ger","German",true))
        assertEquals(2,TvSubtitlePolicy.preferred(tracks))
        assertEquals(-1,TvSubtitlePolicy.preferred(tracks.take(2)))
        assertTrue(TvSubtitlePolicy.german("de-DE",null))
        assertTrue(TvSubtitlePolicy.german("und","Deutsch · Forced"))
        assertFalse(TvSubtitlePolicy.german("eng","Deutsch Forced"))
        assertTrue(TvSubtitlePolicy.forced(false,"Deutsch erzwungen"))
        assertFalse(TvSubtitlePolicy.forced(false,"German non-forced"))
        assertFalse(TvSubtitlePolicy.forced(false,"Deutsch komplett"))
    }

    @Test fun externalSrtUsesOnlyDeclaredExternalTextTracksAndActualIndex() {
        fun stream(index:Int,codec:String,external:Boolean,forced:Boolean)=JSONObject()
            .put("Index",index).put("Type","Subtitle").put("Codec",codec)
            .put("IsExternal",external).put("IsForced",forced).put("Language","deu")
        val streams=JSONArray().put(stream(2,"subrip",true,true))
            .put(stream(3,"srt",true,false)).put(stream(4,"pgssub",true,true))
            .put(stream(5,"subrip",false,true)).put(stream(-1,"subrip",true,true))
            .put(stream(2,"srt",true,true))
        val result=TvSubtitlePolicy.externalSrt(streams)
        assertEquals(listOf(2,3),result.map{it.index})
        assertTrue(result.first().forced)
        assertFalse(result.last().forced)
        assertEquals("http://server:8097/Videos/item/source/Subtitles/2/Stream.srt",
            TvSubtitlePolicy.url("http://server:8097/","item","source",2))
        assertNull(TvSubtitlePolicy.url("http://server:8097","../item","source",2))
    }

    @Test fun forcedLabelIsVisible() {
        assertEquals("Deutsch (Forced)",TvSubtitlePolicy.display(
            TvSubtitlePolicy.Track("1","de","Deutsch",true),"Spur 1"))
        assertEquals("Deutsch",TvSubtitlePolicy.display(
            TvSubtitlePolicy.Track("2","deu",null,false),"Spur 2"))
    }
}
