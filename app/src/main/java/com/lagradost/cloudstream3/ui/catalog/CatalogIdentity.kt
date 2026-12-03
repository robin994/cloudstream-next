package com.lagradost.cloudstream3.ui.catalog

import com.lagradost.cloudstream3.SearchResponse
import com.lagradost.cloudstream3.TvType
import com.lagradost.cloudstream3.tracking.TrackingKind
import com.lagradost.cloudstream3.tracking.TrackingTitle
import com.lagradost.cloudstream3.ui.search.SearchIdentity

object CatalogIdentity {
    fun kind(type: TvType?): TrackingKind? = when (type) {
        TvType.Movie, TvType.AnimeMovie -> TrackingKind.MOVIE
        TvType.TvSeries, TvType.AsianDrama, TvType.Cartoon -> TrackingKind.SHOW
        TvType.Anime, TvType.OVA -> TrackingKind.ANIME
        else -> null
    }
    fun compatible(target: TrackingKind, actual: TrackingKind?) = target == actual ||
        target in setOf(TrackingKind.SHOW, TrackingKind.ANIME) && actual in setOf(TrackingKind.SHOW, TrackingKind.ANIME)

    /** SearchResponse usually has no external IDs. Avoid treating a provider-local ID as an IMDb ID. */
    fun candidate(target: TrackingTitle, item: SearchResponse): Boolean {
        if (!compatible(target.kind, kind(item.type))) return false
        val year = SearchIdentity.year(item)
        if (target.year != null && year != null && target.year != year) return false
        return SearchIdentity.title(target.title) == SearchIdentity.title(item.name)
    }
    fun same(a: TrackingTitle, b: TrackingTitle): Boolean {
        if (!compatible(a.kind, b.kind)) return false
        val shared = a.ids.keys.intersect(b.ids.keys).filter { !a.ids[it].isNullOrBlank() && !b.ids[it].isNullOrBlank() }
        if (shared.any { a.ids[it] != b.ids[it] }) return false
        if (shared.isNotEmpty()) return true
        return a.year == b.year && SearchIdentity.title(a.title) == SearchIdentity.title(b.title)
    }
    fun key(media: TrackingTitle): String = "${media.kind}|${media.year ?: "?"}|${SearchIdentity.title(media.title)}"
    fun from(item: SearchResponse): TrackingTitle? = kind(item.type)?.let {
        TrackingTitle(item.name, it, SearchIdentity.year(item), emptyMap(), item.posterUrl)
    }
}
