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

/** Optional lightweight title translation, independent of the full detail request. */
interface CatalogTranslationProvider : CatalogProvider {
    fun translation(profileId: String, media: TrackingTitle, language: String): CatalogTranslation?
}

/** Optional title-specific recommendations; similarity does not imply a franchise relationship. */
interface CatalogRelatedProvider : CatalogProvider {
    fun related(profileId: String, media: TrackingTitle, limit: Int): List<CatalogEntry>
}

/** Optional extension of related metadata without changing the existing provider ABI. */
interface CatalogFranchiseProvider : CatalogRelatedProvider {
    fun relatedSections(profileId: String, media: TrackingTitle, limit: Int): CatalogRelatedSections
}

/** Only preview metadata; never exposes a full movie or episode as a trailer. */
interface CatalogTrailerProvider : CatalogProvider {
    fun trailers(profileId: String, media: TrackingTitle): List<com.lagradost.cloudstream3.TrailerData>
}

/** Fetch only the requested season, including optional local-language episode translations. */
interface CatalogEpisodeMetadataProvider : CatalogEpisodeProvider {
    fun episodeMetadata(profileId: String, media: TrackingTitle, season: Int, language: String): List<CatalogEpisodeMetadata>
}

/** Localized fields are null when that language is unavailable; technical metadata is retained. */
interface CatalogLocalizedEpisodeProvider : CatalogEpisodeMetadataProvider {
    fun localizedEpisodeMetadata(profileId: String, media: TrackingTitle, season: Int, language: String): List<CatalogEpisodeMetadata>
}

/** Optional authenticated personal collections; distinct from local watch progress. */
interface CatalogLibraryProvider : CatalogProvider {
    fun librarySnapshot(profileId: String, limit: Int): CatalogLibrarySnapshot
}
