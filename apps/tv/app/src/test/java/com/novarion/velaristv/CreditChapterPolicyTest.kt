package com.novarion.velaristv

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import com.novarion.velaristv.CreditChapterPolicy.Kind
import com.novarion.velaristv.CreditChapterPolicy.Chapter
import com.novarion.velaristv.CreditChapterPolicy.Item

class CreditChapterPolicyTest {
    private val id = "ba3cd74ffba345c68a3a99de3743de56"
    private val duration = 7_350_000L
    private val credits = 6_930_000L
    private val mid = 7_030_000L
    private val midEnd = 7_078_000L
    private val post = 7_280_000L
    private val postEnd = 7_322_000L
    private val chapters = listOf(
        Chapter(0L, "Chapter 1"), Chapter(credits, "End Credits"), Chapter(mid, "Mid-credit scene"),
        Chapter(midEnd, "Abspann"), Chapter(post, "Szene nach dem Abspann"), Chapter(postEnd, "Credits")
    )

    private fun spans(chapters: List<Chapter> = this.chapters, runtime: Long? = duration) =
        CreditChapterPolicy.spans(Item(id, "Movie", runtime, chapters), duration)

    private fun decide(position: Long, chapters: List<Chapter> = this.chapters,
                       outro: PlaybackSegmentPolicy.Segment? = null) =
        CreditChapterPolicy.decide(position, spans(chapters), outro)

    @Test fun exactSourceAndTickConversion() {
        val raw = JSONObject().put("Id", "ba3cd74f-fba3-45c6-8a3a-99de3743de56")
            .put("Type", "Movie").put("RunTimeTicks", duration * 10_000L)
            .put("Chapters", JSONArray().put(JSONObject().put("Name", "Mid Credits")
                .put("StartPositionTicks", mid * 10_000L)))
        val parsed = CreditChapterPolicy.parseItem(raw, id)!!
        assertEquals(duration, parsed.runtimeMs)
        assertEquals(listOf(Chapter(mid, "Mid Credits")), parsed.chapters)
        assertNull(CreditChapterPolicy.parseItem(raw, "aa3cd74ffba345c68a3a99de3743de56"))
        assertNull(CreditChapterPolicy.parseItem(raw, "other"))
    }

    @Test fun explicitNamesOnly() {
        for (name in listOf("MidCreditsScene", "MID-CREDIT SCENE", "Kapitel 13 – Szene während des Abspanns"))
            assertEquals(name, Kind.MID, CreditChapterPolicy.classify(name))
        for (name in listOf("Post Credits", "PostCreditsScene", "After the Credits Scene", "Szene nach dem Abspann"))
            assertEquals(name, Kind.POST, CreditChapterPolicy.classify(name))
        assertEquals(Kind.CREDITS, CreditChapterPolicy.classify("Chapter 29: End Credits"))
        for (name in listOf("Opening Credits", "Chapter 29", "A battle after the credits roll", ""))
            assertEquals(name, Kind.OTHER, CreditChapterPolicy.classify(name))
    }

    @Test fun twoBonusScenesHaveSeparateExactJumps() {
        assertNull(decide(credits - 1).jump)
        assertEquals(mid, decide(credits).jump!!.startMs)
        assertEquals(Kind.MID, decide(credits).jump!!.kind)
        assertTrue(decide(mid).insideScene)
        assertNull(decide(midEnd - 1).jump)
        assertEquals(post, decide(midEnd).jump!!.startMs)
        assertEquals(Kind.POST, decide(midEnd).jump!!.kind)
        assertTrue(decide(post).insideScene)
        assertNull(decide(postEnd).jump)
        assertFalse(decide(postEnd).protectsScene)
    }

    @Test fun genericChaptersDoNotInventScene() {
        val generic = listOf(Chapter(credits, "End Credits"), Chapter(mid, "Chapter 29"))
        assertNull(decide(credits, generic).jump)
        assertFalse(decide(credits, generic).protectsScene)
    }

    @Test fun broadOutroDoesNotCrossUnknownChapter() {
        val outro = PlaybackSegmentPolicy.Segment(PlaybackSegmentPolicy.Kind.OUTRO, credits, duration)
        val unknown = listOf(Chapter(credits, "Chapter 28"), Chapter(credits + 5_000, "Chapter 29"),
            Chapter(mid, "Mid Credits"))
        assertNull(decide(credits, unknown, outro).jump)
        assertEquals(mid, decide(credits + 5_000, unknown, outro).jump!!.startMs)
        assertNull(decide(mid, unknown, outro).jump)
    }

    @Test fun typedOutroCanEstablishCurrentCreditsButNotBeyondEnd() {
        val list = listOf(Chapter(credits, "Chapter 28"), Chapter(mid, "Mid Credits"))
        val outro = PlaybackSegmentPolicy.Segment(PlaybackSegmentPolicy.Kind.OUTRO, credits, duration)
        assertNull(decide(credits, list).jump)
        assertEquals(mid, decide(credits, list, outro).jump!!.startMs)
        assertNull(decide(credits, list, outro.copy(endMs = mid - 1)).jump)
    }

    @Test fun detectsSkippedSceneIntersections() {
        val spans = spans()
        assertTrue(CreditChapterPolicy.intersectsScene(credits, duration, spans))
        assertFalse(CreditChapterPolicy.intersectsScene(credits, mid, spans))
        assertTrue(CreditChapterPolicy.intersectsScene(mid, midEnd, spans))
        assertFalse(CreditChapterPolicy.intersectsScene(midEnd, post, spans))
    }

    @Test fun rejectsDifferentCutsAndOutOfBoundsMarkers() {
        assertTrue(spans(runtime = duration + 5_001L).isEmpty())
        assertFalse(CreditChapterPolicy.runtimeMatches(Item(id, "Movie", duration + 5_001, chapters), duration))
        assertTrue(spans(chapters = listOf(Chapter(-1, "Mid Credits"), Chapter(duration, "Post Credits"))).isEmpty())
        assertFalse(spans(chapters = listOf(Chapter(100, "Post Credits"))).any { it.kind.isScene })
    }

    @Test fun sceneWinsOverDuplicateCreditsAndEndsAtUnclassifiedChapter() {
        val list = listOf(Chapter(credits, "Credits"), Chapter(mid, "Credits"), Chapter(mid, "Mid Credits"),
            Chapter(midEnd, "Chapter 30"), Chapter(post, "Post Credits"))
        assertTrue(decide(mid, list).insideScene)
        assertFalse(decide(midEnd, list).insideScene)
        assertNull(decide(midEnd, list).jump)
        assertTrue(decide(duration - 1, list).insideScene)
    }

    @Test fun chapterFallbackUsesExactBoundariesAndServerWinsOnOverlap() {
        val item = Item(id, "Episode", 1_200_000, listOf(
            Chapter(0, "Rückblick"), Chapter(24_000, "Intro"), Chapter(88_000, "Chapter 3"),
            Chapter(1_050_000, "Vorschau"), Chapter(1_080_000, "Abspann")))
        val fallback = CreditChapterPolicy.chapterSegments(item, 1_200_000)
        assertEquals(4, fallback.size)
        assertEquals(24_000L, fallback.first().endMs)
        assertEquals(88_000L, fallback[1].endMs)
        assertEquals(1_080_000L, fallback[2].endMs)
        val server = listOf(PlaybackSegmentPolicy.Segment(PlaybackSegmentPolicy.Kind.INTRO, 25_000, 89_000))
        val merged = CreditChapterPolicy.mergeSegments(server, fallback)
        assertEquals(4, merged.size)
        assertEquals(89_000L, PlaybackSegmentPolicy.active(30_000, merged)[PlaybackSegmentPolicy.Kind.INTRO]!!.endMs)
        assertTrue(PlaybackSegmentPolicy.nextOffer(1_051_000, 1_200_000, merged, true, false, true).visible)
        assertFalse(PlaybackSegmentPolicy.nextOffer(1_051_000, 1_200_000, merged, true, false, true).countdownSeconds != null)
    }

    @Test fun safeMarginsAtCommonTvResolutions() {
        for ((w, h) in listOf(1280 to 720, 1920 to 1080, 3840 to 2160)) {
            val inset = CreditChapterPolicy.actionInsets(w, h, h / 540f)
            assertTrue(inset.rightPx >= w * .05)
            assertTrue(inset.bottomPx >= h * .21)
            assertTrue(inset.maxWidthPx + 2 * inset.rightPx <= w)
        }
    }
}
