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
    fun remember(profile: String, parentId: Int, response: LoadResponse) {
        val type = kind(response.type) ?: return
        // Normalize the upstream cross-service ID map. Never send provider-specific URLs or guessed IDs.
        val ids = readIdFromString(response.syncData[AccountManager.simklApi.idPrefix])
            .mapKeys { it.key.originalName }
            .filterValues { it.isNotBlank() && it != "null" }
            .toMutableMap()
        for (key in listOf("imdb", "tmdb", "tvdb", "trakt", "anilist", "mal")) {
            response.syncData[key]?.takeIf { it.isNotBlank() && it != "null" }?.let { ids.putIfAbsent(key, it) }
        }
        setKey("$profile/$MEDIA", parentId.toString(), TrackingTitle(response.name, type, response.year, ids, response.posterUrl))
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
    }
    fun events(profile: String): List<TrackingEvent> = getKeys("$profile/$JOURNAL")?.mapNotNull { getKey<TrackingEvent>(it) }
        ?.sortedByDescending { it.watchedAtMs }.orEmpty()
    fun pending(profile: String, provider: TrackingProvider): List<TrackingEvent> = events(profile).filter {
        getKey<Long>("$profile/$ACK/${provider.id}", it.id) != it.watchedAtMs
    }
    fun acknowledge(profile: String, provider: TrackingProvider, event: TrackingEvent) {
        setKey("$profile/$ACK/${provider.id}", event.id, event.watchedAtMs)
    }
}
