package com.lagradost.cloudstream3.tracking

import android.content.Context
import com.lagradost.cloudstream3.mvvm.logError
import dev.cloudstream.next.bundled.trakt.TraktTrackingExtension

/** Built-in distribution of the replaceable extension; no download or login is required to load it. */
internal object BundledTracking {
    private var extension: TraktTrackingExtension? = null

    @Synchronized fun ensureLoaded(context: Context) {
        if (extension != null) return
        val instance = TraktTrackingExtension().apply {
            filename = TrackingProviderRegistry.BUNDLED_TRAKT_OWNER
        }
        try {
            instance.load(context.applicationContext)
            extension = instance
        } catch (e: Exception) {
            instance.beforeUnload()
            TrackingRegistry.providers.unregister(TrackingProviderRegistry.BUNDLED_TRAKT_OWNER)
            logError(e)
        }
    }
}
