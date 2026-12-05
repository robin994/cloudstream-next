package com.lagradost.cloudstream3.ui.catalog

import com.lagradost.cloudstream3.tracking.CatalogEpisode

/** Use real source coordinates, not list indices or a guessed contiguous numbering. */
internal class EpisodePages(items: List<CatalogEpisode>, val season: Int, size: Int = 10) {
    val episodes = items.filter { it.season == season }.distinctBy { it.episode }.sortedBy { it.episode }
    val pages = episodes.chunked(size.coerceAtLeast(1))
    fun pageOf(number: Int): Int? = pages.indexOfFirst { page -> page.any { it.episode == number } }.takeIf { it >= 0 }
    fun range(page: Int): IntRange? = pages.getOrNull(page)?.let { it.first().episode..it.last().episode }
}
