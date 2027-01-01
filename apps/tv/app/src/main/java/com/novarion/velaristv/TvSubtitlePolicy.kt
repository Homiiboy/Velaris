package com.novarion.velaristv

import org.json.JSONArray
import java.util.Locale

/** Pure metadata/selection rules; never changes the playback URL or position. */
internal object TvSubtitlePolicy {
    data class Track(val id:String?, val language:String?, val label:String?, val forced:Boolean)

    private val germanLabel=Regex("""\b(deutsch|german|deu|ger|de)\b""",RegexOption.IGNORE_CASE)
    private val forcedLabel=Regex("""\b(forced|erzwungen(?:e|er|en)?|zwangsuntertitel)\b""",RegexOption.IGNORE_CASE)
    private val notForced=Regex("""\b(non[-_ ]?forced|not[-_ ]?forced|nicht[-_ ]?erzwungen)\b""",RegexOption.IGNORE_CASE)

    fun german(language:String?,label:String?):Boolean {
        val lang=language.orEmpty().trim().lowercase(Locale.ROOT).substringBefore('-').substringBefore('_')
        if(lang in setOf("de","deu","ger","deutsch","german"))return true
        return lang in setOf("","und","unknown") && germanLabel.containsMatchIn(label.orEmpty().replace('_',' '))
    }

    fun forced(flag:Boolean,label:String?):Boolean {
        val name=label.orEmpty().replace('_',' ')
        return flag || (!notForced.containsMatchIn(name) && forcedLabel.containsMatchIn(name))
    }

    fun preferred(tracks:List<Track>):Int = tracks.indexOfFirst { german(it.language,it.label) && it.forced }

    fun display(track:Track,fallback:String):String {
        val raw=track.label?.takeIf{it.isNotBlank()} ?: track.language?.takeIf{it.isNotBlank()} ?: fallback
        val name=if(german(track.language,track.label)) "Deutsch" +
            (if(raw.equals("Deutsch",true) || raw.equals("German",true) || raw.equals("de",true) ||
                raw.equals("deu",true) || raw.equals("ger",true) || forcedLabel.matches(raw) ||
                raw.equals("Deutsch Forced",true) || raw.equals("German Forced",true) || raw.equals("Deutsch (Forced)",true)) "" else " · $raw") else raw
        return if(track.forced && !name.contains("(Forced)",true)) "$name (Forced)" else name
    }

    data class External(val index:Int,val language:String?,val title:String?,val forced:Boolean)
    private val safeId=Regex("[A-Za-z0-9_-]+")
    fun externalSrt(streams:JSONArray?):List<External> {
        if(streams==null)return emptyList()
        return (0 until streams.length()).mapNotNull{ i ->
            val s=streams.optJSONObject(i) ?: return@mapNotNull null
            val index=s.optInt("Index",-1)
            if(index<0 || !s.optString("Type").equals("Subtitle",true) || !s.optBoolean("IsExternal",false) ||
                s.optString("Codec").lowercase(Locale.ROOT) !in setOf("srt","subrip"))return@mapNotNull null
            val language=s.optString("Language").takeIf{it.isNotBlank() && !it.equals("null",true)}
            val title=s.optString("Title").takeIf{it.isNotBlank() && !it.equals("null",true)}
                ?: s.optString("DisplayTitle").takeIf{it.isNotBlank() && !it.equals("null",true)}
            External(index,language,title,forced(s.optBoolean("IsForced",false),title))
        }.distinctBy{it.index}
    }

    fun url(server:String,item:String,source:String,index:Int):String? {
        // Use the selected source's stream index, never a server-provided arbitrary URL.
        if(!safeId.matches(item) || !safeId.matches(source) || index<0)return null
        return "${server.trimEnd('/')}/Videos/$item/$source/Subtitles/$index/Stream.srt"
    }
}
