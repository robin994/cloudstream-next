package com.lagradost.cloudstream3.tracking

import com.lagradost.cloudstream3.CloudStreamApp.Companion.getKey
import com.lagradost.cloudstream3.CloudStreamApp.Companion.getKeys
import com.lagradost.cloudstream3.CloudStreamApp.Companion.setKey
import com.lagradost.cloudstream3.LoadResponse
import com.lagradost.cloudstream3.LoadResponse.Companion.readIdFromString
import com.lagradost.cloudstream3.syncproviders.AccountManager
import com.lagradost.cloudstream3.TvType
import com.lagradost.cloudstream3.ui.result.ResultEpisode
import com.lagradost.cloudstream3.ui.player.ExtractorUri

/** Portable, profile-scoped record. It is not deleted or rewritten when a service is removed.
 * Existing CloudStream resume/watch state is untouched. No network request is made here. */
object TrackingJournal {
    private const val MEDIA = "next_tracking_media"
    private const val JOURNAL = "next_tracking_history"
    private const val ACK = "next_tracking_ack"

    private fun kind(type: TvType?): TrackingKind? = when (type) {
        TvType.Movie, TvType.AnimeMovie -> TrackingKind.MOVIE
        TvType.TvSeries, TvType.AsianDrama, TvType.Cartoon -> TrackingKind.SHOW
        TvType.Anime, TvType.OVA -> TrackingKind.ANIME
        else -> null
    }
    fun title(response: LoadResponse): TrackingTitle? {
        val type = kind(response.type) ?: return null
        // Normalize the upstream cross-service ID map. Never send provider-specific URLs or guessed IDs.
        val ids = readIdFromString(response.syncData[AccountManager.simklApi.idPrefix])
            .mapKeys { it.key.originalName }
            .filterValues { it.isNotBlank() && it != "null" }
            .toMutableMap()
        for (key in listOf("imdb", "tmdb", "tvdb", "trakt", "anilist", "mal")) {
            response.syncData[key]?.takeIf { it.isNotBlank() && it != "null" }?.let { ids.putIfAbsent(key, it) }
        }
        return TrackingTitle(response.name, type, response.year, ids, response.posterUrl)
    }
    fun media(profile: String, parentId: Int?): TrackingTitle? = parentId?.let { getKey<TrackingTitle>("$profile/$MEDIA", it.toString()) }
    fun remember(profile: String, parentId: Int, response: LoadResponse, canonical: TrackingTitle? = null) {
        val actual = title(response) ?: return
        val prior = media(profile, parentId)
        val known = canonical ?: prior
        val merged = if (known != null && com.lagradost.cloudstream3.ui.catalog.CatalogIdentity.compatible(known.kind, actual.kind) &&
            known.ids.keys.intersect(actual.ids.keys).none { known.ids[it] != actual.ids[it] })
            known.copy(year = known.year ?: actual.year, ids = actual.ids + known.ids, posterUrl = actual.posterUrl ?: known.posterUrl) else actual
        setKey("$profile/$MEDIA", parentId.toString(), merged)
        com.lagradost.cloudstream3.ui.catalog.ResumeArtwork.rememberSource(profile,parentId,response)
    }
    @Synchronized fun markResume(profile: String, card: com.lagradost.cloudstream3.utils.DataStoreHelper.ResumeWatchingResult): TrackingEvent? {
        val type = kind(card.type) ?: return null
        val id = card.id ?: return null
        val known = media(profile, card.parentId) ?: TrackingTitle(card.name, type, null, emptyMap(), card.posterUrl)
        if (type != TrackingKind.MOVIE && (card.episode == null || card.episode < 1)) return null
        val key = id.toString()
        val event = getKey<TrackingEvent>("$profile/$JOURNAL", key) ?: TrackingEvent(key, known,
            if (type == TrackingKind.MOVIE) null else card.season ?: 1, if (type == TrackingKind.MOVIE) null else card.episode, System.currentTimeMillis())
        setKey("$profile/$JOURNAL", key, event)
        com.lagradost.cloudstream3.ui.catalog.PersonalLibraryChanges.notifyChanged()
        return event
    }
    @Synchronized fun completed(profile: String, currentEpisode: Any?, crossedThreshold: Boolean) {
        val episode = currentEpisode as? ResultEpisode
        val offline = currentEpisode as? ExtractorUri
        val id = episode?.id ?: offline?.id ?: return
        val parentId = episode?.parentId ?: offline?.parentId ?: return
        val type = kind(episode?.tvType ?: offline?.tvType) ?: return
        val title = (episode?.headerName ?: offline?.headerName)?.takeIf { it.isNotBlank() } ?: return
        val media = getKey<TrackingTitle>("$profile/$MEDIA", parentId.toString())
            ?: TrackingTitle(title, type, null, emptyMap())
        val eventKey = id.toString()
        val path = "$profile/$JOURNAL"
        if (!crossedThreshold && getKey<TrackingEvent>(path, eventKey) != null) return
        val event = TrackingEvent(eventKey, media, episode?.season ?: offline?.season,
            episode?.episode ?: offline?.episode, System.currentTimeMillis())
        setKey(path, eventKey, event)
        com.lagradost.cloudstream3.ui.catalog.PersonalLibraryChanges.notifyChanged()
    }
    fun events(profile: String): List<TrackingEvent> = getKeys("$profile/$JOURNAL")?.mapNotNull { getKey<TrackingEvent>(it) }
        ?.sortedByDescending { it.watchedAtMs }.orEmpty()
    fun event(profile: String,id: String): TrackingEvent? = getKey<TrackingEvent>("$profile/$JOURNAL",id)
    fun isAcknowledged(profile: String,provider: TrackingProvider,event: TrackingEvent): Boolean = getKey<Long>("$profile/$ACK/${provider.id}",event.id)==event.watchedAtMs
    fun pending(profile: String, provider: TrackingProvider): List<TrackingEvent> = events(profile).filter {
        getKey<Long>("$profile/$ACK/${provider.id}", it.id) != it.watchedAtMs
    }
    fun acknowledge(profile: String, provider: TrackingProvider, event: TrackingEvent) {
        setKey("$profile/$ACK/${provider.id}", event.id, event.watchedAtMs)
    }
}
