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
    LIVE(setOf(TvType.Live)),
    CARTOONS(setOf(TvType.Cartoon)),
    DOCUMENTARIES(setOf(TvType.Documentary)),
    OTHER(setOf(TvType.Torrent, TvType.NSFW, TvType.Others, TvType.Music, TvType.AudioBook,
        TvType.CustomMedia, TvType.Audio, TvType.Podcast, TvType.Video));

    companion object {
        fun available(types: Collection<TvType>): List<BrowseCategory> {
            val supported = entries.filter { it != ALL && it.supports(types) }
            return if (supported.size > 1) listOf(ALL) + supported else supported
        }
        fun defaultFor(types: Collection<TvType>): BrowseCategory = available(types).firstOrNull() ?: ALL
    }

    fun supports(types: Collection<TvType>) = this == ALL || types.any(this.types::contains)
}

enum class AnimeAudio { ALL, DUB, SUB }

data class BrowseFilter(val category: BrowseCategory = BrowseCategory.ALL, val audio: AnimeAudio = AnimeAudio.ALL) {
    fun forSource(types: Collection<TvType>): BrowseFilter {
        val available = BrowseCategory.available(types)
        val normalized = if (category in available) category else BrowseCategory.defaultFor(types)
        return BrowseFilter(normalized, if (normalized == BrowseCategory.ANIME && category == normalized) audio else AnimeAudio.ALL)
    }

    fun matches(response: SearchResponse): Boolean {
        if (category != BrowseCategory.ALL && response.type !in category.types) return false
        if (category != BrowseCategory.ANIME || audio == AnimeAudio.ALL) return true
        val anime = response as? AnimeSearchResponse ?: return false
        val required = if (audio == AnimeAudio.DUB) DubStatus.Dubbed else DubStatus.Subbed
        return anime.dubStatus?.contains(required) == true || (anime.episodes[required] ?: 0) > 0
    }

    fun apply(items: List<SearchResponse>): List<SearchResponse> = if (category == BrowseCategory.ALL) items else items.filter(::matches)
}
