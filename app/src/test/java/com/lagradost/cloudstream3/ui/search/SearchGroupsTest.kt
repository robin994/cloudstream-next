package com.lagradost.cloudstream3.ui.search

import com.lagradost.cloudstream3.MainAPI
import com.lagradost.cloudstream3.DubStatus
import com.lagradost.cloudstream3.TvType
import com.lagradost.cloudstream3.newAnimeSearchResponse
import com.lagradost.cloudstream3.newMovieSearchResponse
import com.lagradost.cloudstream3.newTvSeriesSearchResponse
import com.lagradost.cloudstream3.ui.result.ACTION_PLAY_EPISODE_IN_PLAYER
import com.lagradost.cloudstream3.ui.result.SourcePlaybackRequest
import org.junit.Assert.*
import org.junit.Test

class SearchGroupsTest {
    private val a = object : MainAPI() { override var name = "A" }
    private val b = object : MainAPI() { override var name = "B" }
    @Test fun mergesExactMatchesWithoutLosingProviderLinks() {
        val first = a.newMovieSearchResponse("A Film", "a-film", fix = false) { year = 2024 }
        val second = b.newMovieSearchResponse("  A  FILM ", "b-film", fix = false) { year = 2024 }
        val groups = SearchGroups.build(listOf(first, second, first))
        assertEquals(1, groups.size)
        assertEquals(listOf("A", "B"), groups.single().sources.map { it.apiName })
        assertEquals(listOf("a-film", "b-film"), groups.single().sources.map { it.url })
        assertEquals(2, SearchGroups.build(listOf(first, second), merge = false).size)
    }
    @Test fun doesNotMergeRemakesSeasonsOrDifferentTypes() {
        val titles = listOf(
            a.newMovieSearchResponse("Title", "a", fix = false) { year = 2000 },
            b.newMovieSearchResponse("Title", "b", fix = false) { year = 2024 },
            b.newTvSeriesSearchResponse("Title", "c", fix = false) { year = 2000 },
            a.newAnimeSearchResponse("Title Season 1", "d", fix = false),
            b.newAnimeSearchResponse("Title Season 2", "e", fix = false),
            a.newMovieSearchResponse("Title", "f", fix = false)
        )
        assertEquals(6, SearchGroups.build(titles).size)
    }
    @Test fun ambiguousProviderEditionsRemainSeparate() {
        val one = a.newAnimeSearchResponse("Title", "a", fix = false)
        val two = a.newAnimeSearchResponse("Title", "b", fix = false)
        val three = b.newAnimeSearchResponse("Title", "c", fix = false)
        assertEquals(3, SearchGroups.build(listOf(one, two, three)).size)
        assertEquals(1, SearchGroups.build(listOf(one, three)).size)
    }
    @Test fun manyProvidersPreserveInterleavedPriorityAndAmbiguousEditions() {
        val providers = (0 until 20).map { number -> object : MainAPI() { override var name = "Fixture $number" } }
        val items = (0 until 100).flatMap { title -> providers.map { source ->
            source.newMovieSearchResponse("Film $title", "film-$title", fix = false) { year = 2024 }
        } }
        val groups = SearchGroups.build(items)
        assertEquals(100, groups.size)
        assertEquals((0 until 100).map { "Film $it" }, groups.map { it.primary.name })
        assertTrue(groups.all { group -> group.items.size == 20 && group.sources.map { it.apiName } == providers.map { it.name } })
        val ambiguous = providers.first().newMovieSearchResponse("Film 0", "film-0-edition", fix = false) { year = 2024 }
        val withEdition = SearchGroups.build(items + ambiguous)
        assertEquals(120, withEdition.size)
        assertEquals(21, withEdition.count { it.primary.name == "Film 0" })
        assertEquals(2000, SearchGroups.build(items + items.first(), merge = false).size)
    }
    @Test fun columnsDependOnPaneWidthNotDeviceWidth() {
        assertEquals(1, SearchGroups.columns(80, 120))
        assertEquals(3, SearchGroups.columns(400, 120))
        assertEquals(5, SearchGroups.columns(600, 120))
        assertEquals(8, SearchGroups.columns(960, 120))
    }
    @Test fun playbackMatchingRequiresCorrectEpisodeSeasonAndAudio() {
        val request = SourcePlaybackRequest("Title", TvType.Anime, 2024, 2, 4, DubStatus.Subbed, ACTION_PLAY_EPISODE_IN_PLAYER)
        assertTrue(request.matchesTitle(" title ", TvType.Anime, 2024))
        assertFalse(request.matchesTitle("Title", TvType.Anime, 2023))
        assertFalse(request.matchesTitle("Title", TvType.Movie, 2024))
        assertTrue(request.matchesEpisode(2, 4, DubStatus.Subbed))
        assertFalse(request.matchesEpisode(1, 4, DubStatus.Subbed))
        assertFalse(request.matchesEpisode(2, 4, DubStatus.Dubbed))
        assertFalse(request.matchesEpisode(2, 5, DubStatus.Subbed))
    }
}
