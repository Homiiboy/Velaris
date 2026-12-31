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

/** Native Media3 owns playback and every seek. This observer is deliberately
 * not a stream restart engine: it keeps unconfirmed positions out of Jellyfin
 * reports, tolerates decoder/keyframe adjustments, and can request at most one
 * in-place correction for a sustained, proven position mismatch. */
internal class TvPlaybackPositionGuard {
    enum class Observation { WAIT, ACCEPT, CORRECT, UNCONFIRMED }
    var itemId: String = ""
        private set
    var confirmedMs: Long? = null
        private set
    var targetMs: Long? = null
        private set
    private var targetSince = 0L
    private var firstMismatchAt: Long? = null
    private var adjustedMs: Long? = null
    private var zeroResetSeen = false
    var correctionAttempted = false
        private set
    val retryMs: Long get() = targetMs ?: confirmedMs ?: 0L

    private fun setTarget(positionMs: Long, now: Long) {
        targetMs = positionMs.coerceAtLeast(0L)
        targetSince = now
        firstMismatchAt = null
        adjustedMs = null
        zeroResetSeen = false
    }

    fun prepare(id: String, startMs: Long, now: Long) {
        if (itemId != id) {
            itemId = id
            confirmedMs = null
        }
        correctionAttempted = false
        setTarget(startMs,now)
    }

    fun seek(positionMs: Long, now: Long) {
        correctionAttempted = false
        setTarget(positionMs,now)
    }

    /** From Media3's explicit SEEK_ADJUSTMENT event, not an arbitrary time
     * reported while loading. Never bless a reset to zero for a real resume. */
    fun noteAdjustment(positionMs:Long) {
        val expected = targetMs ?: return
        if(positionMs >= 0L && abs(positionMs-expected)<=8_000L &&
            !(expected>=1_000L && positionMs<=250L))
            adjustedMs=positionMs
    }

    /** Same media item, URL, player, and Jellyfin session. Do not clear the
     * previous confirmed progress or the single correction budget. */
    fun markCorrection(now:Long): Boolean {
        val target=targetMs ?: return false
        if (correctionAttempted) return false
        correctionAttempted = true
        setTarget(target,now)
        return true
    }

    fun observe(actualMs: Long, readyAndRendered: Boolean, now: Long,
                playing: Boolean = false): Observation {
        val expected = targetMs
        if (!readyAndRendered || actualMs < 0L) {
            // Network/decoder buffering is Media3's responsibility. The old
            // 30s watchdog used to forcibly renegotiate even a valid stream.
            firstMismatchAt = null
            return Observation.WAIT
        }
        if (expected != null) {
            val reset = expected >= 1_000L && actualMs <= 250L
            if (reset) zeroResetSeen=true
            val goal = adjustedMs ?: expected
            val nearTarget = abs(actualMs-goal)<=1_500L
            val advancing = playing && actualMs >= goal &&
                actualMs-goal <= (now-targetSince).coerceIn(0L,12_000L)+1_500L
            val mismatchAt = firstMismatchAt ?: now.also { firstMismatchAt = it }
            // Some files settle at a nearby timestamp without delivering a
            // separate adjustment event. Report the actual settled position;
            // this is not a request for another seek or another stream.
            val safeNearby = !zeroResetSeen && now-mismatchAt>=750L &&
                abs(actualMs-expected)<=4_000L
            if (!reset && (nearTarget || advancing && !zeroResetSeen || safeNearby)) {
                targetMs = null
                firstMismatchAt = null
                adjustedMs = null
                zeroResetSeen = false
                correctionAttempted = false
                confirmedMs = actualMs
                return Observation.ACCEPT
            }
            // Require uninterrupted ready-state evidence. A genuine reset or
            // a persistent, far-away landing may need ONE native correction.
            val settledMismatchMs=if(zeroResetSeen)2_000L else 8_000L
            if(now-mismatchAt>=settledMismatchMs)
                return if(correctionAttempted) Observation.UNCONFIRMED else Observation.CORRECT
            return Observation.WAIT
        }
        val prior = confirmedMs
        if (prior != null && prior-actualMs>2_000L) {
            setTarget(prior,now)
            firstMismatchAt=now
            zeroResetSeen=actualMs<=250L
            return Observation.WAIT
        }
        confirmedMs = actualMs
        return Observation.ACCEPT
    }
}
