package com.lagradost.cloudstream3.tracking

import com.lagradost.cloudstream3.CloudStreamApp.Companion.getKey
import com.lagradost.cloudstream3.CloudStreamApp.Companion.setKey
import com.lagradost.cloudstream3.ui.catalog.CatalogIdentity
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.UUID

/** Persist opinions locally even when a tracking extension is unavailable. Latest opinion wins. */
object TasteJournal {
    private val lock = Mutex()
    private fun path(profile: String) = "$profile/next_tracking_taste"
    private fun all(profile: String) = getKey<Array<TrackingTaste>>(path(profile))?.toList().orEmpty()
    @Synchronized fun opinions(profile: String): List<TrackingTaste> = all(profile)
    @Synchronized fun opinion(profile: String, media: TrackingTitle): Boolean? = all(profile).firstOrNull { CatalogIdentity.same(it.media, media) }?.liked
    @Synchronized fun choose(profile: String, media: TrackingTitle, liked: Boolean?): TrackingTaste {
        val old = all(profile)
        val prior = old.firstOrNull { CatalogIdentity.same(it.media, media) }
        val event = TrackingTaste(media.copy(ids = prior?.media?.ids.orEmpty() + media.ids), liked, UUID.randomUUID().toString())
        setKey(path(profile), (listOf(event) + old.filterNot { CatalogIdentity.same(it.media, media) }).toTypedArray())
        com.lagradost.cloudstream3.ui.catalog.PersonalLibraryChanges.notifyChanged()
        return event
    }
    suspend fun sync(profile: String, provider: TrackingTasteProvider, identity: String): Pair<Int, Int> = lock.withLock {
        var synced = 0; var pending = 0
        for (event in all(profile)) {
            if (TrackingRegistry.active(profile) !== provider || TrackingRegistry.identity(profile) != identity) break
            val ack = "$profile/next_taste_ack/${provider.id}/${event.revision}"
            if (getKey<Boolean>(ack) == true) continue
            // Trakt and other adapters decide how to map the binary preference. Never invent IDs.
            if (runCatching { provider.rate(identity, event.media, event.liked) }.getOrDefault(false)) {
                setKey(ack, true); synced++
            } else pending++
        }
        synced to pending
    }
}
