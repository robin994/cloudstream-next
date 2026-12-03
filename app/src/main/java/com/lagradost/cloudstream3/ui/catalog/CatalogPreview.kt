package com.lagradost.cloudstream3.ui.catalog

import android.content.Context
import android.view.TextureView
import android.view.View
import androidx.annotation.OptIn
import androidx.media3.common.AudioAttributes
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import com.lagradost.cloudstream3.CloudStreamApp.Companion.getKey
import com.lagradost.cloudstream3.CloudStreamApp.Companion.setKey
import com.lagradost.cloudstream3.TrailerData
import com.lagradost.cloudstream3.utils.ExtractorLinkType
import com.lagradost.cloudstream3.utils.loadExtractor
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.ConcurrentLinkedQueue

object CatalogPreviewPreferences {
    fun enabled(profile: String) = getKey<Boolean>("$profile/next_preview_enabled") ?: true
    fun muted(profile: String) = getKey<Boolean>("$profile/next_preview_muted") ?: true
    fun setEnabled(profile: String, value: Boolean) = setKey("$profile/next_preview_enabled", value)
    fun setMuted(profile: String, value: Boolean) = setKey("$profile/next_preview_muted", value)
}

data class PreviewMedia(val url: String, val mime: String, val headers: Map<String, String> = emptyMap())

object CatalogPreviewResolver {
    private fun direct(data: TrailerData): PreviewMedia? {
        if (!data.raw || !data.extractorUrl.startsWith("https://")) return null
        val path = runCatching { java.net.URI(data.extractorUrl).path.lowercase() }.getOrNull() ?: return null
        val mime = when {
            path.endsWith(".m3u8") -> "application/x-mpegURL"
            path.endsWith(".mpd") -> "application/dash+xml"
            path.endsWith(".mp4") -> "video/mp4"
            path.endsWith(".webm") -> "video/webm"
            else -> return null
        }
        return PreviewMedia(data.extractorUrl, mime, data.headers + listOfNotNull(data.referer?.let { "Referer" to it }).toMap())
    }
    suspend fun find(trailers: List<TrailerData>): PreviewMedia? = withTimeoutOrNull(12_000) {
        for (trailer in trailers.take(3)) {
            direct(trailer)?.let { return@withTimeoutOrNull it }
            // Reuse the pre-existing trailer extractor path only for declared trailer metadata.
            // No full-title stream extraction, page guessing or new access bypasses.
            if (!trailer.extractorUrl.startsWith("https://")) continue
            val links = ConcurrentLinkedQueue<com.lagradost.cloudstream3.utils.ExtractorLink>()
            try { loadExtractor(trailer.extractorUrl, trailer.referer, {}, { links.add(it) }) }
            catch (e: CancellationException) { throw e } catch (_: Exception) { continue }
            val best = links.filter { it.url.startsWith("https://") && it.type in setOf(ExtractorLinkType.VIDEO, ExtractorLinkType.M3U8, ExtractorLinkType.DASH) }
                .sortedWith(compareBy({ if (it.quality in 1..720) 0 else 1 }, { kotlin.math.abs(720 - it.quality) })).firstOrNull()
            if (best != null) return@withTimeoutOrNull PreviewMedia(best.url, best.type.getMimeType(), best.getAllHeaders())
        }
        null
    }
}

/** A short-lived preview decoder separate from watch history and the full-screen player. */
@OptIn(UnstableApi::class)
class CatalogPreview(private val context: Context, private val texture: TextureView) {
    private var player: ExoPlayer? = null
    private val finish = Runnable { release() }
    fun start(media: PreviewMedia, muted: Boolean) {
        release()
        texture.alpha = 0f
        texture.visibility = View.VISIBLE
        val factory = DefaultHttpDataSource.Factory().setDefaultRequestProperties(media.headers).setConnectTimeoutMs(8000).setReadTimeoutMs(8000)
        val p = ExoPlayer.Builder(context).setMediaSourceFactory(DefaultMediaSourceFactory(context).setDataSourceFactory(factory)).build()
        player = p
        p.trackSelectionParameters = p.trackSelectionParameters.buildUpon().setMaxVideoSize(1280,720).setMaxVideoBitrate(2_500_000).build()
        p.setVideoTextureView(texture)
        p.addListener(object : Player.Listener {
            override fun onRenderedFirstFrame() { if (player === p) texture.alpha = 1f }
            override fun onPlayerError(error: PlaybackException) { if (player === p) release() }
            override fun onPlaybackStateChanged(state: Int) { if (state == Player.STATE_ENDED && player === p) release() }
        })
        mute(muted)
        p.setMediaItem(MediaItem.Builder().setUri(media.url).setMimeType(media.mime).build())
        p.prepare(); p.playWhenReady = true
        texture.postDelayed(finish, 45_000)
    }
    fun mute(muted: Boolean) { player?.apply { volume = if (muted) 0f else 1f; setAudioAttributes(AudioAttributes.DEFAULT, !muted) } }
    fun release() {
        texture.removeCallbacks(finish); texture.alpha = 0f
        val p = player; player = null; p?.clearVideoTextureView(texture); p?.release()
        texture.visibility = View.GONE
    }
}
