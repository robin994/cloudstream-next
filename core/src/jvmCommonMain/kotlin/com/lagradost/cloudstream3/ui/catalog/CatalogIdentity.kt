package com.lagradost.cloudstream3.ui.catalog

import com.lagradost.cloudstream3.SearchResponse
import com.lagradost.cloudstream3.TvType
import com.lagradost.cloudstream3.tracking.TrackingKind
import com.lagradost.cloudstream3.tracking.TrackingTitle
import com.lagradost.cloudstream3.ui.search.SearchIdentity
import java.text.Normalizer
import java.util.Locale

object CatalogIdentity {
    fun kind(type: TvType?): TrackingKind? = when (type) {
        TvType.Movie, TvType.AnimeMovie -> TrackingKind.MOVIE
        TvType.TvSeries, TvType.AsianDrama, TvType.Cartoon -> TrackingKind.SHOW
        TvType.Anime, TvType.OVA -> TrackingKind.ANIME
        else -> null
    }
    fun compatible(target: TrackingKind, actual: TrackingKind?) = target == actual ||
        target in setOf(TrackingKind.SHOW, TrackingKind.ANIME) && actual in setOf(TrackingKind.SHOW, TrackingKind.ANIME)

    /** Ignore typography, punctuation, accents and spacing, but keep all words/numbers.
     * Only use for metadata resolution with separate kind/year/ID validation. */
    fun normalizedTitle(value: String): String = Normalizer.normalize(value, Normalizer.Form.NFKD)
        .lowercase(Locale.ROOT).filter { it.isLetterOrDigit() }
    fun matchesTitle(actual: String, names: Collection<String>): Boolean {
        val key = normalizedTitle(actual)
        return key.isNotEmpty() && names.any { normalizedTitle(it) == key }
    }
    fun queryVariants(title: String, aliases: List<String>): List<String> {
        val names = (listOf(title) + aliases).map { it.trim() }.filter { it.isNotBlank() }.distinct()
        return (names + names.map { it.replace(Regex("[\\p{Punct}\\u2010-\\u2015]+"), " ").trim().replace(Regex("\\s+"), " ") } + names.map { it.replace(Regex("[-\\u2010-\\u2015]"), "").replace(Regex("[\\p{Punct}]+"), " ").trim().replace(Regex("\\s+"), " ") }).distinct().take(6)
    }
    /** SearchResponse usually has no external IDs. Avoid treating a provider-local ID as an IMDb ID. */
    fun candidate(target: TrackingTitle, item: SearchResponse, aliases: List<String> = emptyList()): Boolean {
        if (!compatible(target.kind, kind(item.type))) return false
        val year = SearchIdentity.year(item)
        if (target.year != null && year != null && target.year != year) return false
        return matchesTitle(item.name, listOf(target.title) + aliases)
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
