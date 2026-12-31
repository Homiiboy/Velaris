package com.novarion.velaristv

import android.app.ActivityManager
import android.content.Context
import android.net.ConnectivityManager
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import androidx.media3.common.util.UnstableApi
import androidx.media3.database.StandaloneDatabaseProvider
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.datasource.cache.CacheDataSource
import androidx.media3.datasource.cache.CacheWriter
import androidx.media3.datasource.cache.LeastRecentlyUsedCacheEvictor
import androidx.media3.datasource.cache.SimpleCache
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.lang.ref.WeakReference
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.UUID
import java.util.concurrent.Executors

internal object TvPreloadPolicy {
    const val BYTE_LIMIT=2L*1024*1024
    const val CACHE_LIMIT=12L*1024*1024
    const val TICKET_TTL_MS=90_000L
    fun canPrefetch(startTicks:Long,enabled:Boolean,metered:Boolean,lowMemory:Boolean)=
        enabled && !metered && !lowMemory && startTicks==0L

    fun canOfferNext(remainingMs:Long,bufferedAheadMs:Long,ready:Boolean,eligible:Boolean,autoNext:Boolean,offerVisible:Boolean)=
        ready && eligible && remainingMs in 1_500L..(if(offerVisible)180_000L else 60_000L) &&
            (autoNext || offerVisible) && bufferedAheadMs>=minOf(10_000L,remainingMs)

    /** Media3 can extract Matroska directly. Jellyfin still decides whether
     * the declared codecs, bitrate, and selected tracks can direct-play. Do
     * not expand speculative preloading beyond its existing MP4 allowlist. */
    fun isPlaybackDirectContainer(container:String)=container.lowercase() in setOf("mp4","m4v","mov","mkv")

    /** No speculative transcodes, live streams, or uncertain media versions. */
    fun directContainer(source:JSONObject):String? {
        if(!source.optBoolean("SupportsDirectPlay",false) || source.optBoolean("RequiresOpening",false) ||
            source.optBoolean("IsInfiniteStream",false) || source.optString("TranscodingUrl").isNotBlank() ||
            source.optString("Id").isBlank())return null
        return source.optString("Container").substringBefore(',').lowercase().takeIf{it in setOf("mp4","m4v","mov")}
    }

    fun directUrl(account:TvCatalogSession,id:String,sourceId:String,container:String):String =
        "${account.server}/Videos/$id/stream.$container?Static=true&MediaSourceId=${URLEncoder.encode(sourceId,"UTF-8")}&api_key=${account.token}"

    /** Same compatibility profile for the real and speculative negotiations. */
    fun deviceProfile(bitrate:Int):JSONObject {
        val direct=JSONArray().put(JSONObject()
            .put("Type","Video").put("Container","mp4,m4v,mov")
            .put("VideoCodec","h264").put("AudioCodec","aac,mp3"))
        direct.put(JSONObject().put("Type","Video").put("Container","mkv")
            .put("VideoCodec","h264").put("AudioCodec","aac,mp3"))
        val transcode=JSONArray().put(JSONObject().put("Type","Video").put("Context","Streaming")
            .put("Protocol","hls").put("Container","ts").put("VideoCodec","h264")
            .put("AudioCodec","aac").put("Conditions",JSONArray()))
        return JSONObject().put("Name","Velaris Android TV (H.264/AAC)")
            .put("MaxStreamingBitrate",bitrate).put("MaxStaticBitrate",8_000_000)
            .put("DirectPlayProfiles",direct).put("TranscodingProfiles",transcode)
            .put("SubtitleProfiles",JSONArray()).put("CodecProfiles",JSONArray()).put("ContainerProfiles",JSONArray())
    }
    fun body(user:String,bitrate:Int,forceCompatible:Boolean,preview:Boolean,forceSeekable:Boolean=false):JSONObject =
        JSONObject().put("UserId",user).put("StartTimeTicks",0L)
            .put("IsPlayback",!preview).put("AutoOpenLiveStream",!preview)
            .put("EnableDirectPlay",!forceCompatible && !forceSeekable).put("EnableDirectStream",!preview && !forceCompatible)
            .put("EnableTranscoding",!preview).put("AllowVideoStreamCopy",!forceCompatible)
            .put("AllowAudioStreamCopy",!forceCompatible).put("MaxStreamingBitrate",bitrate)
            .put("DeviceProfile",deviceProfile(bitrate))

    data class Candidate(val scope:String,val id:String,val bitrate:Int,val startTicks:Long)
    data class Ticket(val candidate:Candidate,val url:String,val sourceId:String,val cacheKey:String,val at:Long)
    fun matches(ticket:Ticket,candidate:Candidate,url:String,sourceId:String,now:Long,direct:Boolean)=
        direct && ticket.candidate==candidate && ticket.url==url && ticket.sourceId==sourceId &&
            now-ticket.at in 0L until TICKET_TTL_MS
}

/** One bounded task in the process. It never uses an extra player or sends
 * playback reports. Preview negotiation is read-only and direct-play-only;
 * playback always negotiates normally and consumes a matching ready ticket. */
@UnstableApi
internal object TvPlaybackPreloader {
    private val worker=Executors.newSingleThreadExecutor()
    private val handler=Handler(Looper.getMainLooper())
    @Volatile private var cache:SimpleCache?=null
    private class Work(owner:Any,val account:TvCatalogSession,val candidate:TvPreloadPolicy.Candidate,
                       val authorization:String) {
        val owner=WeakReference(owner)
        @Volatile var cancelled=false
        @Volatile var writer:CacheWriter?=null
        @Volatile var connection:HttpURLConnection?=null
        @Volatile var ticket:TvPreloadPolicy.Ticket?=null
        var handoff=false // owned by main thread
    }
    private var current:Work?=null

    fun authorization(context:Context,account:TvCatalogSession):String {
        val version=context.packageManager.getPackageInfo(context.packageName,0).versionName ?: "unknown"
        return """MediaBrowser Client="Velaris TV", Device="Android TV", DeviceId="${TvPlaybackDevice.id(context)}", Version="$version", Token="${account.token}"""".trim()
    }
    fun bitrate(context:Context)=context.getSharedPreferences("velaris_tv",Context.MODE_PRIVATE)
        .getInt("max_video_bitrate",8_000_000).coerceIn(2_000_000,20_000_000)

    fun allowed(context:Context,startTicks:Long):Boolean {
        val prefs=context.getSharedPreferences("velaris_tv",Context.MODE_PRIVATE)
        val network=context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
        val memory=context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
        return TvPreloadPolicy.canPrefetch(startTicks,prefs.getBoolean("player_preload",true),
            network?.let{it.activeNetwork==null || it.isActiveNetworkMetered}?:true,memory?.isLowRamDevice?:true)
    }

    /** Must be called from the UI thread; a new focus replaces the prior candidate. */
    fun offer(context:Context,owner:Any,account:TvCatalogSession,id:String,startTicks:Long) {
        if(!allowed(context,startTicks) || CreditChapterPolicy.normalizeId(id)==null || account.token.isBlank())return
        val candidate=TvPreloadPolicy.Candidate(account.scope,id,bitrate(context),startTicks)
        if(current?.candidate==candidate && current?.owner?.get()===owner)return
        cancelCurrent()
        val work=Work(owner,account,candidate,authorization(context,account))
        current=work
        val app=context.applicationContext
        handler.postDelayed({
            if(current===work && !work.cancelled && allowed(app,startTicks))
                worker.execute { run(app,work) }
        },650L)
    }

    fun release(owner:Any) {
        val old=current ?: return
        if(old.owner.get()===owner && !old.handoff)cancelCurrent()
    }
    fun handoff(context:Context,owner:Any,account:TvCatalogSession,id:String,startTicks:Long) {
        val candidate=TvPreloadPolicy.Candidate(account.scope,id,bitrate(context),startTicks)
        val old=current ?: return
        if(old.owner.get()===owner && old.candidate==candidate && allowed(context,startTicks))old.handoff=true
        else if(old.owner.get()===owner)cancelCurrent()
    }
    fun invalidate(owner:Any) { if(current?.owner?.get()===owner)cancelCurrent() }
    private fun cancelCurrent() {
        val old=current ?: return
        current=null
        old.cancelled=true
        old.writer?.cancel()
        // No network disconnect on the UI thread; timeouts bound old I/O.
    }

    private fun cacheFor(context:Context):SimpleCache {
        cache?.let{return it}
        return SimpleCache(File(context.cacheDir,"velaris-player-preload"),
            LeastRecentlyUsedCacheEvictor(TvPreloadPolicy.CACHE_LIMIT),
            StandaloneDatabaseProvider(context)).also{cache=it}
    }
    private fun run(context:Context,work:Work) {
        try {
            if(work.cancelled)return
            val body=TvPreloadPolicy.body(work.account.user,work.candidate.bitrate,false,true).toString()
            val connection=URL("${work.account.server}/Items/${work.candidate.id}/PlaybackInfo").openConnection() as HttpURLConnection
            work.connection=connection
            val source=try {
                connection.instanceFollowRedirects=false
                connection.requestMethod="POST";connection.doOutput=true
                connection.connectTimeout=3500;connection.readTimeout=4500
                connection.setRequestProperty("Content-Type","application/json")
                connection.setRequestProperty("Accept","application/json")
                connection.setRequestProperty("Authorization",work.authorization)
                connection.setRequestProperty("X-Emby-Token",work.account.token)
                connection.outputStream.use{it.write(body.toByteArray(Charsets.UTF_8))}
                if(connection.responseCode !in 200..299)return
                val raw=connection.inputStream.bufferedReader().use{it.readText()}
                JSONObject(raw).optJSONArray("MediaSources")?.optJSONObject(0) ?: return
            } finally { connection.disconnect();work.connection=null }
            val container=TvPreloadPolicy.directContainer(source) ?: return
            val sourceId=source.optString("Id")
            if(work.cancelled || !allowed(context,0L))return
            val url=TvPreloadPolicy.directUrl(work.account,work.candidate.id,sourceId,container)
            val key="velaris-preload-"+UUID.randomUUID()
            val c=cacheFor(context)
            val http=DefaultHttpDataSource.Factory().setConnectTimeoutMs(3500).setReadTimeoutMs(4500)
                .setDefaultRequestProperties(mapOf("X-Emby-Token" to work.account.token,"Authorization" to work.authorization))
            val sourceFactory=CacheDataSource.Factory().setCache(c).setUpstreamDataSourceFactory(http)
                .setFlags(CacheDataSource.FLAG_IGNORE_CACHE_ON_ERROR)
            val spec=DataSpec.Builder().setUri(Uri.parse(url)).setKey(key).setPosition(0L)
                .setLength(TvPreloadPolicy.BYTE_LIMIT).build()
            val writer=CacheWriter(sourceFactory.createDataSource(),spec,null,null)
            work.writer=writer
            if(work.cancelled){writer.cancel();return}
            writer.cache()
            if(!work.cancelled) {
                val cached=c.getCachedBytes(key,0L,TvPreloadPolicy.BYTE_LIMIT)
                if(cached>0) {
                    work.ticket=TvPreloadPolicy.Ticket(work.candidate,url,sourceId,key,SystemClock.elapsedRealtime())
                    handler.postDelayed({if(current===work)cancelCurrent()},TvPreloadPolicy.TICKET_TTL_MS)
                    Log.i("VelarisPerf","preload ready bytes=$cached")
                }
            }
        } catch (_:Exception) {
            // Speculation is optional: never interrupt the real playback path.
            if(!work.cancelled)Log.d("VelarisPerf","preload unavailable")
        } finally { work.writer=null }
    }

    data class Ready(val key:String,val factory:CacheDataSource.Factory)
    /** Never waits for a speculative task. Actual playback's exact negotiated
     * source + URL, session, quality and resume position must match. */
    fun take(context:Context,account:TvCatalogSession,id:String,startTicks:Long,url:String,sourceId:String,direct:Boolean):Ready? {
        val old=current ?: return null
        val ticket=old.ticket
        val candidate=TvPreloadPolicy.Candidate(account.scope,id,bitrate(context),startTicks)
        val c=cache
        if(ticket==null || c==null || !allowed(context,startTicks) ||
            !TvPreloadPolicy.matches(ticket,candidate,url,sourceId,SystemClock.elapsedRealtime(),direct)) {
            cancelCurrent()
            return null
        }
        current=null
        val http=DefaultHttpDataSource.Factory().setDefaultRequestProperties(
            mapOf("X-Emby-Token" to account.token,"Authorization" to old.authorization))
        // Read-only: only the bounded initial 2 MiB are cached, never the film.
        val factory=CacheDataSource.Factory().setCache(c).setUpstreamDataSourceFactory(http)
            .setCacheWriteDataSinkFactory(null).setFlags(CacheDataSource.FLAG_IGNORE_CACHE_ON_ERROR)
        Log.i("VelarisPerf","preload hit")
        return Ready(ticket.cacheKey,factory)
    }
}
