package com.novarion.velaristv

import android.content.Context
import android.provider.Settings
import android.util.Log
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.util.UUID
import java.util.ArrayDeque
import java.util.concurrent.Executors

/** Use exactly the device identity that was used to authenticate with Jellyfin. */
internal object TvPlaybackDevice {
    @Synchronized fun id(context: Context): String {
        val prefs = context.getSharedPreferences("velaris_tv", Context.MODE_PRIVATE)
        return Settings.Secure.getString(context.contentResolver, Settings.Secure.ANDROID_ID)
            ?.takeIf { it.isNotBlank() }?.let { "velaris-tv-$it" }
            ?: prefs.getString("device_id", null) ?: UUID.randomUUID().toString().also {
                prefs.edit().putString("device_id", it).apply()
            }
    }
}

internal data class TvNegotiatedPlayback(val itemId: String, val url: String,
    val sourceId: String, val playSessionId: String, val method: String,
    val mediaInfo: String, val infinite: Boolean, val runtimeMs:Long?=null,
    val externalSubtitles:List<TvSubtitlePolicy.External> = emptyList())

/** One process-wide ordered reporter. The Activity can close before the final
 * network write completes. Queued progress for the same session is coalesced;
 * Playing/Stopped ordering and item/source/session identities are preserved.
 * Store only the outstanding acknowledged-or-pending position, never a token. */
internal object TvPlaybackReporter {
    private data class Event(val server: String, val authorization: String,
        val endpoint: String, val body: String, val context: Context,
        val key: String, val stamp: String, val session: String)

    private val worker = Executors.newSingleThreadExecutor()
    private val queue = ArrayDeque<Event>()
    private var draining = false

    private fun prefs(context: Context) =
        context.getSharedPreferences("velaris_tv_pending_progress", Context.MODE_PRIVATE)
    private fun key(account: TvCatalogSession, id: String) =
        TvPerformancePolicy.digest(listOf(account.server.trimEnd('/'), account.user, id).joinToString("\u0000"))

    @Synchronized fun pending(context: Context, account: TvCatalogSession,
                              id: String): TvPlaybackRecoveryPolicy.Checkpoint? {
        return runCatching {
            val key = key(account, id)
            val record = JSONObject(prefs(context).getString(key, null) ?: return null)
            val at = record.optLong("at", 0L)
            if (System.currentTimeMillis() - at !in 0L..TvPlaybackRecoveryPolicy.CHECKPOINT_TTL_MS) {
                prefs(context).edit().remove(key).apply()
                return null
            }
            TvPlaybackRecoveryPolicy.Checkpoint(record.getLong("ticks"), at)
        }.getOrNull()
    }

    fun pendingPlayedAt(context:Context,account:TvCatalogSession,ids:List<String>):Map<String,Long> {
        val snapshot=prefs(context).all
        if(snapshot.isEmpty())return emptyMap()
        val now=System.currentTimeMillis()
        return ids.mapNotNull{id->
            val stored=snapshot[key(account,id)] as? String ?: return@mapNotNull null
            val at=runCatching{JSONObject(stored).optLong("at",0L)}.getOrDefault(0L)
            if(now-at in 0L..TvPlaybackRecoveryPolicy.CHECKPOINT_TTL_MS)id to at else null
        }.toMap()
    }

    @Synchronized fun send(context: Context, account: TvCatalogSession, auth: String,
                           source: TvNegotiatedPlayback, kind: String, positionMs: Long,
                           paused: Boolean, seekable: Boolean, eventSession: String) {
        val app = context.applicationContext
        val key = key(account, source.itemId)
        val stamp = UUID.randomUUID().toString()
        val at = System.currentTimeMillis()
        val ticks = TvPlaybackRecoveryPolicy.ticks(positionMs)
        val preferences = prefs(app)
        val edit = preferences.edit()
        // Bound and expire entries from offline playback.
        val entries = preferences.all.mapNotNull { (k, v) ->
            val t = runCatching { JSONObject(v as String).optLong("at", 0L) }.getOrDefault(0L)
            if (at - t !in 0L..TvPlaybackRecoveryPolicy.CHECKPOINT_TTL_MS) { edit.remove(k); null }
            else k to t
        }.filter { it.first != key }.sortedByDescending { it.second }
        entries.drop(63).forEach { edit.remove(it.first) }
        edit.putString(key, JSONObject().put("ticks", ticks).put("at", at).put("stamp", stamp).toString()).apply()
        val payload = JSONObject()
            .put("ItemId", source.itemId).put("PositionTicks", ticks)
            .put("IsPaused", paused).put("CanSeek", seekable).put("PlayMethod", source.method)
        if (source.sourceId.isNotBlank()) payload.put("MediaSourceId", source.sourceId)
        if (source.playSessionId.isNotBlank()) payload.put("PlaySessionId", source.playSessionId)
        val path = when (kind) {
            "Playing" -> "/Sessions/Playing"
            "Stopped" -> "/Sessions/Playing/Stopped"
            else -> "/Sessions/Playing/Progress"
        }
        if (path.endsWith("/Progress") || path.endsWith("/Stopped")) {
            queue.removeIf { it.session == eventSession && it.endpoint.endsWith("/Progress") }
        }
        queue.add(Event(account.server.trimEnd('/'), auth, path, payload.toString(), app, key, stamp, eventSession))
        if (!draining) {
            draining = true
            worker.execute { drain() }
        }
    }

    private fun drain() {
        while (true) {
            val event = synchronized(this) {
                if (queue.isEmpty()) { draining = false; return }
                queue.removeFirst()
            }
            val success = deliver(event)
            if (success) synchronized(this) {
                val store = prefs(event.context)
                val latest = runCatching { JSONObject(store.getString(event.key, null) ?: "{}") }.getOrNull()
                // An older HTTP acknowledgement cannot remove a newer local checkpoint.
                if (latest?.optString("stamp") == event.stamp) store.edit().remove(event.key).apply()
            }
        }
    }

    private fun deliver(event: Event): Boolean = try {
        val c = URL(event.server + event.endpoint).openConnection() as HttpURLConnection
        try {
            c.instanceFollowRedirects=false
            c.requestMethod = "POST"
            c.doOutput = true
            c.connectTimeout = 5_000
            c.readTimeout = 6_000
            c.setRequestProperty("Content-Type", "application/json")
            c.setRequestProperty("Authorization", event.authorization)
            c.outputStream.use { it.write(event.body.toByteArray(Charsets.UTF_8)) }
            val ok = c.responseCode in 200..299
            if (!ok) Log.w("VelarisPlayback", "Progress report HTTP ${c.responseCode}; checkpoint retained")
            ok
        } finally { c.disconnect() }
    } catch (_: Exception) {
        Log.w("VelarisPlayback", "Progress report unavailable; checkpoint retained")
        false
    }
}
