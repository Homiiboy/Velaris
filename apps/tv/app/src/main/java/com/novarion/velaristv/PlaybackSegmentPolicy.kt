package com.novarion.velaristv

import java.util.Locale

/** Pure, testable policy for Jellyfin's MediaSegments endpoint (ticks are 100 ns). */
internal object PlaybackSegmentPolicy {
    enum class Kind(val label: String, val autoPref: String?) {
        RECAP("Rückblick überspringen", "auto_skip_recap"),
        INTRO("Intro überspringen", "auto_skip_intro"),
        PREVIEW("Vorschau überspringen", null),
        OUTRO("Abspann überspringen", "auto_skip_credits")
    }

    data class Segment(val kind: Kind, val startMs: Long, val endMs: Long)
    data class NextOffer(val visible: Boolean, val countdownSeconds: Int? = null)

    fun fromTicks(type: String, startTicks: Long, endTicks: Long): Segment? {
        val kind = when (type.trim().lowercase(Locale.ROOT)) {
            "recap" -> Kind.RECAP
            "intro" -> Kind.INTRO
            "preview" -> Kind.PREVIEW
            "outro", "credits" -> Kind.OUTRO
            else -> return null
        }
        if (startTicks < 0 || endTicks <= startTicks) return null
        val start = startTicks / 10_000L
        val end = endTicks / 10_000L
        return if (end > start) Segment(kind, start, end) else null
    }

    /** At most one action per type. Prefer the longest matching segment if tags overlap. */
    fun active(positionMs: Long, segments: List<Segment>): Map<Kind, Segment> =
        segments.filter { positionMs in it.startMs until it.endMs }
            .groupBy { it.kind }
            .mapValues { (_, matching) -> matching.maxByOrNull { it.endMs }!! }

    /**
     * Offer the next episode at an annotated closing Preview/Outro as soon as it starts.
     * Earlier teaser segments are not an end-of-episode signal. Without a closing cue
     * at the current position, offer within the last minute (at most 10% of runtime).
     * The countdown always reflects actual time to the end, never the segment boundary.
     */
    fun nextOffer(positionMs: Long, durationMs: Long, segments: List<Segment>,
                  hasNext: Boolean, dismissed: Boolean, autoNext: Boolean): NextOffer {
        if (!hasNext || dismissed || durationMs <= 0 || positionMs !in 0L until durationMs)
            return NextOffer(false)
        val remaining = durationMs - positionMs
        val active = active(positionMs, segments)
        val closingCue = active.values.any {
            (it.kind == Kind.PREVIEW || it.kind == Kind.OUTRO) && it.startMs >= durationMs / 2
        }
        val fallbackWindow = minOf(60_000L, durationMs / 10)
        val earlySkip = active.containsKey(Kind.INTRO) || active.containsKey(Kind.RECAP)
        val visible = closingCue || (!earlySkip && remaining <= fallbackWindow)
        val countdown = if (visible && autoNext && remaining <= 10_000L)
            ((remaining + 999L) / 1000L).toInt() else null
        return NextOffer(visible, countdown)
    }

    /**
     * Automatic skipping and manual rewinding otherwise cancel each other out:
     * jumping back into an intro would immediately jump out of it again.
     * Segments entered by a backward seek stay exempt until playback leaves them.
     */
    class AutoSkipGate {
        private var rewound = false
        private var exempt: Set<Segment> = emptySet()

        fun onBackwardSeek() { rewound = true }
        fun onPosition(active: Collection<Segment>) {
            exempt = if (rewound) active.toSet() else exempt.intersect(active.toSet())
            rewound = false
        }
        fun allows(segment: Segment): Boolean = segment !in exempt
        fun reset() { rewound = false; exempt = emptySet() }
    }
}
