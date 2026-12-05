package com.lagradost.cloudstream3.ui.catalog

import com.lagradost.cloudstream3.tracking.CatalogEpisode
import org.junit.Assert.*
import org.junit.Test

class EpisodePagesTest {
    @Test fun jumpToEpisode500WithoutScrolling499Rows() {
        val pages = EpisodePages((1..1278).map { CatalogEpisode(1,it,null) },1)
        assertEquals(49,pages.pageOf(500))
        assertEquals(491..500,pages.range(49))
        assertEquals(1271..1278,pages.range(127))
        assertNull(pages.pageOf(1279))
        assertTrue(pages.pages.all { it.size <= 10 })
    }
    @Test fun sparseNumberingAndSeasonsAreNotRenumbered() {
        val items = listOf(CatalogEpisode(1,2,null),CatalogEpisode(1,53,null),CatalogEpisode(1,500,null),CatalogEpisode(2,500,null))
        val pages = EpisodePages(items,1,2)
        assertEquals(2..53,pages.range(0))
        assertEquals(1,pages.pageOf(500))
        assertNull(pages.pageOf(3))
        assertEquals(0,EpisodePages(items,2,2).pageOf(500))
    }
}
