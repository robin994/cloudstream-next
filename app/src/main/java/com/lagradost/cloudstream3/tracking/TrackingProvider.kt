package com.lagradost.cloudstream3.tracking

import android.content.Context

/** Versioned, Android plugin-facing contract. No streaming URLs or vendor account tokens cross this boundary.
 * Network methods are called on an IO thread; configure is called on the main thread. */
interface TrackingProvider {
    val id: String
    val name: String
    val apiVersion: Int get() = 1
    fun isConnected(profileId: String): Boolean
    fun configure(context: Context, profileId: String, onChanged: Runnable)
    fun recommendations(profileId: String, limit: Int): List<TrackingTitle>
    fun history(profileId: String, limit: Int): List<TrackingEvent>
    /** Return true only if this exact watch was accepted, never on a failed or ambiguous lookup. */
    fun record(profileId: String, event: TrackingEvent): Boolean
}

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

/** Optional, replaceable title-level preference capability. Null clears a previous opinion. */
interface TrackingTasteProvider : TrackingProvider {
    fun rate(profileId: String, media: TrackingTitle, liked: Boolean?): Boolean
}

data class TrackingTaste(val media: TrackingTitle, val liked: Boolean?, val revision: String)
