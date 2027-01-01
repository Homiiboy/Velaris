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

/**
 * Passive checkpoint filter, used only for progress persistence and for
 * retaining an explicit resume/seek intent when a source has to be opened
 * for independent reasons (lifecycle, user action or actual source error).
 *
 * A rejected sample means "do not write this position to Jellyfin", never
 * "pause", "correct", "restart" or "hide controls". Media3 owns playback.
 *
 * The protection is temporary. Once the viewer has watched SETTLE_PLAYED_MS
 * from the actual position, that position is the progress to save; otherwise
 * one unreachable target would discard the progress of the whole title.
 */
internal class TvPlaybackCheckpoint {
    var itemId: String = ""
        private set
    var confirmedMs: Long? = null
        private set
    var pendingMs: Long? = null
        private set
    private var requestedAt = 0L
    private var nearbySince: Long? = null
    private var adjustedMs: Long? = null
    private var zeroResetSeen = false
    private var mismatchPlayedMs = 0L
    private var lastPlayingAt: Long? = null

    /** For an explicitly requested reopen/retry; not a playback position. */
    val resumeMs: Long get() = pendingMs ?: confirmedMs ?: 0L

    fun prepare(id: String, startMs: Long, now: Long) {
        if (itemId != id) {
            itemId = id
            confirmedMs = null
        }
        request(startMs,now)
    }

    /** Record what the user/player was asked to do, without issuing a seek. */
    fun request(positionMs: Long, now: Long) {
        pendingMs = positionMs.coerceAtLeast(0L)
        requestedAt = now
        nearbySince = null
        adjustedMs = null
        zeroResetSeen = false
        mismatchPlayedMs = 0L
        lastPlayingAt = null
    }

    /** Accept normal Media3 keyframe adjustments; never bless a reset to zero
     * for a real nonzero resume or jump. */
    fun noteAdjustment(positionMs:Long) {
        val expected = pendingMs ?: return
        if(positionMs >= 0L && abs(positionMs-expected)<=8_000L &&
            !(expected>=1_000L && positionMs<=250L))
            adjustedMs=positionMs
    }

    /** True means the observed position can be used in a progress report.
     * False only withholds that report and never changes playback behavior. */
    fun acceptSample(actualMs: Long, readyAndRendered: Boolean, now: Long,
                     playing: Boolean = false): Boolean {
        if (!readyAndRendered || actualMs < 0L) {
            nearbySince = null
            lastPlayingAt = null
            return false
        }
        val expected = pendingMs
        if (expected != null) {
            val reset = expected >= 1_000L && actualMs <= 250L
            if (reset) zeroResetSeen=true
            val goal = adjustedMs ?: expected
            val nearTarget = abs(actualMs-goal)<=1_500L
            val advancing = playing && actualMs >= goal &&
                actualMs-goal <= (now-requestedAt).coerceIn(0L,12_000L)+1_500L
            // A nearby landing can be valid even without a separate
            // adjustment event; require sustained ready-state proximity.
            val withinNearby = !zeroResetSeen && abs(actualMs-expected)<=4_000L
            val safeNearby=if(withinNearby) {
                val since=nearbySince ?: now.also{nearbySince=it}
                now-since>=750L
            } else {
                nearbySince=null
                false
            }
            // Count observed playback only: not pauses, buffering or gaps.
            if (playing) {
                lastPlayingAt?.let { mismatchPlayedMs += (now-it).coerceIn(0L,MAX_SAMPLE_GAP_MS) }
                lastPlayingAt = now
            } else lastPlayingAt = null
            val settled = mismatchPlayedMs >= SETTLE_PLAYED_MS
            if (settled || !reset && (nearTarget || advancing && !zeroResetSeen || safeNearby)) {
                pendingMs=null
                nearbySince=null
                adjustedMs=null
                zeroResetSeen=false
                confirmedMs=actualMs
                return true
            }
            return false
        }
        val prior = confirmedMs
        if (prior != null && prior-actualMs>2_000L) {
            // An unrequested timeline reset cannot erase a stored checkpoint.
            request(prior,now)
            zeroResetSeen=actualMs<=250L
            return false
        }
        confirmedMs=actualMs
        return true
    }

    companion object {
        const val SETTLE_PLAYED_MS = 30_000L
        private const val MAX_SAMPLE_GAP_MS = 1_000L
    }
}
