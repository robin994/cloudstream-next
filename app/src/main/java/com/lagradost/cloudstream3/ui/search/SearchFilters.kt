package com.lagradost.cloudstream3.ui.search

import com.lagradost.cloudstream3.CloudStreamApp.Companion.getKey
import com.lagradost.cloudstream3.CloudStreamApp.Companion.setKey
import com.lagradost.cloudstream3.TvType
import com.lagradost.cloudstream3.tracking.TrackingKind

/** Null means unrestricted, including extensions installed later; an empty set is an explicit choice. */
internal data class SearchFilters(val selectedProviders: Set<String>? = null, val types: Set<TvType>? = null) {
    fun providers(eligible: Map<String, Set<TvType>>): Set<String> = eligible.filter { (name, supported) ->
        (selectedProviders == null || name in selectedProviders) && (types == null || supported.any { it in types })
    }.keys

    // Metadata is independent of video providers, and is included when not restricting to particular sources.
    fun includeCatalog(eligible: Map<String, Set<TvType>>): Boolean =
        types?.isEmpty() != true && (selectedProviders == null || (selectedProviders.isNotEmpty() && selectedProviders.containsAll(eligible.keys)))

    // Catalog kinds are coarser than source types. Do not label every movie as an anime movie
    // or every show as a cartoon/Asian drama when that specialized chip is selected.
    fun acceptsCatalog(kind: TrackingKind): Boolean = types == null || when (kind) {
        TrackingKind.MOVIE -> TvType.Movie in types
        TrackingKind.SHOW -> TvType.TvSeries in types
        TrackingKind.ANIME -> types.any { it in setOf(TvType.Anime, TvType.OVA, TvType.AnimeMovie) }
    }

    fun save(profile: String) {
        setKey("$profile/next_search_filter_selection", this)
    }

    companion object {
        fun load(profile: String): SearchFilters = getKey<SearchFilters>("$profile/next_search_filter_selection") ?: SearchFilters(
            selectedProviders = getKey<Array<String>>("$profile/search_pref_providers")?.toSet(),
            types = getKey<Array<String>>("$profile/search_pref_tags")?.mapNotNull { name -> TvType.entries.firstOrNull { it.name == name } }?.toSet(),
        )

        fun fromDialog(allNames: Set<String>, validTypes: Set<TvType>, providers: Set<String>, selectedTypes: Set<TvType>): SearchFilters = SearchFilters(
            selectedProviders = providers.toSet().takeUnless { it.containsAll(allNames) },
            types = selectedTypes.toSet().takeUnless { it.containsAll(validTypes) },
        )
    }
}
