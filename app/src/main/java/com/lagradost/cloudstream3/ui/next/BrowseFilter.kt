package com.lagradost.cloudstream3.ui.next

import com.lagradost.cloudstream3.AnimeSearchResponse
import com.lagradost.cloudstream3.DubStatus
import com.lagradost.cloudstream3.SearchResponse
import com.lagradost.cloudstream3.TvType

/** Presentation filter over real extension results. Never infer unavailable audio metadata. */
enum class BrowseCategory(val types: Set<TvType>) {
    ALL(emptySet()),
    MOVIES(setOf(TvType.Movie)),
    SERIES(setOf(TvType.TvSeries, TvType.AsianDrama)),
    ANIME(setOf(TvType.Anime, TvType.AnimeMovie, TvType.OVA)),
    LIVE(setOf(TvType.Live));

    fun supports(types: Collection<TvType>) = this == ALL || types.any(this.types::contains)
}

enum class AnimeAudio { ALL, DUB, SUB }

data class BrowseFilter(val category: BrowseCategory = BrowseCategory.ALL, val audio: AnimeAudio = AnimeAudio.ALL) {
    fun matches(response: SearchResponse): Boolean {
        if (category != BrowseCategory.ALL && response.type !in category.types) return false
        if (category != BrowseCategory.ANIME || audio == AnimeAudio.ALL) return true
        val anime = response as? AnimeSearchResponse ?: return false
        val required = if (audio == AnimeAudio.DUB) DubStatus.Dubbed else DubStatus.Subbed
        return anime.dubStatus?.contains(required) == true || (anime.episodes[required] ?: 0) > 0
    }

    fun apply(items: List<SearchResponse>): List<SearchResponse> = if (category == BrowseCategory.ALL) items else items.filter(::matches)
}
