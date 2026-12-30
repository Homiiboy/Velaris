package com.novarion.velaristv

import java.security.MessageDigest

/** Only in-memory use of the raw session; cache filenames use its SHA-256 digest. */
internal data class TvCatalogSession(val server: String, val user: String, val token: String) {
    val scope: String by lazy { TvPerformancePolicy.digest(listOf(server, user, token).joinToString("\u0000")) }
}

internal object TvPerformancePolicy {
    val dependencies = linkedMapOf(
        "topTen" to setOf("topTen"), "resume" to setOf("resume"),
        "favorites" to setOf("favorites"), "because" to setOf("because"),
        "latest" to setOf("latest"), "recommended" to setOf("recommended"),
        "movieNight" to setOf("recommended"), "unwatched" to setOf("latest"),
        "upcoming" to setOf("latest"), "popular" to setOf("latest", "recommended"),
        "hiddenGems" to setOf("latest"), "short" to setOf("latest"),
        "action" to setOf("action"), "comedy" to setOf("comedy"),
        "scifi" to setOf("scifi"), "replay" to setOf("replay")
    )

    // Progress and user-modifiable lists are deliberately never reused from this cache.
    private val cacheable = setOf("latest", "recommended", "topTen", "action", "comedy", "scifi")
    fun canCache(query: String) = query in cacheable

    /** First screen and user-changing data get the first worker slots. */
    fun queryOrder(visibleRows: List<String>): List<String> {
        val needed = visibleRows.flatMap { dependencies[it].orEmpty() }.toSet() + setOf("latest", "recommended")
        return (listOf("latest", "resume", "recommended") +
            visibleRows.flatMap { dependencies[it].orEmpty() }).distinct().filter { it in needed }
    }

    fun readyRows(visibleRows: List<String>, completed: Set<String>, rendered: Set<String>) =
        visibleRows.filter { it !in rendered && dependencies[it]?.all { key -> key in completed } == true }

    fun digest(value: String): String = MessageDigest.getInstance("SHA-256")
        .digest(value.toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it.toInt() and 255) }

    /** Request sizes are bucketed to maximize cache sharing and avoid oversized posters. */
    fun artworkWidth(requested: Int, pixels: Int): Int {
        val max = requested.coerceIn(1, 1920)
        if (pixels <= 0) return max
        val target = minOf(max, (pixels.toLong() * 110 / 100).coerceAtLeast(1L).toInt())
        return minOf(max, listOf(160, 240, 320, 450, 640, 720, 960, 1280, 1600, 1920)
            .firstOrNull { it >= target } ?: 1920)
    }

    /** One nearby half-screen in each direction; visible/focused work takes precedence. */
    fun viewportDistance(x: Int, y: Int, w: Int, h: Int, screenW: Int, screenH: Int): Int? {
        if (w <= 0 || h <= 0 || screenW <= 0 || screenH <= 0) return null
        val dx = maxOf(0, -x-w, x-screenW)
        val dy = maxOf(0, -y-h, y-screenH)
        return if (dx <= screenW/2 && dy <= screenH/2) dx + dy else null
    }
}

/** Fixed-size, session-isolated, monotonic TTL cache. Callers must invalidate
 * after state mutations or playback. Successful empty lists are cacheable. */
internal class TvHomeCache<T>(private val clockMs: () -> Long, private val ttlMs: Long = 60_000L,
                             private val capacity: Int = 24) {
    private data class Entry<T>(val at: Long, val value: T)
    private val entries = LinkedHashMap<Pair<String, String>, Entry<T>>(16, .75f, true)
    @Synchronized fun get(scope: String, key: String): T? {
        if (!TvPerformancePolicy.canCache(key)) return null
        val entry = entries[scope to key] ?: return null
        if (clockMs() - entry.at !in 0L until ttlMs) {
            entries.remove(scope to key)
            return null
        }
        return entry.value
    }
    @Synchronized fun put(scope: String, key: String, value: T) {
        if (!TvPerformancePolicy.canCache(key)) return
        entries[scope to key] = Entry(clockMs(), value)
        while(entries.size > capacity) entries.remove(entries.keys.first())
    }
    @Synchronized fun clear() { entries.clear() }
}
