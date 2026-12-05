package com.lagradost.cloudstream3.ui.catalog

import com.lagradost.cloudstream3.tracking.CatalogEpisodeMetadata
import com.lagradost.cloudstream3.tracking.CatalogEpisodeMetadataProvider
import com.lagradost.cloudstream3.tracking.CatalogLocalizedEpisodeProvider
import com.lagradost.cloudstream3.tracking.TrackingTitle

internal object EpisodeMetadata {
    private val generic = Regex("(?i)^\\s*(?:(?:episode|episodio|puntata|ep\\.?|episodio n[.°]?|folge|épisode|episódio)\\s*)?#?\\s*\\d+(?:\\.\\d+)?\\s*$")
    private val marker = Regex("(?i)^\\s*(?:\\[(?:SUB|DUB|FILLER)]\\s*(?:-\\s*)?)+")
    fun cleanTitle(title: String?): String? = title?.let { marker.replaceFirst(it,"").trim() }?.takeIf { it.isNotEmpty() && !generic.matches(it) }
    fun meaningful(title: String?): Boolean = cleanTitle(title) != null
    fun merge(local: CatalogEpisodeMetadata, remote: CatalogEpisodeMetadata?, preferLocalizedTitle: Boolean = false, preferLocalizedOverview: Boolean = false): CatalogEpisodeMetadata {
        if (remote == null || local.season != remote.season || local.episode != remote.episode) return local
        // A date discrepancy is a strong warning that the provider uses a different edition.
        val localDate = local.firstAiredMs
        val remoteDate = remote.firstAiredMs
        if (localDate != null && remoteDate != null && kotlin.math.abs(localDate - remoteDate) > 48 * 60 * 60 * 1000L) return local
        val sourceTitle = local.title?.takeIf(::meaningful)
        return local.copy(
            title = if (preferLocalizedTitle) remote.title?.takeIf(::meaningful) ?: sourceTitle ?: local.title
                else sourceTitle ?: remote.title?.takeIf(::meaningful) ?: local.title,
            overview = if (preferLocalizedOverview) remote.overview?.takeIf { it.isNotBlank() } ?: local.overview
                else local.overview?.takeIf { it.isNotBlank() } ?: remote.overview,
            imageUrl = local.imageUrl?.takeIf { it.isNotBlank() } ?: remote.imageUrl,
            runtimeMinutes = local.runtimeMinutes?.takeIf { it > 0 } ?: remote.runtimeMinutes,
            rating = local.rating ?: remote.rating, firstAiredMs = local.firstAiredMs ?: remote.firstAiredMs,
        )
    }
    private data class Key(val identity: String, val provider: CatalogEpisodeMetadataProvider, val series: TrackingTitle, val season: Int, val language: String, val localizedOnly: Boolean)
    private data class Value(val data: List<CatalogEpisodeMetadata>, val time: Long)
    private val cache = object : LinkedHashMap<Key, Value>(64,.75f,true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Key, Value>?) = size > 48
    }
    fun fetch(identity: String, provider: CatalogEpisodeMetadataProvider, title: TrackingTitle, season: Int, language: String, localizedOnly: Boolean = false): List<CatalogEpisodeMetadata> {
        val key = Key(identity,provider,title.copy(posterUrl=null),season,language,localizedOnly)
        synchronized(cache) { cache[key]?.takeIf { System.currentTimeMillis()-it.time in 0..(24*60*60*1000L) }?.let { return it.data } }
        val rows = if (localizedOnly) (provider as? CatalogLocalizedEpisodeProvider)?.localizedEpisodeMetadata(identity,title,season,language).orEmpty()
            else provider.episodeMetadata(identity,title,season,language)
        val data = rows.filter { it.season == season && it.episode > 0 }.distinctBy { it.episode }
        if (data.isNotEmpty()) synchronized(cache) { cache[key]=Value(data,System.currentTimeMillis()) }
        return data
    }
}
