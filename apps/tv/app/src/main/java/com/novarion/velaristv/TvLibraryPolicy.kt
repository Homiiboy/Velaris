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

    fun isRegularSeries(id: String, genres: List<String>, animeIds: Set<String>): Boolean =
        id !in animeIds && genres.none { normalize(it) in setOf("anime", "animes", "japaneseanimation") }
}
