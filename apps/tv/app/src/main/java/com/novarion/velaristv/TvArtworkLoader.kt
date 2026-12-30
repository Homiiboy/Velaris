package com.novarion.velaristv

import android.app.Activity
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Outline
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.LruCache
import android.view.View
import android.view.ViewOutlineProvider
import android.view.ViewTreeObserver
import android.widget.ImageView
import java.io.File
import java.lang.ref.WeakReference
import java.net.HttpURLConnection
import java.net.URL
import java.util.WeakHashMap
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Main-thread demand scheduler, bounded background downloads/decode and
 * server/account-scoped memory + disk cache. No view is populated after its
 * request is superseded or its account is changed.
 */
internal class TvArtworkLoader(private val activity: Activity,
                               private val session: () -> TvCatalogSession,
                               private val animations: () -> Boolean) {
    private data class Demand(val session: TvCatalogSession, val id: String, val type: String,
                              val width: Int, val fallback: (() -> Unit)?) { var completed = false; var attempts=0 }
    private data class Subscriber(val view: WeakReference<ImageView>, val demand: Demand)
    private val workers = Executors.newFixedThreadPool(3)
    private val handler = Handler(Looper.getMainLooper())
    private val cacheKb = ((Runtime.getRuntime().maxMemory()/1024L)/8L).coerceIn(8L*1024L, 40L*1024L).toInt()
    private val cache = object : LruCache<String, Bitmap>(cacheKb) {
        override fun sizeOf(key: String, value: Bitmap) = (value.byteCount/1024).coerceAtLeast(1)
    }
    private val directory = File(activity.cacheDir, "velaris-artwork-v2")
    private val demands = WeakHashMap<ImageView, Demand>()
    private val registered = WeakHashMap<ImageView, WeakReference<Demand>>()
    private val pending = mutableMapOf<String, MutableList<Subscriber>>()
    private val absent = mutableMapOf<String, Long>()
    private val pruneRunning = AtomicBoolean(false)
    @Volatile private var lastPrune = -60_000L
    private val maxPending = 9
    @Volatile private var closed = false
    private var scanScheduled = false
    private val scanTask = Runnable { scanScheduled = false; scan() }
    private val decor get() = activity.window.decorView
    private val scrollListener = ViewTreeObserver.OnScrollChangedListener { schedule() }
    private val layoutListener = ViewTreeObserver.OnGlobalLayoutListener { schedule() }

    fun start() {
        decor.viewTreeObserver.addOnGlobalLayoutListener(layoutListener)
        decor.viewTreeObserver.addOnScrollChangedListener(scrollListener)
        // Migrate away from the previous unbounded, unscoped image filenames.
        workers.execute {
            activity.cacheDir.listFiles()?.filter { it.isFile && it.name.matches(Regex("img_[a-f0-9]+\\.jpg")) }
                ?.forEach { it.delete() }
            prune()
        }
    }

    fun request(view: ImageView, id: String, type: String, width: Int, fallback: (() -> Unit)? = null) {
        val account = session()
        if(closed || id.isBlank() || account.server.isBlank() || account.token.isBlank()) {
            fallback?.invoke()
            return
        }
        val demand = Demand(account, id, type, width, fallback)
        registered[view] = WeakReference(demand)
        if (fallback == null) {
            view.clipToOutline = true
            view.outlineProvider = object : ViewOutlineProvider() {
                override fun getOutline(v: View, outline: Outline) {
                    outline.setRoundRect(0, 0, v.width.coerceAtLeast(1), v.height.coerceAtLeast(1),
                        10f * activity.resources.displayMetrics.density)
                }
            }
        }
        val listener = object : View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(v: View) {
                if(registered[view]?.get() === demand && !closed && !demand.completed) {
                    demands[view] = demand
                    schedule()
                }
            }
            override fun onViewDetachedFromWindow(v: View) {
                if(demands[view] === demand) demands.remove(view)
            }
        }
        view.addOnAttachStateChangeListener(listener)
        if(view.isAttachedToWindow) { demands[view] = demand; schedule() }
    }

    private fun schedule() {
        if (!closed && !scanScheduled && demands.isNotEmpty()) {
            scanScheduled = true
            handler.postDelayed(scanTask, 35L)
        }
    }

    private fun scan() {
        if (closed) return
        val current = session()
        val point = IntArray(2)
        val sw = decor.width
        val sh = decor.height
        val eligible = demands.entries.mapNotNull { (view, demand) ->
            if (!view.isAttachedToWindow || registered[view]?.get() !== demand || demand.session != current)
                return@mapNotNull null
            view.getLocationInWindow(point)
            val distance = TvPerformancePolicy.viewportDistance(point[0], point[1], view.width, view.height, sw, sh)
                ?: return@mapNotNull null
            Triple(view, demand, if(view.hasFocus()) -1 else distance)
        }.sortedBy { it.third }
        for((view, demand, _) in eligible) {
            val width = TvPerformancePolicy.artworkWidth(demand.width, view.width)
            val quality = if(demand.fallback == null) 82 else 92
            val key = "${demand.session.scope}:${demand.id}:${demand.type}:$width:$quality"
            val bitmap = cache.get(key)
            val negative = absent[key]?.let { SystemClock.elapsedRealtime() - it < 60_000 } == true
            if (bitmap != null || negative) {
                demands.remove(view)
                apply(view, demand, bitmap, false)
            } else if (pending.containsKey(key)) {
                demands.remove(view)
                pending.getValue(key).add(Subscriber(WeakReference(view), demand))
            } else if (pending.size < maxPending) {
                demands.remove(view)
                pending[key] = mutableListOf(Subscriber(WeakReference(view), demand))
                workers.execute { fetch(key, demand, width, quality) }
            }
        }
        demands.entries.removeAll { (view, demand) -> !view.isAttachedToWindow || demand.session != current }
    }

    private fun fetch(key: String, demand: Demand, width: Int, quality: Int) {
        var bitmap: Bitmap? = null
        var missing = false
        try {
            if (closed) return
            directory.mkdirs()
            val disk = File(directory, TvPerformancePolicy.digest(key) + ".img")
            if(disk.isFile && System.currentTimeMillis() - disk.lastModified() < 7L*24*60*60*1000) {
                val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeFile(disk.absolutePath,bounds)
                if(bounds.outWidth > 0 && bounds.outHeight > 0) {
                    var sample = 1
                    while(bounds.outWidth.toLong()*bounds.outHeight/(sample.toLong()*sample) > 4_000_000L)sample *= 2
                    bitmap = BitmapFactory.decodeFile(disk.absolutePath,BitmapFactory.Options().apply { inSampleSize=sample })
                }
                if (bitmap == null) disk.delete()
            } else if(disk.exists()) disk.delete()
            if(bitmap == null && !closed) {
                val conn = URL("${demand.session.server}/Items/${demand.id}/Images/${demand.type}?maxWidth=$width&quality=$quality")
                    .openConnection() as HttpURLConnection
                try {
                    conn.instanceFollowRedirects = false
                    conn.connectTimeout = 4500
                    conn.readTimeout = 7000
                    conn.setRequestProperty("X-Emby-Token", demand.session.token)
                    val status = conn.responseCode
                    if(status in 200..299) {
                        // Never accept an unlimited download into memory.
                        val bytes = conn.inputStream.use { input ->
                            val out = java.io.ByteArrayOutputStream()
                            val buffer = ByteArray(16*1024)
                            while(true) {
                                val n = input.read(buffer)
                                if(n < 0) break
                                if(out.size() + n > 8*1024*1024) throw IllegalStateException("Artwork exceeds limit")
                                out.write(buffer,0,n)
                            }
                            out.toByteArray()
                        }
                        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                        BitmapFactory.decodeByteArray(bytes,0,bytes.size,bounds)
                        if(bounds.outWidth > 0 && bounds.outHeight > 0) {
                            var sample = 1
                            while(bounds.outWidth.toLong()*bounds.outHeight/(sample.toLong()*sample) > 4_000_000L)
                                sample *= 2
                            bitmap = BitmapFactory.decodeByteArray(bytes,0,bytes.size,
                                BitmapFactory.Options().apply { inSampleSize = sample })
                        }
                        if(bitmap != null && !closed) {
                            val temp = File.createTempFile("art_", ".tmp", directory)
                            try { temp.writeBytes(bytes); if(!temp.renameTo(disk)) temp.delete() }
                            finally { if(temp.exists()) temp.delete() }
                        }
                    } else missing = status == 404 || status == 410
                } finally { conn.disconnect() }
            }
            if(bitmap != null && !closed) cache.put(key,bitmap)
        } catch (_: Exception) { /* Artwork is optional; a title fallback is still usable. */ }
        finally {
            if(!closed) handler.post {
                val subscribers = pending.remove(key).orEmpty()
                if(missing) {
                    if(absent.size >= 128) absent.clear()
                    absent[key] = SystemClock.elapsedRealtime()
                }
                subscribers.forEach { subscriber ->
                    subscriber.view.get()?.let { view ->
                        val demand=subscriber.demand
                        if(bitmap==null && !missing && demand.fallback==null && demand.attempts++<1){
                            handler.postDelayed({
                                if(!closed && view.isAttachedToWindow && registered[view]?.get()===demand && demand.session==session()){
                                    demands[view]=demand;schedule()
                                }
                            },750L)
                        } else apply(view,demand,bitmap,true)
                    }
                }
                schedule()
            }
            if(!closed) prune()
        }
    }

    private fun apply(view: ImageView, demand: Demand, bitmap: Bitmap?, animate: Boolean) {
        if(closed || !view.isAttachedToWindow || registered[view]?.get() !== demand || demand.session != session()) return
        if(bitmap == null) {
            if(!demand.completed){demand.completed=true;demand.fallback?.invoke()}
            return
        }
        demand.completed=true
        view.animate().cancel()
        view.setImageBitmap(bitmap)
        if(demand.fallback != null) view.visibility = View.VISIBLE
        if(animate && animations() && view.isShown) {
            view.alpha = 0f
            view.animate().alpha(1f).setDuration(180).start()
        } else view.alpha = 1f
    }

    private fun prune() {
        if(SystemClock.elapsedRealtime()-lastPrune < 15_000L || !pruneRunning.compareAndSet(false,true)) return
        lastPrune=SystemClock.elapsedRealtime()
        try {
            val files = directory.listFiles()?.filter { it.name.endsWith(".img") }?.sortedBy { it.lastModified() }.orEmpty()
            var total = files.sumOf { it.length() }
            val now = System.currentTimeMillis()
            for(file in files) {
                if(total <= 160L*1024*1024 && now - file.lastModified() <= 7L*24*60*60*1000) continue
                val size = file.length()
                if(file.delete()) total -= size
            }
        } finally { pruneRunning.set(false) }
    }

    fun trim(critical: Boolean) { if(critical) cache.evictAll() else cache.trimToSize(cacheKb/2) }
    fun close() {
        closed = true
        handler.removeCallbacksAndMessages(null)
        val observer = decor.viewTreeObserver
        if(observer.isAlive) { observer.removeOnGlobalLayoutListener(layoutListener); observer.removeOnScrollChangedListener(scrollListener) }
        demands.clear(); registered.clear(); pending.clear(); absent.clear()
        cache.evictAll()
        workers.shutdownNow()
    }
}
