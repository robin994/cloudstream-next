package com.lagradost.cloudstream3.tracking

import org.junit.Assert.*
import org.junit.Test

class PlaybackMatchTest {
    private val movie=TrackingTitle("Fixture",TrackingKind.MOVIE,2025,mapOf("trakt" to "123"))
    @Test fun seekUsesActualDuration() {
        assertEquals(2_538_000L,PlaybackMatch.position(42.3,6_000_000L))
        assertEquals(2_115_000L,PlaybackMatch.position(42.3,5_000_000L))
        assertNull(PlaybackMatch.position(Double.NaN,6_000_000L))
        assertNull(PlaybackMatch.position(50.0,0))
    }
    @Test fun identityDoesNotMergeAmbiguousTitles() {
        assertFalse(PlaybackMatch.sameMedia(movie.copy(year=null,ids=emptyMap()),movie.copy(year=null,ids=emptyMap())))
        assertFalse(PlaybackMatch.sameMedia(movie,movie.copy(ids=mapOf("trakt" to "999"))))
        assertTrue(PlaybackMatch.sameMedia(movie,movie.copy(title="Translated title")))
    }
    @Test fun lastRevisionWinsIncludingRewind() {
        val local=PlaybackCheckpoint(movie,null,null,60.0,1000L)
        assertTrue(PlaybackMatch.newer(local.copy(percent=42.3,updatedAtMs=5000L),local))
        assertFalse(PlaybackMatch.newer(local.copy(percent=80.0,updatedAtMs=500L),local))
        assertFalse(PlaybackMatch.newer(local.copy(percent=60.1,updatedAtMs=6000L),local))
    }
    @Test fun episodesRemainDistinct() {
        val show=movie.copy(kind=TrackingKind.SHOW)
        val first=PlaybackCheckpoint(show,1,1,30.0,1000L)
        assertFalse(PlaybackMatch.sameEpisode(first,first.copy(episode=2)))
        assertTrue(PlaybackMatch.sameEpisode(first,first.copy(percent=40.0)))
    }
}
