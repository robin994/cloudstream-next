package com.lagradost.cloudstream3.ui.search

import com.lagradost.cloudstream3.AnimeSearchResponse
import com.lagradost.cloudstream3.MovieSearchResponse
import com.lagradost.cloudstream3.SearchResponse
import com.lagradost.cloudstream3.TvSeriesSearchResponse
import com.lagradost.cloudstream3.TvType
import java.text.Normalizer
import java.util.Locale

/** Local, conservative identity matching. Provider IDs and URLs are not global IDs. */
object SearchIdentity {
    private val whitespace = Regex("\\s+")
    private val groupable = setOf(TvType.Movie, TvType.TvSeries, TvType.AsianDrama,
        TvType.Anime, TvType.AnimeMovie, TvType.OVA, TvType.Cartoon, TvType.Documentary)

    fun title(value: String): String = Normalizer.normalize(value, Normalizer.Form.NFKC)
        .lowercase(Locale.ROOT).replace('\u2019', '\'').replace('\u2013', '-').replace('\u2014', '-')
        .trim().replace(whitespace, " ")

    fun year(item: SearchResponse): Int? = when (item) {
        is MovieSearchResponse -> item.year
        is TvSeriesSearchResponse -> item.year
        is AnimeSearchResponse -> item.year
        else -> null
    }?.takeIf { it > 0 }

    fun key(item: SearchResponse): String? {
        val name = title(item.name)
        if (name.isBlank() || item.type !in groupable) return null
        // Unknown-year results are not merged with known-year results. No fuzzy matching,
        // no stripping season/part numbers, no matching films to series.
        return "${item.type}|${year(item) ?: "?"}|$name"
    }

    fun sameTitle(a: String, b: String, aType: TvType?, bType: TvType?, aYear: Int?, bYear: Int?): Boolean =
        aType != null && aType == bType && title(a).isNotBlank() && title(a) == title(b) &&
            (aYear == null || bYear == null || aYear == bYear)
}

data class SearchSourceRef(val apiName: String, val url: String, val title: String, val year: Int?) {
    companion object {
        fun from(item: SearchResponse) = SearchSourceRef(item.apiName, item.url, item.name, SearchIdentity.year(item))
    }
}

data class SearchGroup(val key: String, val items: List<SearchResponse>) {
    val primary get() = items.first()
    val sources get() = items.map(SearchSourceRef::from)
}

object SearchGroups {
    private fun sourceGroup(item: SearchResponse) = SearchGroup("source:${item.apiName.length}:${item.apiName}:${item.url}", listOf(item))

    fun build(items: List<SearchResponse>, merge: Boolean = true): List<SearchGroup> {
        val unique = items.distinctBy { it.apiName to it.url }
        if (!merge) return unique.map(::sourceGroup)
        // Normalize each result once; check ambiguous provider groups once per key.
        val keyed = unique.map { it to SearchIdentity.key(it) }
        val candidates = keyed.mapNotNull { (item, key) -> key?.let { it to item } }.groupBy({ it.first }, { it.second })
            .filterValues { matches ->
                val sources = HashSet<String>(matches.size)
                matches.all { sources.add(it.apiName) }
            }
        val emitted = mutableSetOf<String>()
        return keyed.mapNotNull { (item, key) ->
            val matches = candidates[key]
            // A provider with multiple entries for the same key is ambiguous (editions, seasons).
            // Keep every result rather than guessing which entry matches another source.
            if (key != null && matches != null) {
                if (emitted.add(key)) SearchGroup("title:$key", matches) else null
            } else sourceGroup(item)
        }
    }

    fun columns(widthPx: Int, minimumCellPx: Int): Int =
        (widthPx.coerceAtLeast(0) / minimumCellPx.coerceAtLeast(1)).coerceAtLeast(1)
}
