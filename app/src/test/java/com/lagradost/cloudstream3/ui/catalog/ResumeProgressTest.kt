package com.lagradost.cloudstream3.ui.catalog

import org.junit.Assert.*
import org.junit.Test

class ResumeProgressTest {
    @Test fun realPositionAndRemainingMinutes() {
        assertEquals(ResumeProgress(50,45),ResumeProgress.from(2_700_000,5_400_000))
        assertEquals(ResumeProgress(99,1),ResumeProgress.from(59_999,60_000))
        assertEquals(ResumeProgress(0,1),ResumeProgress.from(0,60_000))
    }
    @Test fun unknownAndInvalidDurationNeverFabricateProgress() {
        assertNull(ResumeProgress.from(null,null))
        assertNull(ResumeProgress.from(1,0))
        assertNull(ResumeProgress.from(1,-1))
    }
    @Test fun positionsOutsideDurationAreClamped() {
        assertEquals(ResumeProgress(0,1),ResumeProgress.from(-100,60_000))
        assertEquals(ResumeProgress(100,0),ResumeProgress.from(70_000,60_000))
        assertEquals(ResumeProgress(100,0),ResumeProgress.from(Long.MAX_VALUE,Long.MAX_VALUE))
    }
    @Test fun onlyValidArtworkUrlsAndDistinctRequests() {
        val art = ResumeArtwork.image("https://fixture.invalid/poster.jpg",false)
        val authorized = ResumeArtwork.image("https://fixture.invalid/poster.jpg",false,mapOf("Referer" to "https://fixture.invalid/"))
        assertNull(ResumeArtwork.image("null",false))
        assertNull(ResumeArtwork.image("",true))
        assertEquals(listOf(art,authorized),ResumeArtwork.candidates(listOf(null,art,art,authorized)))
    }
}
