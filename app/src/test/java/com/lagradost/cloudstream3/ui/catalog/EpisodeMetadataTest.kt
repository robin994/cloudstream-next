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
}
