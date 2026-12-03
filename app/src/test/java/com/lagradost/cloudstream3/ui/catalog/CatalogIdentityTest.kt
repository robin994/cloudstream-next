package com.lagradost.cloudstream3.ui.catalog

import com.lagradost.cloudstream3.MainAPI
import com.lagradost.cloudstream3.newMovieSearchResponse
import com.lagradost.cloudstream3.newTvSeriesSearchResponse
import com.lagradost.cloudstream3.tracking.TrackingKind
import com.lagradost.cloudstream3.tracking.TrackingTitle
import org.junit.Assert.*
import org.junit.Test

class CatalogIdentityTest {
    private val source = object : MainAPI() { override var name = "test" }
    private fun title(name: String, year: Int?, ids: Map<String, String> = emptyMap()) =
        TrackingTitle(name, TrackingKind.MOVIE, year, ids)

    @Test fun lookupDoesNotConfuseRemakesOrSeries() {
        val target = title("A Film", 2024)
        assertTrue(CatalogIdentity.candidate(target, source.newMovieSearchResponse(" a film ", "movie", fix = false) { year = 2024 }))
        assertFalse(CatalogIdentity.candidate(target, source.newMovieSearchResponse("A Film", "old", fix = false) { year = 2000 }))
        assertFalse(CatalogIdentity.candidate(target, source.newTvSeriesSearchResponse("A Film", "series", fix = false) { year = 2024 }))
        assertFalse(CatalogIdentity.candidate(target, source.newMovieSearchResponse("A Film 2", "sequel", fix = false) { year = 2024 }))
    }
    @Test fun sharedExternalIdsMatchAcrossMetadataServices() {
        assertTrue(CatalogIdentity.same(title("Title", 2024, mapOf("imdb" to "tt1", "trakt" to "10")), title("Localized title", 2024, mapOf("imdb" to "tt1", "tmdb" to "20"))))
        assertFalse(CatalogIdentity.same(title("Title", 2024, mapOf("imdb" to "tt1")), title("Title", 2024, mapOf("imdb" to "tt2"))))
        assertFalse(CatalogIdentity.same(title("Title", 2024), title("Title", 2000)))
    }
}
