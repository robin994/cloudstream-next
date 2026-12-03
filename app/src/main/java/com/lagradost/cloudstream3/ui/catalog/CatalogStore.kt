package com.lagradost.cloudstream3.ui.catalog

import com.lagradost.cloudstream3.CloudStreamApp.Companion.getKey
import com.lagradost.cloudstream3.CloudStreamApp.Companion.setKey
import com.lagradost.cloudstream3.tracking.TrackingTitle

/** A reminder reserves a title, without presenting it as playable before verification. */
object CatalogStore {
    private fun path(profile: String) = "$profile/next_catalog_my_list"
    private fun pendingPath(profile: String) = "$profile/next_catalog_pending_releases"
    private fun saved(profile: String) = getKey<Array<TrackingTitle>>(path(profile))?.toList().orEmpty()
    @Synchronized fun pending(profile: String) = getKey<Array<TrackingTitle>>(pendingPath(profile))?.toList().orEmpty()
    @Synchronized fun isPending(profile: String, media: TrackingTitle) = pending(profile).any { CatalogIdentity.same(it, media) }
    @Synchronized fun list(profile: String): List<TrackingTitle> = saved(profile).filterNot { isPending(profile, it) }
    @Synchronized fun contains(profile: String, media: TrackingTitle) = saved(profile).any { CatalogIdentity.same(it, media) }
    @Synchronized fun reserve(profile: String, media: TrackingTitle) {
        if (!contains(profile, media)) setKey(path(profile), (listOf(media.copy(posterUrl = null)) + saved(profile)).toTypedArray())
        if (!isPending(profile, media)) setKey(pendingPath(profile), (listOf(media.copy(posterUrl = null)) + pending(profile)).toTypedArray())
    }
    @Synchronized fun confirmPlayback(profile: String, media: TrackingTitle) {
        val old = pending(profile)
        val remaining = old.filterNot { CatalogIdentity.same(it, media) }
        if (old.size != remaining.size) setKey(pendingPath(profile), remaining.toTypedArray())
    }
    @Synchronized fun remove(profile: String, media: TrackingTitle) {
        setKey(path(profile), saved(profile).filterNot { CatalogIdentity.same(it, media) }.toTypedArray())
        confirmPlayback(profile, media)
    }
    @Synchronized fun toggle(profile: String, media: TrackingTitle): Boolean {
        if (contains(profile, media)) { remove(profile, media); return false }
        setKey(path(profile), (listOf(media.copy(posterUrl = null)) + saved(profile)).toTypedArray()); return true
    }
}
