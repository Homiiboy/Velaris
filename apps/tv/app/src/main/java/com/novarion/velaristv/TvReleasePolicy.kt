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

/** Geometry in dp (rather than raw display pixels). The same calculations
 * are used on screen and checked for compact/large Android TV viewports. */
internal object TvLayoutPolicy {
    fun heroHeight(height:Int, fontScale:Float):Int =
        (height-28).coerceIn(430,560) + ((fontScale.coerceIn(1f,2f)-1f)*220).toInt()
    fun heroCopyWidth(width:Int, inset:Int=52, preferred:Int=750):Int =
        minOf(preferred, (width-2*inset).coerceAtLeast(1))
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
