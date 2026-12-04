package com.lagradost.cloudstream3.ui.player

import com.lagradost.cloudstream3.utils.Qualities
import org.junit.Assert.*
import org.junit.Test

class PlaybackQualityPolicyTest {
    @Test fun qualityOrderDoesNotTreatUnknownAsAnActualResolution() {
        val values = listOf(720, Qualities.Unknown.value, 2160, 360, 1080, 1440, 0, 480, 240, -1)
        assertEquals(listOf(2160,1440,1080,720,480,360,240,Qualities.Unknown.value,0,-1),
            values.sortedByDescending(PlaybackQualityPolicy::rank))
        assertEquals(0, PlaybackQualityPolicy.rank(null))
    }
}
