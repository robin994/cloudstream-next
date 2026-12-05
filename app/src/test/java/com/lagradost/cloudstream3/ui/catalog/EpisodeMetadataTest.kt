package com.lagradost.cloudstream3.ui.catalog

import com.lagradost.cloudstream3.tracking.CatalogEpisodeMetadata
import org.junit.Assert.*
import org.junit.Test

class EpisodeMetadataTest {
    private val remote = CatalogEpisodeMetadata(1,2,"Seconda puntata","Trama","https://example.test/episode.webp",46,8.0,1234L)
    @Test fun fillsMissingFieldsAndGenericTitle() {
        val merged = EpisodeMetadata.merge(CatalogEpisodeMetadata(1,2,"Episodio 2",null,null,null,null,null),remote)
        assertEquals(remote,merged)
    }
    @Test fun preservesRealSourceValues() {
        val local = CatalogEpisodeMetadata(1,2,"Nome originale","Trama sorgente","https://example.test/source.webp",42,7.0,1000L)
        assertEquals(local,EpisodeMetadata.merge(local,remote))
    }
    @Test fun neverMergesDifferentCoordinates() {
        val local = CatalogEpisodeMetadata(2,2,null,null,null,null,null,null)
        assertEquals(local,EpisodeMetadata.merge(local,remote))
    }
    @Test fun localizedTitleWinsForVerifiedCoordinateButMissingTranslationKeepsSource() {
        val local = CatalogEpisodeMetadata(1,2,"Original title",null,null,null,null,1234L)
        assertEquals("Seconda puntata",EpisodeMetadata.merge(local,remote,preferLocalizedTitle=true).title)
        assertEquals("Original title",EpisodeMetadata.merge(local,remote.copy(title=null),preferLocalizedTitle=true).title)
    }
    @Test fun conflictingAirDatesNeverOverwriteSourceMetadata() {
        val local = CatalogEpisodeMetadata(1,2,"Italian special part two",null,null,null,null,7*24*60*60*1000L)
        assertEquals(local,EpisodeMetadata.merge(local,remote,preferLocalizedTitle=true))
    }

    @Test fun verifiedLocalizedOverviewTakesPriorityWithoutReplacingItalianTitle() {
        val local = remote.copy(title="Titolo italiano",overview="English synopsis")
        val translated = remote.copy(title=null,overview="Trama in italiano")
        val merged = EpisodeMetadata.merge(local,translated,preferLocalizedOverview=true)
        assertEquals("Titolo italiano",merged.title)
        assertEquals("Trama in italiano",merged.overview)
        assertEquals("English synopsis",EpisodeMetadata.merge(local,translated.copy(overview=null),preferLocalizedOverview=true).overview)
    }
}
