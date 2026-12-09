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

/** Optional, replaceable title-level preference capability. Null clears a previous opinion. */
interface TrackingTasteProvider : TrackingProvider {
    fun rate(profileId: String, media: TrackingTitle, liked: Boolean?): Boolean
}

/** Optional opt-in cross-device progress capability. Implementations keep credentials private. */
interface PlaybackSyncProvider : TrackingProvider {
    /** Opaque local authorization binding, stable across token refresh but never across a new login. */
    fun playbackAccountKey(profileId: String): String?
    fun playback(profileId: String, accountKey: String, limit: Int): List<PlaybackCheckpoint>
    fun savePlayback(profileId: String, accountKey: String, checkpoint: PlaybackCheckpoint): Boolean
    fun removePlayback(profileId: String, accountKey: String, remoteId: String): Boolean
}

/** Optional resolution of source-specific episode numbering before comparing or writing checkpoints. */
interface PlaybackCoordinateProvider : PlaybackSyncProvider {
    fun resolvePlayback(profileId: String, accountKey: String, checkpoint: PlaybackCheckpoint,
                        episodeTitle: String?, firstAiredMs: Long?): PlaybackCheckpoint?
}

/** Read-only next episodes derived from watched history, distinct from real paused playback. */
interface PlaybackNextEpisodeProvider : PlaybackSyncProvider {
    /** Return provider-verified playable next episodes at 0%, with no playback remoteId. */
    fun nextEpisodes(profileId: String, accountKey: String, limit: Int): List<PlaybackCheckpoint>
}
