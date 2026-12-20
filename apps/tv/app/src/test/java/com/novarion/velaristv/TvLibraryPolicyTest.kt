package com.novarion.velaristv

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TvLibraryPolicyTest {
    @Test fun matchesDedicatedLibraries() {
        assertTrue(TvLibraryPolicy.matchesLibrary("Serien", "TV Shows"))
        assertTrue(TvLibraryPolicy.matchesLibrary("Anime", "Anime-Serien"))
        assertFalse(TvLibraryPolicy.matchesLibrary("Serien", "Anime Serien"))
        assertFalse(TvLibraryPolicy.matchesLibrary("Anime", "Anime Filme"))
    }

    @Test fun excludesAnimeByLibraryOrExplicitGenre() {
        assertFalse(TvLibraryPolicy.isRegularSeries("a", emptyList(), setOf("a")))
        assertFalse(TvLibraryPolicy.isRegularSeries("b", listOf("Action", "Anime"), emptySet()))
        assertFalse(TvLibraryPolicy.isRegularSeries("c", listOf("Japanese Animation"), emptySet()))
        assertTrue(TvLibraryPolicy.isRegularSeries("d", listOf("Animation", "Comedy"), setOf("a")))
        assertTrue(TvLibraryPolicy.isRegularSeries("e", emptyList(), emptySet()))
    }
}
