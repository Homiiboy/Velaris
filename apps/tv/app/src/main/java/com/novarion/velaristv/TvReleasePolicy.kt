package com.novarion.velaristv

import org.json.JSONObject
import java.util.Locale

/** Shared paging for large Jellyfin libraries, seasons and player episode lists. */
internal class TvCatalogPaging(private val pageSize: Int = 100) {
    private val seen = linkedMapOf<String, JSONObject>()
    var offset = 0
        private set
    fun append(page: List<JSONObject>, total: Int): Boolean {
        if (page.isEmpty()) return false
        val before = seen.size
        for (item in page) {
            val id = item.optString("Id")
            if (id.isNotBlank()) seen.putIfAbsent(id, item)
        }
        check(seen.size > before) { "Jellyfin liefert wiederholte oder ungültige Katalogseiten." }
        check(offset <= Int.MAX_VALUE - page.size) { "Katalog ist zu groß." }
        offset += page.size
        return if (total >= 0) offset < total else page.size >= pageSize
    }
    fun result(): List<JSONObject> = seen.values.toList()
    companion object {
        const val PAGE_SIZE = 100
        fun path(basePath: String, offset: Int, limit: Int = PAGE_SIZE): String {
            val (path, query) = basePath.split('?', limit = 2).let { it[0] to it.getOrElse(1) { "" } }
            val fields = query.split('&').filter { it.isNotBlank() &&
                it.substringBefore('=').lowercase(Locale.ROOT) !in setOf("limit","startindex","enabletotalrecordcount") }
            return path + "?" + (fields + listOf("StartIndex=$offset","Limit=$limit","EnableTotalRecordCount=true")).joinToString("&")
        }
        fun orderedEpisodes(raw:List<JSONObject>):List<JSONObject> =
            raw.filter { it.optString("Id").isNotBlank() && !it.optBoolean("IsMissing", false) }
                .distinctBy { it.optString("Id") }
                .sortedWith(compareBy({ it.optInt("ParentIndexNumber", Int.MAX_VALUE) },
                    { it.optInt("IndexNumber", Int.MAX_VALUE) }, { it.optString("Id") }))
        fun episodesForSeason(raw:List<JSONObject>, season:JSONObject):List<JSONObject> =
            raw.filter { ep ->
                val seasonId=ep.optString("SeasonId").takeUnless { it.equals("null",true) }.orEmpty()
                if(seasonId.isNotBlank()) seasonId.replace("-","").equals(season.optString("Id").replace("-",""),true)
                else season.has("IndexNumber") && ep.has("ParentIndexNumber") &&
                    ep.optInt("ParentIndexNumber",-1)==season.optInt("IndexNumber",-2)
            }
        fun playable(type:String) = type=="Movie" || type=="Episode" || type=="Video" || type=="MusicVideo"
    }
}

/** Initial season is based on actual per-profile episode history, not on
 * the numerically highest season or the next unwatched episode. */
internal object TvSeasonSelectionPolicy {
    data class Viewed(val seasonIndex:Int,val episodeId:String,val atMs:Long?,val episodeNumber:Int=-1)

    private fun playedAt(value:String):Long? =
        runCatching { java.time.Instant.parse(value).toEpochMilli() }.getOrNull()
            ?: runCatching { java.time.OffsetDateTime.parse(value).toInstant().toEpochMilli() }.getOrNull()

    fun mostRecent(seasons:List<JSONObject>,episodesBySeason:Map<String,List<JSONObject>>,
                   pendingPlayedAt:Map<String,Long> = emptyMap()):Viewed? {
        val history=seasons.flatMapIndexed{index,season->
            TvCatalogPaging.orderedEpisodes(episodesBySeason[season.optString("Id")].orEmpty()).mapNotNull{episode->
                val id=episode.optString("Id")
                val user=episode.optJSONObject("UserData")
                val at=listOfNotNull(playedAt(user?.optString("LastPlayedDate").orEmpty()),pendingPlayedAt[id]).maxOrNull()
                if(at==null && user?.optBoolean("Played",false)!=true &&
                    (user?.optLong("PlaybackPositionTicks",0L) ?: 0L)<=0L &&
                    (user?.optInt("PlayCount",0) ?: 0)<=0) null
                else Viewed(index,id,at,episode.optInt("IndexNumber",-1))
            }
        }
        // A timestamp always beats an undated play flag. Only when timestamps
        // are absent use the available viewing history in episode order.
        return history.maxWithOrNull(compareBy<Viewed>{it.atMs ?: Long.MIN_VALUE}
            .thenBy{it.seasonIndex}
            .thenBy{it.episodeNumber})
    }

    fun viewedEpisode(seasons:List<JSONObject>,episodesBySeason:Map<String,List<JSONObject>>,id:String?):Viewed? {
        if(id.isNullOrBlank())return null
        val index=seasons.indexOfFirst{season->
            episodesBySeason[season.optString("Id")].orEmpty().any{it.optString("Id")==id && !it.optBoolean("IsMissing",false)}
        }
        return if(index>=0)Viewed(index,id,null) else null
    }

    fun initialIndex(seasons:List<JSONObject>,viewed:Viewed?,restoredSeasonId:String?,
                     followPlayback:Boolean):Int {
        if(seasons.isEmpty())return -1
        val restored=seasons.indexOfFirst{it.optString("Id")==restoredSeasonId}
        if(!followPlayback && restored>=0)return restored
        if(viewed!=null && viewed.seasonIndex in seasons.indices)return viewed.seasonIndex
        if(restored>=0)return restored
        return seasons.indexOfFirst{it.optInt("IndexNumber",-1)==1}.takeIf{it>=0}
            ?: seasons.indexOfFirst{it.optInt("IndexNumber",-1)>0}.coerceAtLeast(0)
    }
}

/** Geometry in dp (rather than raw display pixels). The same calculations
 * are used on screen and checked for compact/large Android TV viewports. */
internal object TvLayoutPolicy {
    fun heroHeight(height:Int, fontScale:Float):Int =
        (height-28).coerceIn(430,560) + ((fontScale.coerceIn(1f,2f)-1f)*220).toInt()
    // A detail page has a fixed 82dp header. On compact displays its hero
    // must not reserve more height than the visible area under the header.
    // Measured text is still free to expand and the focus scroll reveals actions.
    fun detailHeroMinHeight(height:Int, preferred:Int):Int =
        minOf(preferred, (height-82).coerceAtLeast(1))
    /** The caller measures scaled text in pixels. Never round down glyph
     * widths or reserve less than both text and padding require. */
    fun headerChipWidthPx(textWidthPx:Float,minimumPx:Int,paddingPx:Int):Int =
        maxOf(minimumPx,kotlin.math.ceil(textWidthPx.coerceAtLeast(0f)).toInt()+paddingPx.coerceAtLeast(0))
    fun heroCopyWidth(width:Int, inset:Int=52, preferred:Int=750):Int =
        minOf(preferred, (width-2*inset).coerceAtLeast(1))
    /** Fixed text lines grow with the system font; smaller fonts keep the base size. */
    fun textExtraDp(lineDp:Int,fontScale:Float):Int =
        kotlin.math.ceil(lineDp*(fontScale.coerceIn(1f,2f)-1f)).toInt()
    fun searchLeftWidth(width:Int):Int = (width*.44f).toInt().coerceIn(250,500)
        .coerceAtMost((width-200).coerceAtLeast(1))
    fun searchFilterColumns(leftWidth:Int):Int = if(leftWidth<465)2 else 4
    fun profileRailWidth(width:Int):Int = minOf(410,(width*.52f).toInt()).coerceAtLeast(1)
    fun normalRailCardWidth(width:Int):Int {
        val available=(width-80-108).coerceAtLeast(1)
        val columns=if(available>=4*136)4 else if(available>=3*136)3 else if(available>=2*136)2 else 1
        return ((available-columns*16)/columns).coerceAtLeast(1)
    }
    fun gridColumns(width:Int):Int = ((width-128).coerceAtLeast(1)/228).coerceIn(1,5)
    fun gridCardWidth(width:Int):Int = minOf(212, ((width-128).coerceAtLeast(1)/gridColumns(width)-16).coerceAtLeast(1))
    fun playerRailColumns(width:Int,fontScale:Float):Int =
        if (width/fontScale.coerceAtLeast(1f)>=800f) 5 else 3
    fun playerEndActionCapacity(height:Int, topReserved:Int, bottomReserved:Int, rowHeight:Int):Int =
        ((height-topReserved-bottomReserved)/rowHeight.coerceAtLeast(1)).coerceAtLeast(1)
}

/** Async results must belong to the still-visible route AND authenticated session. */
internal data class TvRouteTicket(val revision:Long,val session:TvCatalogSession) {
    fun matches(revision:Long, session:TvCatalogSession, alive:Boolean) =
        alive && this.revision==revision && this.session==session
}
