package com.novarion.velaristv

import kotlin.math.abs

/** Jellyfin positions are 100-ns ticks; Media3 positions are milliseconds. */
internal object TvPlaybackRecoveryPolicy {
    const val TICKS_PER_MS = 10_000L
    const val REPORT_INTERVAL_MS = 10_000L
    const val CHECKPOINT_TTL_MS = 24 * 60 * 60 * 1000L

    data class Resume(val ticks: Long?, val playedAtMs: Long?, val played: Boolean = false)
    data class Checkpoint(val ticks: Long, val atMs: Long)

    fun ticks(ms: Long): Long = ms.coerceIn(0L, Long.MAX_VALUE / TICKS_PER_MS) * TICKS_PER_MS
    fun ms(ticks: Long): Long = ticks.coerceAtLeast(0L) / TICKS_PER_MS

    /** Do not use a local pending write from another profile or override a
     * more recent Jellyfin decision (including an intentional seek to zero). */
    fun resumeTicks(cardTicks: Long, cardAtMs: Long?, fresh: Resume?,
                    pending: Checkpoint?, nowMs: Long): Long {
        val knownServerTime = listOfNotNull(cardAtMs, fresh?.playedAtMs).maxOrNull()
        if (pending != null && pending.ticks >= 0L &&
            nowMs - pending.atMs in 0L..CHECKPOINT_TTL_MS &&
            (knownServerTime == null || pending.atMs > knownServerTime))
            return pending.ticks
        val remote = fresh?.ticks?.coerceAtLeast(0L)
        if (remote != null) {
            val remoteAt = fresh?.playedAtMs
            if(cardAtMs!=null && remoteAt!=null && remoteAt<cardAtMs)return cardTicks.coerceAtLeast(0L)
            if (remote > 0L || fresh?.played == true ||
                (remoteAt != null && cardAtMs != null && remoteAt > cardAtMs))
                return remote
            // A resume card had a real position; an empty/zero response with
            // no newer evidence must not silently erase that explicit intent.
            return cardTicks.coerceAtLeast(0L)
        }
        return cardTicks.coerceAtLeast(0L)
    }

    /** The Jellyfin VOD HLS manifest is an absolute timeline from zero.
     * Positive StartTimeTicks must not propagate into /hls1/... segment URLs. */
    fun fullTimelineUrl(url: String): String {
        if (!url.substringBefore('?').endsWith(".m3u8", ignoreCase = true) || '?' !in url)
            return url
        val path = url.substringBefore('?')
        val query = url.substringAfter('?').substringBefore('#')
        val suffix = if ('#' in url) "#" + url.substringAfter('#') else ""
        val fields = query.split('&').filter { it.isNotBlank() }
        val clean = fields.filterNot {
            it.substringBefore('=').equals("StartTimeTicks", ignoreCase = true) &&
                it.substringAfter('=', "0") != "0"
        }
        return path + (if (clean.isEmpty()) "" else "?" + clean.joinToString("&")) + suffix
    }

    fun jumpTarget(position: Long, duration: Long, forward: Boolean): Long {
        val pos = position.coerceAtLeast(0L)
        val delta = TvTransportPolicy.JUMP_STEP_MS
        val target = if (forward) pos.coerceAtMost(Long.MAX_VALUE - delta) + delta
            else (pos - delta).coerceAtLeast(0L)
        return if (duration > 0L) target.coerceAtMost(duration) else target
    }
}

/** Preserves a confirmed position separately from an unconfirmed seek/resume.
 * A later Media3 reset to the default position is not a user's seek to zero. */
internal class TvPlaybackPositionGuard {
    enum class Observation { WAIT, ACCEPT, RECOVER }
    var itemId: String = ""
        private set
    var confirmedMs: Long? = null
        private set
    var targetMs: Long? = null
        private set
    private var targetSince = 0L
    private var firstMismatchAt: Long? = null
    var recoveryAttempted = false
        private set
    val retryMs: Long get() = targetMs ?: confirmedMs ?: 0L

    fun prepare(id: String, startMs: Long, now: Long) {
        if (itemId != id) {
            itemId = id
            confirmedMs = null
            recoveryAttempted = false
        }
        targetMs = startMs.coerceAtLeast(0L)
        targetSince = now
        firstMismatchAt = null
    }

    fun seek(positionMs: Long, now: Long) {
        targetMs = positionMs.coerceAtLeast(0L)
        targetSince = now
        firstMismatchAt = null
        recoveryAttempted = false
    }

    fun markRecovery(): Boolean {
        if (recoveryAttempted) return false
        recoveryAttempted = true
        return true
    }

    /** Only a ready, decoded stream is allowed to confirm a new position.
     * Allow small seek/keyframe drift, but never accept a reset near zero for
     * a target well beyond the beginning. No recovery loop while buffering. */
    fun observe(actualMs: Long, readyAndRendered: Boolean, now: Long): Observation {
        val expected = targetMs
        if (!readyAndRendered || actualMs < 0L) {
            // A stalled seek must not leave the UI in an eternal buffering
            // state. Normal initial buffering gets a generous window.
            return if(expected!=null && now-targetSince>=30_000L) Observation.RECOVER else Observation.WAIT
        }
        if (expected != null) {
            val nearTarget = abs(actualMs - expected) <= 500L
            val advancedNormally = actualMs >= expected &&
                actualMs - expected <= (now - targetSince).coerceIn(0L, 3_000L) + 1_500L
            val reset = expected >= 1_000L && actualMs <= 250L
            if (!reset && (nearTarget || advancedNormally)) {
                targetMs = null
                firstMismatchAt = null
                confirmedMs = actualMs
                return Observation.ACCEPT
            }
            val mismatchAt = firstMismatchAt ?: now.also { firstMismatchAt = it }
            return if (now - mismatchAt >= 1_500L) Observation.RECOVER else Observation.WAIT
        }
        val prior = confirmedMs
        if (prior != null && prior-actualMs>2_000L) {
            targetMs = prior
            targetSince = now
            firstMismatchAt = now
            // One recovery per user-initiated position; repeated unexplained
            // discontinuities must stop rather than loop endlessly.
            return Observation.WAIT
        }
        confirmedMs = actualMs
        return Observation.ACCEPT
    }
}
