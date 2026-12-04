package com.lagradost.cloudstream3.ui.catalog

import com.lagradost.cloudstream3.tracking.CatalogEpisodeMetadata
import com.lagradost.cloudstream3.tracking.CatalogEpisodeMetadataProvider
import com.lagradost.cloudstream3.tracking.TrackingTitle

internal object EpisodeMetadata {
    private val generic = Regex("(?i)^\\s*(?:episode|episodio|puntata|ep\\.?|episodio n[.°]?)\\s*#?\\s*\\d+\\s*$")
    fun merge(local: CatalogEpisodeMetadata, remote: CatalogEpisodeMetadata?): CatalogEpisodeMetadata {
        if (remote == null || local.season != remote.season || local.episode != remote.episode) return local
        return local.copy(
            title = local.title?.takeUnless { it.isBlank() || generic.matches(it) || it.trim() == local.episode.toString() } ?: remote.title ?: local.title,
            overview = local.overview?.takeIf { it.isNotBlank() } ?: remote.overview,
            imageUrl = local.imageUrl?.takeIf { it.isNotBlank() } ?: remote.imageUrl,
            runtimeMinutes = local.runtimeMinutes?.takeIf { it > 0 } ?: remote.runtimeMinutes,
            rating = local.rating ?: remote.rating, firstAiredMs = local.firstAiredMs ?: remote.firstAiredMs,
        )
    }
    private data class Key(val identity: String, val provider: CatalogEpisodeMetadataProvider, val series: TrackingTitle, val season: Int, val language: String)
    private data class Value(val data: List<CatalogEpisodeMetadata>, val time: Long)
    private val cache = object : LinkedHashMap<Key, Value>(64,.75f,true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Key, Value>?) = size > 48
    }
    fun fetch(identity: String, provider: CatalogEpisodeMetadataProvider, title: TrackingTitle, season: Int, language: String): List<CatalogEpisodeMetadata> {
        val key = Key(identity,provider,title.copy(posterUrl=null),season,language)
        synchronized(cache) { cache[key]?.takeIf { System.currentTimeMillis()-it.time in 0..(24*60*60*1000L) }?.let { return it.data } }
        val data = provider.episodeMetadata(identity,title,season,language).filter { it.season == season && it.episode > 0 }.distinctBy { it.episode }
        if (data.isNotEmpty()) synchronized(cache) { cache[key]=Value(data,System.currentTimeMillis()) }
        return data
    }
}
