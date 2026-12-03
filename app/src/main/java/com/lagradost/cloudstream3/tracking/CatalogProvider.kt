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

/** Search and details are independent metadata capabilities, not video availability. */
interface CatalogMetadataProvider : CatalogProvider {
    fun search(profileId: String, query: String, limit: Int): List<CatalogEntry>
    fun details(profileId: String, media: TrackingTitle, language: String): CatalogInfo?
}

data class CatalogInfo(
    val entry: CatalogEntry,
    val aliases: List<String>,
    val localizedTitle: String?,
    val localizedOverview: String?,
    val genres: List<String>,
    val runtimeMinutes: Int?,
    val certification: String?,
    val rating: Double?,
    val logoUrl: String?,
    val tagline: String?,
)

/** Only preview metadata; never exposes a full movie or episode as a trailer. */
interface CatalogTrailerProvider : CatalogProvider {
    fun trailers(profileId: String, media: TrackingTitle): List<com.lagradost.cloudstream3.TrailerData>
}
