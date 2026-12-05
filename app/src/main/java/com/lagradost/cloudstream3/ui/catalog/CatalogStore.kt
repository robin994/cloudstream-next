package com.lagradost.cloudstream3.ui.catalog

import com.lagradost.cloudstream3.CloudStreamApp.Companion.getKey
import com.lagradost.cloudstream3.CloudStreamApp.Companion.setKey
import com.lagradost.cloudstream3.tracking.TrackingTitle
import com.lagradost.cloudstream3.tracking.TrackingJournal
import com.lagradost.cloudstream3.utils.DataStoreHelper
import com.lagradost.cloudstream3.ui.WatchType

/** A reminder reserves a title, without presenting it as playable before verification. */
object CatalogStore {
    private fun path(profile: String) = "$profile/next_catalog_my_list"
    private fun pendingPath(profile: String) = "$profile/next_catalog_pending_releases"
    private fun hiddenPath(profile: String) = "$profile/next_catalog_list_excluded"
    private fun hidden(profile: String) = getKey<Array<TrackingTitle>>(hiddenPath(profile))?.toList().orEmpty()
    private val remote = mutableMapOf<String, List<TrackingTitle>>()
    @Synchronized fun setRemote(profile: String, items: List<TrackingTitle>) { remote[profile] = items }
    @Synchronized fun isExcluded(profile: String, media: TrackingTitle) = hidden(profile).any { CatalogIdentity.same(it, media) }
    private fun legacy(profile: String): List<TrackingTitle> = if (profile != DataStoreHelper.currentAccount) emptyList() else
        DataStoreHelper.getAllBookmarkedData().filter { it.id?.let(DataStoreHelper::getResultWatchState) == WatchType.PLANTOWATCH }
            .mapNotNull { TrackingJournal.media(profile, it.id) ?: CatalogIdentity.from(it) }
    private fun saved(profile: String) = getKey<Array<TrackingTitle>>(path(profile))?.toList().orEmpty()
    @Synchronized fun pending(profile: String) = getKey<Array<TrackingTitle>>(pendingPath(profile))?.toList().orEmpty()
    @Synchronized fun isPending(profile: String, media: TrackingTitle) = pending(profile).any { CatalogIdentity.same(it, media) }
    internal data class Snapshot(val saved: List<TrackingTitle>, val pending: List<TrackingTitle>, val excluded: List<TrackingTitle>)
    @Synchronized internal fun snapshot(profile: String) = Snapshot(saved(profile), pending(profile), hidden(profile))
    @Synchronized fun list(profile: String): List<TrackingTitle> {
        val snapshot = snapshot(profile)
        val excluded = CatalogIdentityIndex<Unit>()
        (snapshot.pending + snapshot.excluded).forEach { excluded.add(it, Unit) }
        return snapshot.saved.filter { excluded.find(it) == null }
    }
    @Synchronized fun contains(profile: String, media: TrackingTitle) = !isExcluded(profile, media) && (saved(profile) + remote[profile].orEmpty() + legacy(profile)).any { CatalogIdentity.same(it, media) }
    @Synchronized fun reserve(profile: String, media: TrackingTitle) {
        setKey(hiddenPath(profile), hidden(profile).filterNot { CatalogIdentity.same(it, media) }.toTypedArray())
        if (saved(profile).none { CatalogIdentity.same(it, media) }) setKey(path(profile), (listOf(media.copy(posterUrl = null)) + saved(profile)).toTypedArray())
        if (!isPending(profile, media)) setKey(pendingPath(profile), (listOf(media.copy(posterUrl = null)) + pending(profile)).toTypedArray())
        PersonalLibraryChanges.notifyChanged()
    }
    @Synchronized fun confirmPlayback(profile: String, media: TrackingTitle) {
        val old = pending(profile)
        val remaining = old.filterNot { CatalogIdentity.same(it, media) }
        if (old.size != remaining.size) { setKey(pendingPath(profile), remaining.toTypedArray()); PersonalLibraryChanges.notifyChanged() }
    }
    @Synchronized fun remove(profile: String, media: TrackingTitle) {
        setKey(path(profile), saved(profile).filterNot { CatalogIdentity.same(it, media) }.toTypedArray())
        confirmPlayback(profile, media)
        setKey(hiddenPath(profile), (listOf(media.copy(posterUrl = null)) + hidden(profile).filterNot { CatalogIdentity.same(it, media) }).toTypedArray())
        PersonalLibraryChanges.notifyChanged()
    }
    @Synchronized fun toggle(profile: String, media: TrackingTitle): Boolean {
        if (contains(profile, media)) { remove(profile, media); return false }
        setKey(hiddenPath(profile), hidden(profile).filterNot { CatalogIdentity.same(it, media) }.toTypedArray())
        setKey(path(profile), (listOf(media.copy(posterUrl = null)) + saved(profile).filterNot { CatalogIdentity.same(it, media) }).toTypedArray())
        PersonalLibraryChanges.notifyChanged(); return true
    }
}
