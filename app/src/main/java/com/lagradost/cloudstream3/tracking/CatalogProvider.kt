package com.lagradost.cloudstream3.tracking

/** Optional capability of a tracking extension. Existing API-v1 tracking plugins remain binary compatible.
 * These are metadata only: an entry never promises that a video is available. */
interface CatalogProvider : TrackingProvider {
    fun catalog(profileId: String, section: CatalogSection, limit: Int): List<CatalogEntry>
}

enum class CatalogSection { TRENDING, WATCHLIST, RECOMMENDED, UPCOMING, POPULAR, ANTICIPATED }

data class CatalogEntry(
    val media: TrackingTitle,
    val backdropUrl: String?,
    val overview: String?,
    val releaseAtMs: Long?,
    val releaseLabel: String?,
)

/** Optional series metadata; loading these coordinates never queries a playback extension. */
interface CatalogEpisodeProvider : CatalogProvider {
    fun episodes(profileId: String, media: TrackingTitle): List<CatalogEpisode>
}

data class CatalogEpisode(val season: Int, val episode: Int, val title: String?)
