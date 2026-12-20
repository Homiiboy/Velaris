package com.novarion.velaristv

import java.text.Normalizer
import java.util.Locale

/** Match Jellyfin library names without depending on the UI language or punctuation. */
internal object TvLibraryPolicy {
    private fun normalize(value: String): String =
        Normalizer.normalize(value.lowercase(Locale.ROOT), Normalizer.Form.NFD)
            .replace(Regex("[\\u0300-\\u036f]"), "")
            .replace(Regex("[^a-z0-9]"), "")

    private val aliases = mapOf(
        "Serien" to setOf("serien", "series", "tvshows", "shows", "tvseries"),
        "Anime" to setOf("anime", "animes", "animeserien", "animeseries"),
        "Anime Filme" to setOf("animemovies", "animefilme", "animefilms"),
        "Filme" to setOf("filme", "movies", "movie"),
        "Animation" to setOf("animation", "animations", "animationsfilme"),
        "Cartoons" to setOf("cartoons", "cartoon", "zeichentrick", "zeichentrickfilme")
    )

    fun matchesLibrary(section: String, name: String): Boolean =
        normalize(name) in aliases[section].orEmpty()

    private val animeTags = setOf("anime", "animes", "japaneseanimation")
    private val cartoonTags = setOf("cartoon", "cartoons", "zeichentrick")
    private val animationTags = setOf("animation", "animations", "animationsfilm")

    /** Dedicated libraries take precedence over general genre labels. */
    fun belongsTo(section: String, id: String, genres: List<String>, memberships: Map<String, Set<String>>): Boolean {
        val tags = genres.map(::normalize).toSet()
        val anime = id in memberships["Anime"].orEmpty() ||
            id in memberships["Anime Filme"].orEmpty() || tags.any { it in animeTags }
        val cartoon = id in memberships["Cartoons"].orEmpty() || tags.any { it in cartoonTags }
        val animation = id in memberships["Animation"].orEmpty() || tags.any { it in animationTags }
        return when(section) {
            "Serien", "Filme" -> !anime && !cartoon && !animation
            "Cartoons" -> !anime
            "Animation" -> !anime && !cartoon
            else -> true
        }
    }
}
