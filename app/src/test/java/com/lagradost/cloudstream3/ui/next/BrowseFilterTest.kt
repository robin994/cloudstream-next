package com.lagradost.cloudstream3.ui.next

import com.lagradost.cloudstream3.DubStatus
import com.lagradost.cloudstream3.MainAPI
import com.lagradost.cloudstream3.TvType
import com.lagradost.cloudstream3.newAnimeSearchResponse
import com.lagradost.cloudstream3.newLiveSearchResponse
import com.lagradost.cloudstream3.newMovieSearchResponse
import com.lagradost.cloudstream3.newTvSeriesSearchResponse
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class BrowseFilterTest {
    private val source = object : MainAPI() { override var name = "Test source" }
    private val film = source.newMovieSearchResponse("Film", "film", fix = false)
    private val series = source.newTvSeriesSearchResponse("Series", "series", fix = false)
    private val live = source.newLiveSearchResponse("Live", "live", fix = false)
    private val dub = source.newAnimeSearchResponse("Dub", "dub", fix = false) { dubStatus = mutableSetOf(DubStatus.Dubbed) }
    private val sub = source.newAnimeSearchResponse("Sub", "sub", fix = false) { dubStatus = mutableSetOf(DubStatus.Subbed) }
    private val both = source.newAnimeSearchResponse("Both", "both", TvType.AnimeMovie, fix = false) { dubStatus = mutableSetOf(DubStatus.Dubbed, DubStatus.Subbed) }
    private val unknown = source.newAnimeSearchResponse("Unknown", "unknown", fix = false)
    private val catalogue = listOf(film, series, live, dub, sub, both, unknown)

    @Test fun categoriesSeparateRealResponseTypes() {
        assertEquals(catalogue, BrowseFilter().apply(catalogue))
        assertEquals(listOf(film), BrowseFilter(BrowseCategory.MOVIES).apply(catalogue))
        assertEquals(listOf(series), BrowseFilter(BrowseCategory.SERIES).apply(catalogue))
        assertEquals(listOf(live), BrowseFilter(BrowseCategory.LIVE).apply(catalogue))
        assertEquals(listOf(dub, sub, both, unknown), BrowseFilter(BrowseCategory.ANIME).apply(catalogue))
    }
    @Test fun audioFilterRequiresEvidenceAndAcceptsBoth() {
        assertEquals(listOf(dub, both), BrowseFilter(BrowseCategory.ANIME, AnimeAudio.DUB).apply(catalogue))
        assertEquals(listOf(sub, both), BrowseFilter(BrowseCategory.ANIME, AnimeAudio.SUB).apply(catalogue))
        assertTrue(BrowseFilter(BrowseCategory.ANIME, AnimeAudio.DUB).matches(source.newAnimeSearchResponse("Episodes", "ep", fix = false) { episodes[DubStatus.Dubbed] = 2 }))
    }
    @Test fun categoriesReflectSourceCapabilities() {
        assertEquals(listOf(BrowseCategory.ANIME), BrowseCategory.available(setOf(TvType.Anime, TvType.OVA)))
        assertEquals(listOf(BrowseCategory.ALL, BrowseCategory.MOVIES, BrowseCategory.SERIES, BrowseCategory.DOCUMENTARIES), BrowseCategory.available(setOf(TvType.Movie, TvType.TvSeries, TvType.Documentary)))
        assertEquals(emptyList<BrowseCategory>(), BrowseCategory.available(emptySet()))
        assertEquals(BrowseFilter(BrowseCategory.MOVIES), BrowseFilter(BrowseCategory.ANIME, AnimeAudio.DUB).forSource(setOf(TvType.Movie)))
    }
    @Test fun scopeNeverWidensAnEmptySelection() {
        val eligible = setOf("a", "b")
        assertEquals(eligible, SearchScope.ALL.providers(eligible, "a", emptySet()))
        assertEquals(setOf("a"), SearchScope.CURRENT.providers(eligible, "a", setOf("b")))
        assertEquals(emptySet<String>(), SearchScope.CURRENT.providers(eligible, "missing", eligible))
        assertEquals(emptySet<String>(), SearchScope.CUSTOM.providers(eligible, "a", emptySet()))
    }
}
