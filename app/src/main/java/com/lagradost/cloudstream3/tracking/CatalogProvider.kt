package com.lagradost.cloudstream3.tracking

/** Optional capability of a tracking extension. Existing API-v1 tracking plugins remain binary compatible.
 * These are metadata only: an entry never promises that a video is available. */
interface CatalogProvider : TrackingProvider {
    fun catalog(profileId: String, section: CatalogSection, limit: Int): List<CatalogEntry>
}

/** Optional series metadata; loading these coordinates never queries a playback extension. */
interface CatalogEpisodeProvider : CatalogProvider {
    fun episodes(profileId: String, media: TrackingTitle): List<CatalogEpisode>
}

/** Search and details are independent metadata capabilities, not video availability. */
interface CatalogMetadataProvider : CatalogProvider {
    fun search(profileId: String, query: String, limit: Int): List<CatalogEntry>
    fun details(profileId: String, media: TrackingTitle, language: String): CatalogInfo?
}

/** Only preview metadata; never exposes a full movie or episode as a trailer. */
interface CatalogTrailerProvider : CatalogProvider {
    fun trailers(profileId: String, media: TrackingTitle): List<com.lagradost.cloudstream3.TrailerData>
}

/** Fetch only the requested season, including optional local-language episode translations. */
interface CatalogEpisodeMetadataProvider : CatalogEpisodeProvider {
    fun episodeMetadata(profileId: String, media: TrackingTitle, season: Int, language: String): List<CatalogEpisodeMetadata>
}

/** Optional authenticated personal collections; distinct from local watch progress. */
interface CatalogLibraryProvider : CatalogProvider {
    fun librarySnapshot(profileId: String, limit: Int): CatalogLibrarySnapshot
}
