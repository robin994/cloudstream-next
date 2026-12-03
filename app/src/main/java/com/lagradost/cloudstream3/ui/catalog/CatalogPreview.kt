package com.lagradost.cloudstream3.ui.catalog

import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.Rect
import android.net.Uri
import android.util.Log
import android.view.TextureView
import android.view.View
import android.webkit.ConsoleMessage
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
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
import java.net.URI

object CatalogPreviewPreferences {
    fun enabled(profile: String) = getKey<Boolean>("$profile/next_preview_enabled") ?: true
    fun muted(profile: String) = getKey<Boolean>("$profile/next_preview_muted") ?: true
    fun setEnabled(profile: String, value: Boolean) = setKey("$profile/next_preview_enabled", value)
    fun setMuted(profile: String, value: Boolean) = setKey("$profile/next_preview_muted", value)
}

data class PreviewMedia(val url: String, val mime: String, val headers: Map<String, String> = emptyMap(), val youtubeId: String? = null) {
    val externalOnly get() = mime == "text/html" && youtubeId == null
}

object CatalogPreviewResolver {
    private val videoId = Regex("[A-Za-z0-9_-]{11}")
    /** Match exact platform hosts, not lookalike domains or arbitrary embed HTML. */
    fun youtubeId(url: String): String? {
        val uri = runCatching { URI(url) }.getOrNull() ?: return null
        if (uri.scheme != "https" || uri.userInfo != null || (uri.port != -1 && uri.port != 443)) return null
        val parts = uri.path.orEmpty().trim('/').split('/')
        val id = when (uri.host?.lowercase()) {
            "youtu.be" -> parts.firstOrNull()
            "youtube.com", "www.youtube.com", "m.youtube.com", "www.youtube-nocookie.com", "youtube-nocookie.com" -> when (parts.firstOrNull()) {
                "watch" -> uri.rawQuery?.split('&')?.firstOrNull { it.startsWith("v=") }?.substringAfter('=')
                "embed", "shorts", "live", "v" -> parts.getOrNull(1)
                else -> null
            }
            else -> null
        }
        return id?.takeIf(videoId::matches)
    }
    private fun direct(data: TrailerData): PreviewMedia? {
        if (!data.raw || !data.extractorUrl.startsWith("https://") || youtubeId(data.extractorUrl) != null) return null
        val uri = runCatching { URI(data.extractorUrl) }.getOrNull() ?: return null
        if (uri.host.isNullOrBlank() || uri.userInfo != null) return null
        val path = uri.path.orEmpty().lowercase()
        val mime = when {
            path.endsWith(".m3u8") -> "application/x-mpegURL"
            path.endsWith(".mpd") -> "application/dash+xml"
            path.endsWith(".mp4") -> "video/mp4"
            path.endsWith(".webm") -> "video/webm"
            else -> return null
        }
        return PreviewMedia(data.extractorUrl, mime, data.headers + listOfNotNull(data.referer?.let { "Referer" to it }).toMap())
    }
    /** Never treat a YouTube watch page as a direct media URL or extract its video/audio tracks. */
    fun candidates(trailers: List<TrailerData>): List<PreviewMedia> {
        val direct = trailers.mapNotNull(::direct)
        val embeds = trailers.mapNotNull { data -> youtubeId(data.extractorUrl) }.distinct().map { id ->
            PreviewMedia("https://www.youtube.com/watch?v=$id", "application/x-youtube", youtubeId = id)
        }
        val external = trailers.filter { youtubeId(it.extractorUrl) == null && direct(it) == null }.mapNotNull { data ->
            val uri = runCatching { URI(data.extractorUrl) }.getOrNull()
            if (uri?.scheme == "https" && !uri.host.isNullOrBlank() && uri.userInfo == null) PreviewMedia(data.extractorUrl, "text/html") else null
        }.firstOrNull()
        return (direct + embeds + listOfNotNull(external)).distinctBy { it.url }.take(4)
    }
    suspend fun find(trailers: List<TrailerData>): PreviewMedia? = candidates(trailers).firstOrNull()

}

enum class PreviewState { IDLE, WAITING, LOADING, PLAYING, MANUAL, UNAVAILABLE, ENDED }

/** Separate bounded preview, not connected to watch history. YouTube is embedded in an unobstructed slot. */
@OptIn(UnstableApi::class)
class CatalogPreview(private val context: Context, private val texture: TextureView, private val embedSlot: FrameLayout,
                     private val changed: (PreviewState) -> Unit) {
    private var player: ExoPlayer? = null
    private var web: WebView? = null
    private var media: PreviewMedia? = null
    private var alternatives = ArrayDeque<PreviewMedia>()
    private var muted = true
    private var finished = false
    private var playing = false
    private val finish = Runnable { complete(PreviewState.ENDED) }
    private val timeout = Runnable { if (!playing) complete(PreviewState.UNAVAILABLE) }
    private fun visible(view: View): Boolean {
        val rect = Rect()
        return view.isShown && view.hasWindowFocus() && view.width > 0 && view.height > 0 && view.getGlobalVisibleRect(rect) &&
            rect.width().toLong() * rect.height() * 2 > view.width.toLong() * view.height
    }
    fun start(values: List<PreviewMedia>, mute: Boolean) {
        release()
        muted = mute
        alternatives = ArrayDeque(values.filterNot { it.externalOnly }.take(3))
        if (alternatives.isEmpty()) { complete(PreviewState.UNAVAILABLE); return }
        advance()
    }
    private fun advance() {
        val value = alternatives.removeFirstOrNull() ?: return
        media = value; finished = false
        embedSlot.visibility = if (value.youtubeId != null) View.VISIBLE else View.GONE
        changed(PreviewState.WAITING)
        embedSlot.post { viewportChanged() }
        texture.post { viewportChanged() }
    }
    fun viewportChanged() {
        val value = media ?: return
        if (finished) return
        val target = if (value.youtubeId != null) embedSlot else texture.parent as? View ?: return
        if (!visible(target)) {
            if (player != null || web != null) { releasePlayers(); changed(PreviewState.WAITING) }
            return
        }
        if (web != null || player != null) return
        if (value.youtubeId != null && (target.width / target.resources.displayMetrics.density < 200 || target.height / target.resources.displayMetrics.density < 200)) {
            complete(PreviewState.UNAVAILABLE); return
        }
        changed(PreviewState.LOADING)
        try {
            if (value.youtubeId != null) startYouTube(value.youtubeId) else startNative(value)
        } catch (e: Exception) { Log.w("NextPreview", "Preview initialization failed: ${e.javaClass.simpleName}"); complete(PreviewState.UNAVAILABLE) }
    }
    private fun armTimeout() { texture.removeCallbacks(timeout); texture.postDelayed(timeout, 20_000) }
    private fun markPlaying() {
        if (playing) return
        playing = true; texture.removeCallbacks(timeout); texture.removeCallbacks(finish)
        changed(PreviewState.PLAYING); texture.postDelayed(finish, 45_000)
    }
    private fun startNative(value: PreviewMedia) {
        texture.alpha = 0f; texture.visibility = View.VISIBLE
        val factory = DefaultHttpDataSource.Factory().setDefaultRequestProperties(value.headers).setConnectTimeoutMs(8000).setReadTimeoutMs(8000)
        val p = ExoPlayer.Builder(context).setMediaSourceFactory(DefaultMediaSourceFactory(context).setDataSourceFactory(factory)).build()
        player = p
        p.trackSelectionParameters = p.trackSelectionParameters.buildUpon().setMaxVideoSize(1280,720).setMaxVideoBitrate(2_500_000).build()
        p.setVideoTextureView(texture)
        p.addListener(object : Player.Listener {
            override fun onRenderedFirstFrame() { if (player === p) { texture.alpha = 1f; markPlaying() } }
            override fun onPlayerError(error: PlaybackException) { if (player === p) { Log.w("NextPreview", "Native preview error ${error.errorCode}"); complete(PreviewState.UNAVAILABLE) } }
            override fun onPlaybackStateChanged(state: Int) { if (state == Player.STATE_ENDED && player === p) complete(PreviewState.ENDED) }
        })
        mute(muted)
        p.setMediaItem(MediaItem.Builder().setUri(value.url).setMimeType(value.mime).build())
        armTimeout(); p.prepare(); p.playWhenReady = true
    }
    @Suppress("SetJavaScriptEnabled")
    private fun startYouTube(id: String) {
        val w = WebView(context)
        web = w
        w.setBackgroundColor(Color.BLACK)
        w.isFocusable = true
        w.settings.apply {
            javaScriptEnabled = true; domStorageEnabled = true; mediaPlaybackRequiresUserGesture = false
            allowFileAccess = false; allowContentAccess = false; mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
            setSupportMultipleWindows(false)
        }
        // Documented Android embed identity: base URL matching the real app package. Keep controls and ads intact.
        val origin = "https://${context.packageName}"
        w.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                if (!request.isForMainFrame) return false
                val uri = request.url
                if (request.hasGesture() && uri.scheme == "https") runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, uri)) }
                return true
            }
            override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
                if (web === view) complete(PreviewState.UNAVAILABLE)
                return true
            }
        }
        w.webChromeClient = object : WebChromeClient() {
            override fun onConsoleMessage(message: ConsoleMessage): Boolean {
                val msg = message.message()
                if (!msg.startsWith("NEXT_PREVIEW:")) return false
                // Dispatch out of the WebView callback before tearing down the view.
                embedSlot.post {
                    if (web !== w) return@post
                    when {
                        msg == "NEXT_PREVIEW:playing" -> { Log.i("NextPreview", "YouTube preview playing"); markPlaying() }
                        msg == "NEXT_PREVIEW:ended" -> complete(PreviewState.ENDED)
                        msg == "NEXT_PREVIEW:blocked" -> { texture.removeCallbacks(timeout); changed(PreviewState.MANUAL) }
                        msg.startsWith("NEXT_PREVIEW:error:") -> { Log.w("NextPreview", msg.take(64)); complete(PreviewState.UNAVAILABLE) }
                    }
                }
                return true
            }
        }
        embedSlot.addView(w, FrameLayout.LayoutParams(-1,-1))
        // No app artwork, gradient, or action overlay covers any part of the player.
        val html = """<!doctype html><html><head><meta name="viewport" content="width=device-width, initial-scale=1"><style>html,body,#player{margin:0;width:100%;height:100%;background:#000;overflow:hidden}</style></head><body><div id="player"></div><script>
            var player; var muted=${if (muted) "true" else "false"};
            function report(s){console.log('NEXT_PREVIEW:'+s)}
            function setMuted(v){muted=v;if(player&&player.mute){if(v)player.mute();else player.unMute();}}
            function onYouTubeIframeAPIReady(){player=new YT.Player('player',{width:'100%',height:'100%',videoId:'$id',playerVars:{autoplay:0,controls:1,playsinline:1,origin:'$origin'},events:{onReady:function(e){setMuted(muted);e.target.playVideo()},onStateChange:function(e){if(e.data===YT.PlayerState.PLAYING)report('playing');if(e.data===YT.PlayerState.ENDED)report('ended')},onError:function(e){report('error:'+e.data)},onAutoplayBlocked:function(){report('blocked')}}});}
            </script><script src="https://www.youtube.com/iframe_api"></script></body></html>""".trimIndent()
        armTimeout(); w.loadDataWithBaseURL("$origin/", html, "text/html", "UTF-8", null)
    }
    fun mute(value: Boolean) {
        muted = value
        player?.apply { volume = if (muted) 0f else 1f; setAudioAttributes(AudioAttributes.DEFAULT, !muted) }
        web?.evaluateJavascript("if(typeof setMuted==='function')setMuted($muted)", null)
    }
    private fun complete(state: PreviewState) {
        finished = true; releasePlayers(); embedSlot.visibility = View.GONE
        // A different officially declared trailer may permit embedding. Never retry a blocked video via another extraction path.
        if (state == PreviewState.UNAVAILABLE && alternatives.isNotEmpty()) { advance(); return }
        alternatives.clear(); changed(state)
    }
    private fun releasePlayers() {
        texture.removeCallbacks(finish); texture.removeCallbacks(timeout); texture.alpha = 0f
        val p = player; player = null; p?.clearVideoTextureView(texture); p?.release(); texture.visibility = View.GONE
        val w = web; web = null
        if (w != null) { embedSlot.removeView(w); runCatching { w.stopLoading(); w.destroy() } }
        playing = false
    }
    fun release() { alternatives.clear(); media = null; finished = true; releasePlayers(); embedSlot.visibility = View.GONE; changed(PreviewState.IDLE) }
}
