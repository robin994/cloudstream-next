package com.lagradost.cloudstream3.ui.search

import com.lagradost.cloudstream3.TvType
import com.lagradost.cloudstream3.tracking.TrackingKind
import org.junit.Assert.*
import org.junit.Test

class SearchFiltersTest {
    private val eligible = mapOf("Film" to setOf(TvType.Movie), "Anime" to setOf(TvType.Anime), "Series" to setOf(TvType.TvSeries))
    @Test fun defaultIncludesAllSourcesAndCatalog() {
        val filter = SearchFilters()
        assertEquals(eligible.keys, filter.providers(eligible))
        assertTrue(filter.includeCatalog(eligible))
        assertTrue(filter.acceptsCatalog(TrackingKind.MOVIE))
    }
    @Test fun classicProviderSelectionIsAppliedAndCatalogIsExcluded() {
        val filter = SearchFilters(selectedProviders = setOf("Film"))
        assertEquals(setOf("Film"), filter.providers(eligible))
        assertFalse(filter.includeCatalog(eligible))
    }
    @Test fun typesRestrictProvidersAndMetadata() {
        val filter = SearchFilters(types = setOf(TvType.Movie))
        assertEquals(setOf("Film"), filter.providers(eligible))
        assertTrue(filter.acceptsCatalog(TrackingKind.MOVIE))
        assertFalse(filter.acceptsCatalog(TrackingKind.SHOW))
        val anime = SearchFilters(types = setOf(TvType.Anime, TvType.OVA, TvType.AnimeMovie))
        assertTrue(anime.acceptsCatalog(TrackingKind.ANIME))
        assertFalse(anime.acceptsCatalog(TrackingKind.MOVIE))
        assertFalse(anime.acceptsCatalog(TrackingKind.SHOW))
    }
    @Test fun emptySelectionNeverFallsBackToAll() {
        assertTrue(SearchFilters(selectedProviders=emptySet()).providers(eligible).isEmpty())
        assertFalse(SearchFilters(selectedProviders=emptySet()).includeCatalog(eligible))
        assertTrue(SearchFilters(types=emptySet()).providers(eligible).isEmpty())
        assertFalse(SearchFilters(types=emptySet()).includeCatalog(eligible))
    }
    @Test fun selectingAllKeepsNewlyInstalledSourcesEligible() {
        val types = eligible.values.flatten().toSet()
        val filter = SearchFilters.fromDialog(eligible.keys, types, eligible.keys, types)
        assertEquals(SearchFilters(), filter)
        assertEquals(eligible.keys + "New", filter.providers(eligible + ("New" to setOf(TvType.Movie))))
    }
}
