package com.lagradost.cloudstream3.ui.catalog

import com.lagradost.cloudstream3.DubStatus
import com.lagradost.cloudstream3.MainAPI
import com.lagradost.cloudstream3.TvType
import com.lagradost.cloudstream3.newMovieLoadResponse
import com.lagradost.cloudstream3.tracking.TrackingKind
import com.lagradost.cloudstream3.tracking.TrackingTitle
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class CatalogPlaybackTest {
    private val source = object : MainAPI() { override var name = "Fixture" }
    private val title = TrackingTitle("Fixture film", TrackingKind.MOVIE, 2024, mapOf("imdb" to "tt1234567"))

    @Test fun primaryThenPinnedThenRemainingSources() {
        assertEquals(listOf("C", "B", "A", "D"), CatalogPlaybackPreferences.order(listOf("D", "A", "B", "C"), "C", listOf("B", "C", "disabled")))
        assertEquals(listOf("B", "A"), CatalogPlaybackPreferences.order(listOf("A", "B"), "uninstalled", listOf("B")))
        assertTrue(CatalogPlaybackPreferences.order(emptyList(), "A", listOf("B")).isEmpty())
    }

    @Test fun cursorNeverLoopsAndNewEpisodesRestartAtPrimary() {
        val cursor = CatalogFallbackCursor(first = 1, count = 3, firstOffset = 2)
        assertEquals(1, cursor.index(2))
        assertTrue(cursor.advance(2)); assertEquals(2, cursor.index(2))
        assertFalse(cursor.advance(2)); assertFalse(cursor.hasNext(2))
        cursor.exhaust(2); assertFalse(cursor.hasNext(2))
        assertEquals(0, cursor.index(3)); assertTrue(cursor.advance(3)); assertEquals(1, cursor.index(3))
        assertEquals(3, cursor.index(2))
    }

    @Test fun loadedPageMustMatchIdentityAndNotBeComingSoon() = runBlocking {
        val page = source.newMovieLoadResponse("Fixture film", "https://example.test/movie", TvType.Movie, "fixture") { year = 2024 }
        assertTrue(CatalogPlaybackMatch.title(title, page, null))
        page.year = 2000
        assertFalse(CatalogPlaybackMatch.title(title, page, 2024))
        page.year = null
        assertFalse(CatalogPlaybackMatch.title(title, page, null))
        assertTrue(CatalogPlaybackMatch.title(title, page, 2024))
        page.syncData["imdb"] = "tt9999999"
        assertFalse(CatalogPlaybackMatch.title(title, page, 2024))
        page.syncData["imdb"] = "tt1234567"
        page.name = "Localized film"
        assertTrue(CatalogPlaybackMatch.title(title, page, null))
        page.comingSoon = true
        assertFalse(CatalogPlaybackMatch.title(title, page, 2024))
    }

    @Test fun fallbackNeverChangesChosenSeasonEpisodeOrAudio() {
        val coords = CatalogCoordinates(2, 4, DubStatus.Subbed)
        assertTrue(CatalogPlaybackMatch.coordinate(coords, 2, 4, DubStatus.Subbed))
        assertFalse(CatalogPlaybackMatch.coordinate(coords, 1, 4, DubStatus.Subbed))
        assertFalse(CatalogPlaybackMatch.coordinate(coords, 2, 5, DubStatus.Subbed))
        assertFalse(CatalogPlaybackMatch.coordinate(coords, 2, 4, DubStatus.Dubbed))
        assertFalse(CatalogPlaybackMatch.coordinate(coords, 2, 4, DubStatus.None))
        assertTrue(CatalogPlaybackMatch.coordinate(CatalogCoordinates(1, 1), null, 1, DubStatus.None))
    }
}
