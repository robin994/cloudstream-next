package com.lagradost.cloudstream3.tracking

/** Platform-neutral catalog and tracking values. Existing plugin package and constructors remain unchanged. */
enum class TrackingKind { MOVIE, SHOW, ANIME }

data class TrackingTitle(
    val title: String,
    val kind: TrackingKind,
    val year: Int?,
    val ids: Map<String, String>,
    val posterUrl: String? = null,
)

data class TrackingEvent(
    val id: String,
    val media: TrackingTitle,
    val season: Int?,
    val episode: Int?,
    val watchedAtMs: Long,
)


enum class CatalogSection { TRENDING, WATCHLIST, RECOMMENDED, UPCOMING, POPULAR, ANTICIPATED }

data class CatalogEntry(
    val media: TrackingTitle,
    val backdropUrl: String?,
    val overview: String?,
    val releaseAtMs: Long?,
    val releaseLabel: String?,
)

/** Display text only. Never replaces the canonical title used for playback matching. */
data class CatalogTranslation(val title: String?, val overview: String?)

/** Explicit work relationships and general similarity are distinct metadata. */
data class CatalogRelatedSections(
    val franchise: List<CatalogEntry>,
    val recommendations: List<CatalogEntry>,
)

data class CatalogEpisode(val season: Int, val episode: Int, val title: String?)

/** Optional episode artwork and descriptive data; old CatalogEpisode ABI is unchanged. */
data class CatalogEpisodeMetadata(
    val season: Int,
    val episode: Int,
    val title: String?,
    val overview: String?,
    val imageUrl: String?,
    val runtimeMinutes: Int?,
    val rating: Double?,
    val firstAiredMs: Long?,
)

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

data class TrackingTaste(val media: TrackingTitle, val liked: Boolean?, val revision: String)

/** Provider-reported personal collections. A completed series has evidence of all aired episodes watched. */
data class CatalogLibrarySnapshot(
    val watching: List<TrackingTitle> = emptyList(),
    val completed: List<TrackingTitle> = emptyList(),
    val favorites: List<TrackingTitle> = emptyList(),
)

/** Provider-neutral playback checkpoint. Percent is portable; source duration may differ between devices. */
data class PlaybackCheckpoint(
    val media: TrackingTitle,
    val season: Int?,
    val episode: Int?,
    val percent: Double,
    val updatedAtMs: Long,
    val durationMs: Long? = null,
    val remoteId: String? = null,
    val backdropUrl: String? = null,
)
