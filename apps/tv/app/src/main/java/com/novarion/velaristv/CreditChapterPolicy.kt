package com.novarion.velaristv

import java.text.Normalizer
import java.util.Locale
import kotlin.math.abs
import org.json.JSONObject

/**
 * Jellyfin has typed Intro/Outro segments, but no dedicated bonus-scene type.
 * Chapter names are explicit evidence; generic chapter numbers are not.
 * ChapterInfo.StartPositionTicks is a 100-ns tick count (not seconds).
 */
internal object CreditChapterPolicy {
    enum class Kind(val actionLabel: String = "") {
        CREDITS, MID("Zur Mid-Credit-Szene"), POST("Zur Post-Credit-Szene"),
        BONUS("Zur Bonus-Szene"), OTHER;
        val isScene get() = this == MID || this == POST || this == BONUS
    }

    data class Chapter(val startMs: Long, val name: String)
    data class Item(val id: String, val itemType: String, val runtimeMs: Long?, val chapters: List<Chapter>)
    data class Span(val kind: Kind, val startMs: Long, val endMs: Long)
    data class Decision(val jump: Span?, val insideScene: Boolean, val sceneAhead: Boolean) {
        val protectsScene: Boolean get() = insideScene || sceneAhead
    }

    private val idPattern = Regex("^[0-9a-f]{32}$")
    fun normalizeId(value: String): String? =
        value.trim().lowercase(Locale.ROOT).replace("-", "").takeIf { idPattern.matches(it) }

    fun sameId(left: String, right: String): Boolean =
        normalizeId(left)?.let { it == normalizeId(right) } == true

    /** Validate the DTO's identity; never apply chapters from a different cut. */
    fun parseItem(dto: JSONObject, expectedSourceId: String): Item? {
        val id = dto.optString("Id")
        if (!sameId(id, expectedSourceId)) return null
        val runtime = dto.optLong("RunTimeTicks", -1L).takeIf { it >= 10_000L }?.div(10_000L)
        val raw = dto.optJSONArray("Chapters")
        val chapters = if (raw == null) emptyList() else (0 until raw.length()).mapNotNull { index ->
            val x = raw.optJSONObject(index) ?: return@mapNotNull null
            val ticks = x.optLong("StartPositionTicks", -1L)
            if (ticks < 0L) null else Chapter(ticks / 10_000L, x.optString("Name", ""))
        }
        return Item(id, dto.optString("Type"), runtime, chapters)
    }

    private fun normalize(value: String): String =
        Normalizer.normalize(value.lowercase(Locale.ROOT), Normalizer.Form.NFD)
            .replace(Regex("[\\u0300-\\u036f]"), "")
            .replace(Regex("[^a-z0-9]+"), " ").trim()
            .replace(Regex("^(?:chapter|kapitel) +[0-9]+ +"), "")
            .replace(Regex("^(?:[0-9]+) +"), "")
            .replace(Regex(" +(?:part|teil|scene|szene)? *[0-9]+$"), "").trim()

    fun classify(name: String): Kind {
        val n = normalize(name)
        // Do not substring-match arbitrary plot/chapter titles containing "credits".
        return when {
            n.matches(Regex("mid *credits?(?: *(?:scene|szene|sequence))?")) ||
                n in setOf("midcredits", "midcredit", "scene during credits", "scene during the credits",
                    "scene in credits", "scene in the credits", "szene im abspann", "szene wahrend des abspanns",
                    "mid credit szene", "mid credits szene", "zwischenszene im abspann",
                    "mi generique") -> Kind.MID
            n.matches(Regex("post *credits?(?: *(?:scene|szene|sequence))?")) ||
                n in setOf("after credits", "after the credits", "after credits scene", "after the credits scene",
                    "scene after credits", "scene after the credits", "szene nach dem abspann",
                    "szene nach abspann", "post generique", "apres le generique") -> Kind.POST
            n in setOf("credit scene", "credits scene", "credit szene", "credits szene",
                "abspannszene", "abspann szene", "stinger", "credit stinger", "credits stinger") -> Kind.BONUS
            n in setOf("credits", "credit", "end credits", "end credit", "ending credits", "closing credits",
                "final credits", "roll credits", "outro", "abspann", "end abspann", "end abspann credits",
                "endabspann", "nachspann", "generique de fin") -> Kind.CREDITS
            else -> Kind.OTHER
        }
    }

    /**
     * Construct bounded ranges using EVERY chapter boundary, including unnamed chapters.
     * Scene names win over a conflicting credits label at the same timestamp.
     * Reject a mismatching runtime (e.g. theatrical cut vs. extended cut).
     */
    fun runtimeMatches(item: Item?, actualDurationMs: Long): Boolean =
        actualDurationMs > 0L && (item?.runtimeMs?.let { abs(it - actualDurationMs) <= 5_000L } ?: true)

    fun spans(item: Item?, actualDurationMs: Long): List<Span> {
        if (item == null || !runtimeMatches(item, actualDurationMs)) return emptyList()
        val byPosition = item.chapters
            .filter { it.startMs in 0L until actualDurationMs }
            .groupBy { it.startMs }.toSortedMap()
        val starts = byPosition.keys.toList()
        return starts.mapIndexed { i, start ->
            val kinds = byPosition.getValue(start).map { classify(it.name) }.toSet()
            val sceneKinds = kinds.filter { it.isScene }
            val kind = when {
                // A mislabeled opening teaser is not an end-credit scene.
                start < actualDurationMs / 2 -> Kind.OTHER
                sceneKinds.size > 1 -> Kind.BONUS
                sceneKinds.size == 1 -> sceneKinds.first()
                Kind.CREDITS in kinds && Kind.OTHER !in kinds -> Kind.CREDITS
                else -> Kind.OTHER
            }
            Span(kind, start, starts.getOrNull(i+1) ?: actualDurationMs)
        }
    }

    /** Explicit chapter names can fill missing server MediaSegments. Unlike a
     * guessed duration, the next chapter supplies a verified skip endpoint. */
    fun chapterSegments(item: Item?, actualDurationMs: Long): List<PlaybackSegmentPolicy.Segment> {
        if (item == null || !runtimeMatches(item, actualDurationMs)) return emptyList()
        val byPosition = item.chapters.filter { it.startMs in 0L until actualDurationMs }
            .groupBy { it.startMs }.toSortedMap()
        val starts = byPosition.keys.toList()
        return starts.mapIndexedNotNull { i, start ->
            val names = byPosition.getValue(start).map { it.name }
            if (names.any { classify(it).isScene }) return@mapIndexedNotNull null
            val kinds = names.mapNotNull { name ->
                when (normalize(name)) {
                    "recap", "previously on", "previously", "ruckblick", "zusammenfassung" -> PlaybackSegmentPolicy.Kind.RECAP
                    "intro", "opening", "opening credits", "vorspann", "titelvorspann" -> PlaybackSegmentPolicy.Kind.INTRO
                    "preview", "next episode preview", "next time", "vorschau", "vorschau nachste folge" -> PlaybackSegmentPolicy.Kind.PREVIEW
                    "outro" -> PlaybackSegmentPolicy.Kind.OUTRO
                    else -> if (classify(name) == Kind.CREDITS) PlaybackSegmentPolicy.Kind.OUTRO else null
                }
            }.distinct()
            val kind = kinds.singleOrNull() ?: return@mapIndexedNotNull null
            val end = starts.getOrNull(i+1) ?: if (kind == PlaybackSegmentPolicy.Kind.OUTRO ||
                kind == PlaybackSegmentPolicy.Kind.PREVIEW) actualDurationMs else return@mapIndexedNotNull null
            // Do not mistake a mislabeled late chapter for the opening.
            if ((kind == PlaybackSegmentPolicy.Kind.INTRO || kind == PlaybackSegmentPolicy.Kind.RECAP) &&
                start >= actualDurationMs / 2) return@mapIndexedNotNull null
            if (end <= start) null else PlaybackSegmentPolicy.Segment(kind, start, end)
        }
    }

    fun mergeSegments(server: List<PlaybackSegmentPolicy.Segment>,
                      chapters: List<PlaybackSegmentPolicy.Segment>): List<PlaybackSegmentPolicy.Segment> =
        server + chapters.filter { chapter ->
            server.none { it.kind == chapter.kind && it.startMs < chapter.endMs && chapter.startMs < it.endMs }
        }

    /**
     * Offer ONLY the next explicitly named scene, never a later one.
     * A chapter named Credits is sufficient; a typed Outro can also establish
     * the current gap as credits, but only up to the next chapter boundary.
     * Unknown/intervening chapters are not safe to jump across.
     */
    fun decide(positionMs: Long, spans: List<Span>, activeOutro: PlaybackSegmentPolicy.Segment?): Decision {
        val current = spans.firstOrNull { positionMs in it.startMs until it.endMs }
        val scene = spans.firstOrNull { it.kind.isScene && it.startMs > positionMs }
        val inside = current?.kind?.isScene == true
        if (inside || scene == null) return Decision(null, inside, scene != null)
        val between = spans.filter { it.startMs > positionMs && it.startMs < scene.startMs }
        val namedCredits = current?.kind == Kind.CREDITS && between.all { it.kind == Kind.CREDITS }
        // A broad Outro cannot justify skipping an unclassified later chapter.
        val segmentCredits = activeOutro?.let {
            positionMs in it.startMs until it.endMs && scene.startMs <= it.endMs && between.isEmpty()
        } == true
        return Decision(if (namedCredits || segmentCredits) scene else null, false, true)
    }

    fun intersectsScene(positionMs: Long, targetMs: Long, spans: List<Span>): Boolean =
        spans.any { it.kind.isScene && positionMs < it.endMs && targetMs > it.startMs }

    /** 6% horizontal overscan protection and a separate zone above transport controls. */
    data class ActionInsets(val rightPx: Int, val bottomPx: Int, val maxWidthPx: Int)
    fun actionInsets(widthPx: Int, heightPx: Int, density: Float): ActionInsets {
        val right = maxOf((24 * density).toInt(), (widthPx * .06f).toInt()).coerceAtMost(widthPx / 4)
        val bottom = maxOf((72 * density).toInt(), (heightPx * .22f).toInt()).coerceAtMost(heightPx * 3 / 10)
        return ActionInsets(right, bottom, minOf((320 * density).toInt(), widthPx - 2 * right).coerceAtLeast(1))
    }
}
