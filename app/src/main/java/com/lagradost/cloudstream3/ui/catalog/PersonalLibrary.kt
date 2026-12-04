package com.lagradost.cloudstream3.ui.catalog

import com.lagradost.cloudstream3.SearchResponse
import com.lagradost.cloudstream3.tracking.*
import com.lagradost.cloudstream3.ui.WatchType
import com.lagradost.cloudstream3.utils.DataStoreHelper

internal data class CatalogCard(val entry: CatalogEntry?, val local: SearchResponse? = null, val resume: Boolean = false, val resumeImages: List<ResumeImage> = emptyList(), val cloud: PlaybackCheckpoint? = null) {
    val title get() = entry?.media?.title ?: local?.name.orEmpty()
    val poster get() = entry?.media?.posterUrl ?: local?.posterUrl
    val key get() = local?.let { "${it.apiName}:${it.url}:${it.id}" } ?: entry?.media?.let { media ->
        val id = listOf("trakt","imdb","tmdb","tvdb").firstNotNullOfOrNull { key -> media.ids[key]?.let { "$key:$it" } }
        if (id == null) CatalogIdentity.key(media) else "${media.kind}:$id"
    }.orEmpty()
    fun media(profile: String): TrackingTitle? = entry?.media ?: local?.let { card ->
        TrackingJournal.media(profile, (card as? DataStoreHelper.ResumeWatchingResult)?.parentId ?: card.id) ?: CatalogIdentity.from(card)
    }
}

/** All three screens project the same profile snapshot. No provider-specific copies of resume pointers. */
internal class PersonalLibrary(private val state: CatalogState) {
    private val profile = state.profile
    private val catalogue = state.sections.values.flatten()
    private fun card(title: TrackingTitle) = CatalogCard(catalogue.firstOrNull { CatalogIdentity.same(it.media, title) } ?: CatalogEntry(title, null, null, null, null))
    fun unique(cards: List<CatalogCard>): List<CatalogCard> {
        val result = mutableListOf<CatalogCard>()
        for (item in cards) {
            val media = item.media(profile)
            if (result.none { it.key == item.key || (media != null && it.media(profile)?.let { other -> CatalogIdentity.same(media, other) } == true) }) result.add(item)
        }
        return result
    }
    private fun allowed(media: TrackingTitle?) = media == null || (!CatalogStore.isPending(profile, media) && !CatalogStore.isExcluded(profile, media))
    private fun localCheckpoint(card: DataStoreHelper.ResumeWatchingResult): PlaybackCheckpoint? {
        val title = TrackingJournal.media(profile,card.parentId) ?: CatalogIdentity.from(card) ?: return null
        val pos = card.watchPos
        val percent = if (pos != null && pos.duration > 0) (pos.position.toDouble()/pos.duration*100).coerceIn(0.0,100.0) else 0.0
        return PlaybackCheckpoint(title,card.season,card.episode,percent,state.resumeTimes[card.parentId] ?: 0L,pos?.duration)
    }
    private fun completedAfter(checkpoint: PlaybackCheckpoint) = state.history.any { event ->
        event.watchedAtMs > checkpoint.updatedAtMs && PlaybackMatch.sameMedia(event.media,checkpoint.media) &&
            (checkpoint.media.kind == TrackingKind.MOVIE || (event.season == checkpoint.season && event.episode == checkpoint.episode))
    }
    private fun cloudCard(point: PlaybackCheckpoint): CatalogCard {
        val matched = catalogue.firstOrNull { PlaybackMatch.sameMedia(it.media,point.media) }
        val entry = matched ?: CatalogEntry(point.media,point.backdropUrl,null,null,null)
        val images = ResumeArtwork.candidates(listOf(ResumeArtwork.image(point.backdropUrl,true),ResumeArtwork.image(entry.backdropUrl,true),ResumeArtwork.image(entry.media.posterUrl,false)))
        return CatalogCard(entry,resume=true,resumeImages=images,cloud=point)
    }
    val resume = run {
        val local = state.resume.mapNotNull { card ->
            val native = card as? DataStoreHelper.ResumeWatchingResult
            val point = native?.let(::localCheckpoint)
            if (point != null && point.updatedAtMs > 0 && completedAfter(point)) null
            else Triple(CatalogCard(null,card,true,native?.let { ResumeArtwork.images(profile,it,catalogue) }.orEmpty()),point,point?.updatedAtMs ?: 0L)
        }.toMutableList()
        val remote = state.cloudResume.filterNot(::completedAfter).sortedByDescending { it.updatedAtMs }
        for (point in remote) {
            val index = local.indexOfFirst { (_,known,_) -> known != null && PlaybackMatch.sameMedia(known.media,point.media) }
            if (index >= 0) {
                val known = local[index].second ?: continue
                if (PlaybackMatch.newer(point,known)) local[index] = Triple(cloudCard(point),point,point.updatedAtMs)
            } else local.add(Triple(cloudCard(point),point,point.updatedAtMs))
        }
        unique(local.sortedByDescending { it.third }.map { it.first })
    }
    val mine = unique((state.saved.map(::card) + state.bookmarks.map { CatalogCard(null, it) } + state.sections[CatalogSection.WATCHLIST].orEmpty().map { CatalogCard(it) }).filter { allowed(it.media(profile)) })
    val pending = CatalogStore.pending(profile).map(::card)
    val favorites = unique((state.opinions.filter { it.liked == true }.map { card(it.media) } + state.favorites.map { CatalogCard(null, it) } + state.remoteLibrary.favorites.map(::card)).filter { item ->
        item.media(profile)?.let { title -> state.opinions.none { it.liked != true && CatalogIdentity.same(it.media, title) } } ?: true
    })
    private fun status(type: WatchType) = state.statuses[type].orEmpty().map { CatalogCard(null, it) }
    val history = unique(state.history.sortedByDescending { it.watchedAtMs }.map { card(it.media) })
    val watching = unique(resume + status(WatchType.WATCHING) + state.remoteLibrary.watching.map(::card))
    // One watched episode is not a completed series. Only films or explicit completed states qualify.
    val completed = unique(status(WatchType.COMPLETED) + state.remoteLibrary.completed.map(::card) + state.history.filter { it.media.kind == TrackingKind.MOVIE }.map { card(it.media) }).filterNot { completed ->
        val media = completed.media(profile); watching.any { it.key == completed.key || (media != null && it.media(profile)?.let { other -> CatalogIdentity.same(media, other) } == true) }
    }
    val onHold = status(WatchType.ONHOLD)
    val dropped = status(WatchType.DROPPED)
}
