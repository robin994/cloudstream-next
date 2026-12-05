package com.lagradost.cloudstream3.ui.catalog

import com.lagradost.cloudstream3.tracking.CatalogEpisode

internal data class EpisodePagePosition(val season: Int, val page: Int)

/** Use real source coordinates, not list indices or a guessed contiguous numbering. */
internal class EpisodePages(private val items: List<CatalogEpisode>, val season: Int, private val size: Int = 10) {
    val episodes = items.filter { it.season == season }.distinctBy { it.episode }.sortedBy { it.episode }
    val pages = episodes.chunked(size.coerceAtLeast(1))
    fun pageOf(number: Int): Int? = pages.indexOfFirst { page -> page.any { it.episode == number } }.takeIf { it >= 0 }
    fun range(page: Int): IntRange? = pages.getOrNull(page)?.let { it.first().episode..it.last().episode }

    /** Page through the available seasons in their displayed order, without wrapping. */
    fun adjacent(page: Int, direction: Int): EpisodePagePosition? {
        if (page !in pages.indices || direction !in setOf(-1, 1)) return null
        val nextPage = page + direction
        if (nextPage in pages.indices) return EpisodePagePosition(season,nextPage)

        val nextSeason = if (direction > 0) {
            items.asSequence().map { it.season }.filter { it > season }.minOrNull()
        } else {
            items.asSequence().map { it.season }.filter { it < season }.maxOrNull()
        } ?: return null
        val destination = if (direction > 0) 0 else EpisodePages(items,nextSeason,size).pages.lastIndex
        return EpisodePagePosition(nextSeason,destination)
    }
}
