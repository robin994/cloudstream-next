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

    @Test fun arrowsTraverseSeasonsInBothDirections() {
        val items = (1..23).map { CatalogEpisode(1,it,null) } +
            (24..36).map { CatalogEpisode(2,it,null) } + listOf(CatalogEpisode(4,100,null))
        val first = EpisodePages(items,1)
        val second = EpisodePages(items,2)
        val fourth = EpisodePages(items,4)
        assertNull(first.adjacent(0,-1))
        assertEquals(EpisodePagePosition(1,1),first.adjacent(0,1))
        assertEquals(EpisodePagePosition(1,2),first.adjacent(1,1))
        assertEquals(EpisodePagePosition(2,0),first.adjacent(2,1))
        assertEquals(24..33,second.range(0))
        assertEquals(EpisodePagePosition(1,2),second.adjacent(0,-1))
        assertEquals(21..23,first.range(2))
        assertEquals(EpisodePagePosition(2,1),second.adjacent(0,1))
        assertEquals(EpisodePagePosition(4,0),second.adjacent(1,1))
        assertEquals(EpisodePagePosition(2,1),fourth.adjacent(0,-1))
        assertNull(fourth.adjacent(0,1))
    }

    @Test fun specialsAndSingleSeasonKeepActualBoundaries() {
        val items = listOf(CatalogEpisode(0,1,null),CatalogEpisode(1,1,null),CatalogEpisode(1,3,null),CatalogEpisode(1,3,null))
        assertEquals(EpisodePagePosition(1,0),EpisodePages(items,0,1).adjacent(0,1))
        assertEquals(EpisodePagePosition(0,0),EpisodePages(items,1,1).adjacent(0,-1))
        assertEquals(EpisodePagePosition(1,1),EpisodePages(items,1,1).adjacent(0,1))
        assertNull(EpisodePages(items,1,1).adjacent(1,1))
        assertNull(EpisodePages(items,1,1).adjacent(-1,1))
        assertNull(EpisodePages(emptyList(),1).adjacent(0,1))
        val only = EpisodePages(items.filter { it.season == 1 },1)
        assertNull(only.adjacent(0,-1)); assertNull(only.adjacent(0,1))
    }
}
