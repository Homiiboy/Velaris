package com.novarion.velaristv

import android.net.Uri
import android.os.SystemClock
import android.util.Log
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.ByteArrayDataSource
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.TransferListener
import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.URL

/** External SRT is optional. Only our own authenticated, same-server SRT
 * endpoint is handled here. Film/HLS requests still use the original HTTP
 * data source, with its normal buffering and error handling. */
@UnstableApi
internal class TvOptionalSubtitleDataSource private constructor(
    private val factory:Factory
):DataSource {
    class Factory(private val upstream:DataSource.Factory,server:String,
                  private val headers:Map<String,String>):DataSource.Factory {
        private val serverUri=Uri.parse(server.trimEnd('/'))
        private val prefix=serverUri.encodedPath.orEmpty().trimEnd('/')+"/Videos/"
        private val route=Regex("[A-Za-z0-9_-]+/[A-Za-z0-9_-]+/Subtitles/[0-9]+/Stream\\.srt")
        private val cache=object:LinkedHashMap<String,ByteArray>(8,0.75f,true) {
            override fun removeEldestEntry(eldest:MutableMap.MutableEntry<String,ByteArray>?)=size>6
        }
        override fun createDataSource():DataSource=TvOptionalSubtitleDataSource(this)
        fun regular():DataSource=upstream.createDataSource()
        fun isSidecar(uri:Uri):Boolean =
            uri.scheme==serverUri.scheme && uri.host==serverUri.host && uri.port==serverUri.port &&
                uri.query==null && uri.encodedPath.orEmpty().startsWith(prefix) &&
                route.matches(uri.encodedPath.orEmpty().removePrefix(prefix))
        fun bytes(uri:Uri):ByteArray {
            val key=uri.toString()
            synchronized(cache){cache[key]?.let{return it}}
            val fetched=runCatching {
                val c=URL(key).openConnection() as HttpURLConnection
                try {
                    c.instanceFollowRedirects=false
                    c.connectTimeout=1800
                    c.readTimeout=1800
                    headers.forEach{(k,v)->c.setRequestProperty(k,v)}
                    check(c.responseCode in 200..299)
                    check(c.contentLengthLong<=MAX_BYTES)
                    val output=ByteArrayOutputStream()
                    val deadline=SystemClock.elapsedRealtime()+2500L
                    c.inputStream.use{input->
                        val buffer=ByteArray(8192)
                        while(true){
                            check(SystemClock.elapsedRealtime()<deadline)
                            val n=input.read(buffer)
                            if(n<0)break
                            check(output.size()+n<=MAX_BYTES)
                            output.write(buffer,0,n)
                        }
                    }
                    val result=output.toByteArray()
                    // Reject non-SRT error pages (an empty subtitle is harmless).
                    check(result.isEmpty() || result.toString(Charsets.UTF_8).contains("-->"))
                    result.takeIf{it.isNotEmpty()} ?: EMPTY
                } finally { c.disconnect() }
            }.getOrElse {
                // Never restart the video because an optional subtitle is missing.
                Log.w("VelarisPlayback","External SRT unavailable; continuing without its cues")
                EMPTY
            }
            synchronized(cache){cache[key]=fetched}
            return fetched
        }
        companion object {
            private const val MAX_BYTES=1_048_576L
            private val EMPTY="\n".toByteArray(Charsets.UTF_8)
        }
    }

    private val listeners=mutableListOf<TransferListener>()
    private var delegate:DataSource?=null
    override fun addTransferListener(transferListener:TransferListener) {
        if(transferListener !in listeners)listeners.add(transferListener)
        delegate?.addTransferListener(transferListener)
    }
    override fun open(dataSpec:DataSpec):Long {
        val source=if(factory.isSidecar(dataSpec.uri)) ByteArrayDataSource(factory.bytes(dataSpec.uri)) else factory.regular()
        delegate=source
        listeners.forEach{source.addTransferListener(it)}
        return source.open(dataSpec)
    }
    override fun read(buffer:ByteArray,offset:Int,length:Int):Int = checkNotNull(delegate).read(buffer,offset,length)
    override fun getUri():Uri?=delegate?.uri
    override fun getResponseHeaders():Map<String,List<String>> = delegate?.responseHeaders ?: emptyMap()
    override fun close() { try { delegate?.close() } finally { delegate=null } }
}
