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

    @Test fun separatesDedicatedCategories() {
        val folders=mapOf(
            "Anime" to setOf("anime"),
            "Anime Filme" to setOf("animeMovie"),
            "Cartoons" to setOf("cartoon"),
            "Animation" to setOf("animation")
        )
        for(id in listOf("anime","animeMovie","cartoon","animation")) {
            assertFalse(TvLibraryPolicy.belongsTo("Serien",id,emptyList(),folders))
            assertFalse(TvLibraryPolicy.belongsTo("Filme",id,emptyList(),folders))
        }
        assertFalse(TvLibraryPolicy.belongsTo("Cartoons","anime",emptyList(),folders))
        assertFalse(TvLibraryPolicy.belongsTo("Animation","cartoon",emptyList(),folders))
        assertTrue(TvLibraryPolicy.belongsTo("Cartoons","cartoon",listOf("Animation"),folders))
        assertTrue(TvLibraryPolicy.belongsTo("Animation","animation",emptyList(),folders))
        assertTrue(TvLibraryPolicy.belongsTo("Serien","live",listOf("Drama"),folders))
    }

    @Test fun recognizesExplicitTagsWithoutFolderMembership() {
        assertFalse(TvLibraryPolicy.belongsTo("Serien","a",listOf("Action","Anime"),emptyMap()))
        assertFalse(TvLibraryPolicy.belongsTo("Animation","a",listOf("Japanese Animation"),emptyMap()))
        assertFalse(TvLibraryPolicy.belongsTo("Animation","b",listOf("Cartoon"),emptyMap()))
        assertTrue(TvLibraryPolicy.belongsTo("Cartoons","b",listOf("Cartoon","Animation"),emptyMap()))
    }
}
