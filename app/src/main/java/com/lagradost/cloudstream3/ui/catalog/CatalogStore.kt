package com.lagradost.cloudstream3.ui.catalog

import com.lagradost.cloudstream3.CloudStreamApp.Companion.getKey
import com.lagradost.cloudstream3.CloudStreamApp.Companion.setKey
import com.lagradost.cloudstream3.tracking.TrackingTitle

/** The user's list is portable. Don't persist provider catalog descriptions or artwork here. */
object CatalogStore {
    private fun path(profile: String) = "$profile/next_catalog_my_list"
    @Synchronized fun list(profile: String): List<TrackingTitle> = getKey<Array<TrackingTitle>>(path(profile))?.toList().orEmpty()
    @Synchronized fun contains(profile: String, media: TrackingTitle) = list(profile).any { CatalogIdentity.same(it, media) }
    @Synchronized fun toggle(profile: String, media: TrackingTitle): Boolean {
        val current = list(profile)
        val exists = current.any { CatalogIdentity.same(it, media) }
        val updated = if (exists) current.filterNot { CatalogIdentity.same(it, media) }
        else listOf(media.copy(posterUrl = null)) + current
        setKey(path(profile), updated.toTypedArray())
        return !exists
    }
}
