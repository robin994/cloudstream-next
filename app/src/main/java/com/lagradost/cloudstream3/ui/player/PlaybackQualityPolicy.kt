package com.lagradost.cloudstream3.ui.player

import com.lagradost.cloudstream3.utils.Qualities

/** An unknown resolution (including the SDK's 400 sentinel) is not a measured resolution. */
internal object PlaybackQualityPolicy {
    fun rank(quality: Int?): Int = quality?.takeIf { it > 0 && it != Qualities.Unknown.value } ?: 0
}
