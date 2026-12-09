package com.lagradost.cloudstream3.ui.catalog

import android.graphics.Color
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.drawable.Drawable
import android.graphics.ColorFilter
import android.graphics.PixelFormat
import android.content.Intent
import android.net.Uri
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.StateListDrawable
import android.text.TextUtils
import androidx.core.view.doOnLayout
import androidx.core.view.updateLayoutParams
import java.util.Locale
import android.os.Bundle
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.TextureView
import androidx.lifecycle.Lifecycle
import com.lagradost.cloudstream3.APIHolder
import com.lagradost.cloudstream3.LoadResponse
import com.lagradost.cloudstream3.TrailerData
import com.lagradost.cloudstream3.AnimeLoadResponse
import com.lagradost.cloudstream3.EpisodeResponse
import com.lagradost.cloudstream3.TvSeriesLoadResponse
import com.lagradost.cloudstream3.mvvm.Resource
import com.lagradost.cloudstream3.ui.APIRepository
import com.lagradost.cloudstream3.tracking.CatalogTrailerProvider
import com.lagradost.cloudstream3.tracking.TrackingTasteProvider
import com.lagradost.cloudstream3.tracking.TasteJournal
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.NumberPicker
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.core.view.isVisible
import androidx.fragment.app.Fragment
import androidx.lifecycle.lifecycleScope
import com.lagradost.cloudstream3.CloudStreamApp.Companion.setKey
import com.lagradost.cloudstream3.DubStatus
import com.lagradost.cloudstream3.R
import com.lagradost.cloudstream3.ui.livetv.ChannelNumberDialog
import com.lagradost.cloudstream3.tracking.CatalogEntry
import com.lagradost.cloudstream3.tracking.CatalogTranslation
import com.lagradost.cloudstream3.tracking.CatalogInfo
import com.lagradost.cloudstream3.tracking.CatalogMetadataProvider
import com.lagradost.cloudstream3.tracking.CatalogRelatedProvider
import com.lagradost.cloudstream3.tracking.CatalogEpisode
import com.lagradost.cloudstream3.tracking.CatalogEpisodeProvider
import com.lagradost.cloudstream3.tracking.CatalogEpisodeMetadata
import com.lagradost.cloudstream3.tracking.CatalogEpisodeMetadataProvider
import com.lagradost.cloudstream3.tracking.CatalogLocalizedEpisodeProvider
import com.lagradost.cloudstream3.tracking.TrackingJournal
import com.lagradost.cloudstream3.tracking.TrackingKind
import com.lagradost.cloudstream3.tracking.TrackingRegistry
import com.lagradost.cloudstream3.tracking.TrackingTitle
import com.lagradost.cloudstream3.ui.home.HomeViewModel
import com.lagradost.cloudstream3.ui.player.GeneratorPlayer
import com.lagradost.cloudstream3.ui.result.getId
import com.lagradost.cloudstream3.ui.settings.Globals.EMULATOR
import com.lagradost.cloudstream3.ui.settings.Globals.TV
import com.lagradost.cloudstream3.ui.settings.Globals.isLayout
import com.lagradost.cloudstream3.utils.DOWNLOAD_HEADER_CACHE
import com.lagradost.cloudstream3.utils.DataStoreHelper
import com.lagradost.cloudstream3.utils.ImageLoader.loadImage
import com.lagradost.cloudstream3.utils.UIHelper.getResourceColor
import com.lagradost.cloudstream3.utils.UIHelper.navigate
import com.lagradost.cloudstream3.utils.downloader.DownloadObjects
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/** Catalog product details are independent of playback providers. The resolver is constructed only on Play. */
class CatalogDetailFragment : Fragment() {
    companion object {
        fun arguments(entry: CatalogEntry): Bundle = Bundle().apply {
            putString("title", entry.media.title); putString("kind", entry.media.kind.name)
            entry.media.year?.let { putInt("year", it) }
            putBundle("ids", Bundle().apply { entry.media.ids.forEach { (key, value) -> putString(key, value) } })
            putString("poster", entry.media.posterUrl); putString("backdrop", entry.backdropUrl)
            putString("overview", entry.overview); putString("releaseLabel", entry.releaseLabel)
            entry.releaseAtMs?.let { putLong("release", it) }
        }
        fun read(data: Bundle?): CatalogEntry? = data?.let { b -> runCatching {
            val ids = b.getBundle("ids")?.let { bundle -> bundle.keySet().mapNotNull { key -> bundle.getString(key)?.let { key to it } }.toMap() }.orEmpty()
            CatalogEntry(TrackingTitle(requireNotNull(b.getString("title")), TrackingKind.valueOf(requireNotNull(b.getString("kind"))),
                b.getInt("year").takeIf { b.containsKey("year") }, ids, b.getString("poster")), b.getString("backdrop"), b.getString("overview"),
                b.getLong("release").takeIf { b.containsKey("release") }, b.getString("releaseLabel"))
        }.getOrNull() }
    }
    private fun validCloudResume(): Boolean {
        val session = com.lagradost.cloudstream3.tracking.PlaybackSync.active(profile) ?: return false
        return arguments?.getString("cloudResumeProfile") == session.identity && arguments?.getString("cloudResumeBinding") == session.binding
    }
    private var coordinates = CatalogCoordinates()
    private var episodeTitle: String? = null
    private var entry: CatalogEntry? = null
    private var episodes: List<CatalogEpisode>? = null
    private var localEpisodeMetadata = emptyMap<Pair<Int,Int>, CatalogEpisodeMetadata>()
    private var explicitEpisodeCoordinates = emptySet<Pair<Int,Int>>()
    private var unseasonedEpisodeNumbers = emptySet<Int>()
    private var singleSeasonConfirmed = false
    private val enrichedEpisodes = mutableMapOf<Int,List<CatalogEpisodeMetadata>>()
    private var metadataJob: Job? = null
    private var animeFillerJob: Job? = null
    private var animeMetadataPage: LoadResponse? = null
    private var animeOrder: EpisodeTitleCatalog.AnimeResult? = null
    private var animeDescriptionJob: Job? = null
    private data class AnimeDescriptionRequest(val identity: String, val provider: CatalogLocalizedEpisodeProvider?, val language: String, val media: TrackingTitle)
    private var animeDescriptionRequest: AnimeDescriptionRequest? = null
    private val animeDescriptions = mutableMapOf<Pair<Int,Int>,CatalogEpisodeMetadata>()
    private val requestedAnimeDescriptions = mutableSetOf<Pair<Int,Int>>()
    private var localizedAnimeTitles = emptySet<Pair<Int,Int>>()
    private val trackerEpisodeCoordinates = mutableSetOf<Pair<Int,Int>>()
    private val localizedEpisodeDescriptions = mutableSetOf<Pair<Int,Int>>()
    private var publicEpisodeAttribution: String? = null
    private var animeFillerCoordinates = emptySet<Pair<Int,Int>>()
    private var metadataSeason: Int? = null
    private var metadataProvider: CatalogEpisodeMetadataProvider? = null
    private var metadataSeries: TrackingTitle? = null
    private fun resetEpisodeMetadata() {
        metadataJob?.cancel(); metadataJob = null; metadataSeason = null
        animeFillerJob?.cancel(); animeFillerJob = null; animeFillerCoordinates = emptySet()
        animeDescriptionJob?.cancel(); animeDescriptionJob = null; animeOrder = null; animeDescriptionRequest = null
        animeDescriptions.clear(); requestedAnimeDescriptions.clear(); localizedEpisodeDescriptions.clear()
        animeMetadataPage = null; localizedAnimeTitles = emptySet(); publicEpisodeAttribution = null
        trackerEpisodeCoordinates.clear()
        metadataProvider = null; metadataSeries = null; enrichedEpisodes.clear()
        localEpisodeMetadata = emptyMap(); explicitEpisodeCoordinates = emptySet(); unseasonedEpisodeNumbers = emptySet(); singleSeasonConfirmed = false
    }
    private var playback: Job? = null
    private var episodeJob: Job? = null
    private var infoJob: Job? = null
    private var relatedJob: Job? = null
    private data class RelatedRequest(val profile: String, val identity: String, val provider: CatalogRelatedProvider, val media: TrackingTitle)
    private var relatedRequest: RelatedRequest? = null
    private var franchiseShelf: CatalogRelatedShelf? = null
    private var relatedShelf: CatalogRelatedShelf? = null
    private var sourceJob: Job? = null
    private var sourcePage: LoadResponse? = null
    private var sourceSelect: TextView? = null
    private var previewJob: Job? = null
    private var preview: CatalogPreview? = null
    private var previewButton: TextView? = null
    private var muteButton: TextView? = null
    private var previewMedia: PreviewMedia? = null
    private var previewCandidates: List<PreviewMedia> = emptyList()
    private var previewAttempted = false
    private var previewFallback: TextView? = null
    private var previewState = PreviewState.IDLE
    private var overviewExpanded = false
    private var overviewLines = 3
    private var overviewHasMore = false
    private var heroHeight = 0
    private var like: TextView? = null
    private var dislike: TextView? = null
    private var info: CatalogInfo? = null
    private var localizedDetail: CatalogTranslation? = null
    private var overviewAction: TextView? = null
    private var art: ImageView? = null
    private var titleView: TextView? = null
    private var metaView: TextView? = null
    private var taglineView: TextView? = null
    private var overviewView: TextView? = null
    private var attribution: TextView? = null
    private var episodePanel: LinearLayout? = null
    private var episodeRows: LinearLayout? = null
    private var seasonButton: TextView? = null
    private var rangeButton: TextView? = null
    private var jumpButton: TextView? = null
    private var previousEpisodes: TextView? = null
    private var nextEpisodes: TextView? = null
    private var episodeMessage: TextView? = null
    private var seasonPage = 0
    private var visibleSeason: Int? = null
    private var episodeLoading = false
    private var preferSavedResume = true
    private var play: TextView? = null
    private var selection: TextView? = null
    private var save: TextView? = null
    private var remind: TextView? = null
    private var audio: TextView? = null
    private var status: TextView? = null
    private var spinner: ProgressBar? = null
    private var cancel: TextView? = null
    private var selectionChanged = false
    private var profile = ""
    private fun dp(value: Int) = (value * resources.displayMetrics.density + .5f).toInt()
    private fun label(size: Float, color: Int, bold: Boolean = false) = TextView(requireContext()).apply {
        textSize = size; setTextColor(color)
        if (bold) typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
    }
    private fun button(res: Int, primary: Boolean = false, action: () -> Unit) = label(15f, if (primary) Color.BLACK else Color.WHITE, true).apply {
        setText(res); isFocusable = true; isClickable = true; gravity = Gravity.CENTER; minHeight = dp(46)
        setPadding(dp(18), dp(10), dp(18), dp(10)); maxLines = 2
        fun shape(color: Int, focused: Boolean = false) = GradientDrawable().apply {
            setColor(color); cornerRadius = dp(24).toFloat()
            if (focused) setStroke(dp(3), if (primary) 0xff81d8d0.toInt() else Color.WHITE)
        }
        background = StateListDrawable().apply {
            addState(intArrayOf(-android.R.attr.state_enabled), shape(0xff565656.toInt()))
            addState(intArrayOf(android.R.attr.state_focused), shape(if (primary) Color.WHITE else 0xff4b4b4b.toInt(), true))
            addState(intArrayOf(android.R.attr.state_pressed), shape(0xffaaaaaa.toInt()))
            addState(intArrayOf(), shape(if (primary) Color.WHITE else 0xdd343434.toInt()))
        }
        layoutParams = LinearLayout.LayoutParams(-2, -2).apply { marginEnd = dp(10); topMargin = dp(8) }
        setOnClickListener { action() }
    }
    private fun iconButton(res: Int, action: () -> Unit) = button(res, action = action).apply {
        text = ""; contentDescription = getString(res); minHeight = dp(44); minimumWidth = dp(44)
        setPadding(dp(9), dp(9), dp(9), dp(9)); textSize = 23f; maxLines = 1
        layoutParams = LinearLayout.LayoutParams(dp(46), dp(46)).apply { marginEnd = dp(7); topMargin = dp(4) }
        background = StateListDrawable().apply {
            fun shape(color: Int, focus: Boolean = false, selected: Boolean = false) = GradientDrawable().apply {
                setColor(color); cornerRadius = dp(23).toFloat()
                if (focus || selected) setStroke(dp(if (focus) 3 else 2), if (selected) 0xff81d8d0.toInt() else Color.WHITE)
            }
            addState(intArrayOf(-android.R.attr.state_enabled), shape(0x44333333))
            addState(intArrayOf(android.R.attr.state_focused, android.R.attr.state_selected), shape(0xff505050.toInt(),true,true))
            addState(intArrayOf(android.R.attr.state_focused), shape(0xff404040.toInt(),true))
            addState(intArrayOf(android.R.attr.state_selected), shape(0xff354b49.toInt(),selected=true))
            addState(intArrayOf(), shape(0xbb282828.toInt()))
        }
    }
    private fun inlineLink(res: Int, action: () -> Unit) = label(13f, Color.WHITE, true).apply {
        setText(res); paintFlags = paintFlags or Paint.UNDERLINE_TEXT_FLAG; isFocusable = true; isClickable = true
        minHeight = dp(32); gravity = Gravity.CENTER_VERTICAL; setPadding(dp(2),dp(2),dp(8),dp(2))
        layoutParams = LinearLayout.LayoutParams(-2,-2)
        setOnFocusChangeListener { _, focused -> setTextColor(if (focused) 0xff81d8d0.toInt() else Color.WHITE) }
        setOnClickListener { action() }
    }
    private fun applyToggleIcon(view: TextView?, video: Boolean, enabled: Boolean, description: Int) {
        view?.apply {
            text = ""; contentDescription = getString(description); isSelected = enabled
            val icon = PreviewToggleDrawable(video, enabled).apply { setBounds(0,0,dp(26),dp(26)) }
            setCompoundDrawables(icon, null, null, null)
        }
    }
    private class PreviewToggleDrawable(private val video: Boolean, private val enabled: Boolean) : Drawable() {
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { strokeCap=Paint.Cap.ROUND; strokeJoin=Paint.Join.ROUND }
        override fun draw(canvas: Canvas) {
            canvas.save(); canvas.translate(bounds.left.toFloat(), bounds.top.toFloat()); canvas.scale(bounds.width()/24f,bounds.height()/24f)
            paint.color = if (enabled) Color.WHITE else 0xffb0b0b0.toInt(); paint.style=Paint.Style.STROKE; paint.strokeWidth=if (enabled) 2.6f else 1.65f
            if (video) {
                canvas.drawRoundRect(2f,5f,15f,19f,2f,2f,paint)
                canvas.drawPath(Path().apply { moveTo(15f,10f); lineTo(22f,6f); lineTo(22f,18f); lineTo(15f,14f) },paint)
            } else {
                canvas.drawPath(Path().apply { moveTo(3f,9f); lineTo(7f,9f); lineTo(12f,4f); lineTo(12f,20f); lineTo(7f,15f); lineTo(3f,15f); close() },paint)
                canvas.drawArc(9f,7f,20f,17f,-55f,110f,false,paint)
                canvas.drawArc(7f,3f,24f,21f,-55f,110f,false,paint)
            }
            if (!enabled) {
                paint.color=0xff252525.toInt(); paint.strokeWidth=4.5f; canvas.drawLine(2f,2f,22f,22f,paint)
                paint.color=0xffdddddd.toInt(); paint.strokeWidth=2f; canvas.drawLine(2f,2f,22f,22f,paint)
            }
            canvas.restore()
        }
        override fun setAlpha(alpha: Int) { paint.alpha=alpha }
        override fun setColorFilter(filter: ColorFilter?) { paint.colorFilter=filter }
        @Deprecated("Deprecated in Android") override fun getOpacity() = PixelFormat.TRANSLUCENT
    }
    /** Measure the text separately: expanding the synopsis grows the hero instead of clipping it
     * or letting the backdrop's intrinsic image dimensions dictate the scroll height. */
    private class AdaptiveHero(context: android.content.Context) : FrameLayout(context) {
        var caption: View? = null
        override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
            val content = caption
            if (content == null || View.MeasureSpec.getMode(heightMeasureSpec) == View.MeasureSpec.EXACTLY) {
                super.onMeasure(widthMeasureSpec, heightMeasureSpec); return
            }
            val params = content.layoutParams as FrameLayout.LayoutParams
            val width = View.MeasureSpec.getSize(widthMeasureSpec)
            params.width = (width * .56f).toInt()
            content.measure(View.MeasureSpec.makeMeasureSpec(params.width, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED))
            val height = maxOf(minimumHeight, content.measuredHeight + params.topMargin + params.bottomMargin)
            super.onMeasure(widthMeasureSpec, View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY))
        }
    }
    private fun row() = LinearLayout(requireContext()).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; clipChildren = false; clipToPadding = false }
    private fun column() = LinearLayout(requireContext()).apply { orientation = LinearLayout.VERTICAL; clipChildren = false; clipToPadding = false }
    private fun textSpace(view: TextView, top: Int) = view.apply { setPadding(0, dp(top), 0, 0) }
    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View {
        val ctx = requireContext()
        val item = read(arguments) ?: return TextView(ctx).apply { setText(R.string.next_catalog_no_titles) }
        val previousEntry = entry
        val currentProfile = DataStoreHelper.currentAccount
        if (profile.isNotEmpty() && profile != currentProfile) { resetEpisodeMetadata(); info = null; localizedDetail = null; episodes = null; visibleSeason = null; seasonPage = 0; sourcePage = null; previewMedia = null; previewCandidates = emptyList() }
        profile = currentProfile
        entry = previousEntry?.takeIf { old -> CatalogIdentity.same(old.media, item.media) || sourcePage != null } ?: item
        savedInstanceState?.let { data ->
            overviewExpanded = data.getBoolean("overviewExpanded")
            coordinates = CatalogCoordinates(data.getInt("season", 1), data.getInt("episode", 1), data.getString("audio")?.let { runCatching { DubStatus.valueOf(it) }.getOrNull() })
            episodeTitle = data.getString("episodeTitle"); selectionChanged = data.getBoolean("selectionChanged")
            preferSavedResume = data.getBoolean("preferSavedResume",true)
            visibleSeason = data.getInt("visibleEpisodeSeason").takeIf { data.containsKey("visibleEpisodeSeason") }
            seasonPage = data.getInt("visibleEpisodePage", 0)
        }
        if (savedInstanceState == null && arguments?.containsKey("resumeId") == true && !selectionChanged) {
            coordinates = CatalogCoordinates(arguments?.getInt("resumeSeason",1) ?: 1, (arguments?.getInt("resumeEpisode",1) ?: 1).coerceAtLeast(0), arguments?.getInt("sourceParent")?.let(DataStoreHelper::getDub))
            selectionChanged = true
        }
        if (savedInstanceState == null && arguments?.containsKey("cloudResumePercent") == true && validCloudResume()) {
            coordinates = CatalogCoordinates(arguments?.getInt("resumeSeason",1) ?: 1,arguments?.getInt("resumeEpisode",1) ?: 1)
            selectionChanged = true
        }
        val wide = resources.configuration.screenWidthDp >= 720 || isLayout(TV or EMULATOR)
        val bg = 0xff101010.toInt()
        val root = ScrollView(ctx).apply { isFillViewport = true; isVerticalScrollBarEnabled = false; overScrollMode = View.OVER_SCROLL_NEVER; setBackgroundColor(bg); clipToPadding = false }
        val body = column()
        root.addView(body, FrameLayout.LayoutParams(-1, -2))
        val hero = AdaptiveHero(ctx).apply { setBackgroundColor(bg); clipChildren = false }
        art = ImageView(ctx).apply { scaleType = ImageView.ScaleType.CENTER_CROP; loadImage(item.backdropUrl ?: item.media.posterUrl) }
        hero.addView(art, FrameLayout.LayoutParams(-1, -1))
        val texture = TextureView(ctx).apply { alpha = 0f; visibility = View.GONE; isFocusable = false; importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO }
        hero.addView(texture, FrameLayout.LayoutParams(-1, -1))
        val embedSlot = FrameLayout(ctx).apply { visibility = View.GONE; clipChildren = true; setBackgroundColor(Color.BLACK) }
        preview = CatalogPreview(ctx, texture, embedSlot) { state -> previewState = state; updatePreviewControls() }
        previewAttempted = false
        hero.addOnLayoutChangeListener { _,_,_,_,_,_,_,_,_ -> heroHeight = hero.height; preview?.viewportChanged() }
        embedSlot.addOnLayoutChangeListener { _,_,_,_,_,_,_,_,_ -> preview?.viewportChanged() }
        root.setOnScrollChangeListener { _, _, _, _, _ -> preview?.viewportChanged(); if (!previewAttempted) maybePreview() }
        val windowFocus = android.view.ViewTreeObserver.OnWindowFocusChangeListener { preview?.viewportChanged() }
        root.viewTreeObserver.addOnWindowFocusChangeListener(windowFocus)
        root.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(v: View) = Unit
            override fun onViewDetachedFromWindow(v: View) { if (v.viewTreeObserver.isAlive) v.viewTreeObserver.removeOnWindowFocusChangeListener(windowFocus) }
        })
        if (wide) hero.addView(View(ctx).apply {
            background = GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT, intArrayOf(bg, 0xf0101010.toInt(), 0x90101010.toInt(), 0x00101010))
        }, FrameLayout.LayoutParams(-1, -1))
        hero.addView(View(ctx).apply { background = GradientDrawable(GradientDrawable.Orientation.BOTTOM_TOP, intArrayOf(bg, 0x77101010, 0x00101010)) }, FrameLayout.LayoutParams(-1, -1))
        val back = button(R.string.next_catalog_back) { activity?.onBackPressedDispatcher?.onBackPressed() }.apply {
            text = "‹  " + getString(R.string.next_catalog_back); minHeight = dp(40); textSize = 14f
        }
        hero.addView(back, FrameLayout.LayoutParams(-2, -2, Gravity.TOP or Gravity.START).apply { topMargin = dp(20); marginStart = dp(if (wide) 36 else 16) })
        val previewControls = row()
        previewButton = iconButton(R.string.next_preview_enabled) {
            val enabled = !CatalogPreviewPreferences.enabled(profile)
            CatalogPreviewPreferences.setEnabled(profile, enabled); updatePreviewControls()
            if (enabled) { previewAttempted = false; maybePreview() } else stopPreview()
        }.also(previewControls::addView)
        muteButton = iconButton(R.string.next_preview_muted) {
            val muted = !CatalogPreviewPreferences.muted(profile)
            CatalogPreviewPreferences.setMuted(profile, muted); preview?.mute(muted); updatePreviewControls()
        }.also(previewControls::addView)
        hero.addView(previewControls, FrameLayout.LayoutParams(-2,-2,Gravity.TOP or Gravity.END).apply { topMargin = dp(12); marginEnd = dp(if (wide) 24 else 4) })
        val caption = column().apply { setPadding(dp(if (wide) 40 else 20), dp(8), dp(20), dp(if (wide) 28 else 12)) }
        titleView = label(if (wide) 36f else 29f, Color.WHITE, true).apply { maxLines = if (wide) 2 else 3; ellipsize = TextUtils.TruncateAt.END; letterSpacing = -0.02f; text = item.media.title }
        caption.addView(titleView)
        metaView = textSpace(label(14f, 0xffd0d0d0.toInt(), true), 10).apply { maxLines = 3 }
        caption.addView(metaView)
        taglineView = textSpace(label(16f, 0xffd9d9d9.toInt(), true), 14).apply { maxLines = 2; ellipsize = TextUtils.TruncateAt.END; isVisible = false }
        overviewLines = if (wide) 3 else 6
        overviewView = textSpace(label(15f, 0xffededed.toInt()), 12).apply {
            maxLines = if (overviewExpanded) Int.MAX_VALUE else overviewLines; ellipsize = if (overviewExpanded) null else TextUtils.TruncateAt.END
            setLineSpacing(dp(2).toFloat(), 1f)
            addOnLayoutChangeListener { _,_,_,_,_,_,_,_,_ -> updateOverviewLink() }
        }
        val overviewButton = inlineLink(R.string.next_catalog_more_overview) {
            overviewExpanded = !overviewExpanded
            overviewView?.apply { maxLines = if (overviewExpanded) Int.MAX_VALUE else overviewLines; ellipsize = if (overviewExpanded) null else TextUtils.TruncateAt.END }
            updateOverviewLink()
        }.apply { isVisible = false }
        overviewAction = overviewButton
        val actions = row()
        play = button(R.string.next_catalog_play, true) { startPlayback() }.also { actions.addView(it, LinearLayout.LayoutParams(-2,-2).apply { marginEnd = dp(10); topMargin = dp(8) }) }
        save = button(R.string.next_catalog_save) {
            if (DataStoreHelper.currentAccount == profile) entry?.let { current -> CatalogStore.toggle(profile, current.media); updateActions() }
        }.also { actions.addView(it, LinearLayout.LayoutParams(-2,-2).apply { topMargin = dp(8) }) }
        val extras = row()
        if (item.media.kind != TrackingKind.MOVIE || arguments?.getBoolean("sourceKindUnknown") == true) {
            selection = button(R.string.next_catalog_episodes) { chooseEpisodes() }.also { extras.addView(it, LinearLayout.LayoutParams(-2,-2).apply { marginEnd = dp(8); topMargin = dp(8) }) }
            if (item.media.kind == TrackingKind.ANIME || arguments?.getBoolean("sourceKindUnknown") == true) audio = button(R.string.next_audio_all) { chooseAudio() }.also { extras.addView(it, LinearLayout.LayoutParams(-2,-2).apply { topMargin = dp(8) }) }
        }
        remind = button(R.string.next_catalog_reminder) {
            val current = entry ?: return@button
            if (DataStoreHelper.currentAccount != profile || !future(current)) return@button
            val result = ReleaseReminder.toggle(ctx, profile, current)
            Toast.makeText(ctx, when (result) { true -> R.string.next_catalog_reminder_set; false -> R.string.next_catalog_reminder_cancelled; null -> R.string.next_catalog_reminder_unavailable }, Toast.LENGTH_LONG).show()
            updateActions()
        }.also { actions.addView(it, LinearLayout.LayoutParams(-2,-2).apply { topMargin = dp(8) }) }
        like = iconButton(R.string.next_taste_like) { chooseTaste(true) }.apply { text = "👍" }.also(actions::addView)
        dislike = iconButton(R.string.next_taste_dislike) { chooseTaste(false) }.apply { text = "👎" }.also(actions::addView)
        previewFallback = inlineLink(R.string.next_preview_open) {
            previewMedia?.url?.let { url -> runCatching { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) } }
        }.apply { isVisible = false }
        // Keep taste feedback immediately beside the list action.
        // On wide screens the backdrop fills the right side; controls and synopsis remain readable on the left.
        if (wide) {
            caption.addView(taglineView); caption.addView(overviewView); caption.addView(overviewButton); caption.addView(actions); caption.addView(extras)
            caption.addView(previewFallback)
            val width = resources.displayMetrics.widthPixels
            hero.addView(caption, FrameLayout.LayoutParams((width * .56f).toInt(),-2,Gravity.BOTTOM or Gravity.START).apply { topMargin = dp(78) })
            hero.caption = caption
            val slotWidth = (width * .40f).toInt()
            hero.addView(embedSlot, FrameLayout.LayoutParams(slotWidth, maxOf(dp(200),slotWidth*9/16), Gravity.TOP or Gravity.END).apply { topMargin=dp(84); marginEnd=dp(16) })
            val height = (resources.configuration.screenHeightDp * .91f).toInt().coerceIn(450, 650)
            hero.minimumHeight = dp(height)
            body.addView(hero, LinearLayout.LayoutParams(-1, -2))
        } else {
            hero.addView(caption, FrameLayout.LayoutParams(-1,-2,Gravity.BOTTOM))
            body.addView(hero, LinearLayout.LayoutParams(-1, dp((resources.configuration.screenWidthDp * .78f).toInt().coerceIn(260, 380))))
            val infoColumn = column().apply { setPadding(dp(20), 0, dp(20), dp(8)) }
            // Equal-width primary actions keep the portrait layout comfortable.
            play?.updateLayoutParams<LinearLayout.LayoutParams> { width = 0; weight = 1f }
            save?.updateLayoutParams<LinearLayout.LayoutParams> { width = 0; weight = 1f }
            remind?.updateLayoutParams<LinearLayout.LayoutParams> { width = 0; weight = 1f }
            // Narrow phones may scroll this action strip instead of clipping the ratings.
            play?.updateLayoutParams<LinearLayout.LayoutParams> { width = -2; weight = 0f }
            save?.updateLayoutParams<LinearLayout.LayoutParams> { width = -2; weight = 0f }
            remind?.updateLayoutParams<LinearLayout.LayoutParams> { width = -2; weight = 0f }
            infoColumn.addView(android.widget.HorizontalScrollView(ctx).apply {
                isHorizontalScrollBarEnabled = false; isFocusable = false; clipToPadding = false
                addView(actions, FrameLayout.LayoutParams(-2,-2))
            }, LinearLayout.LayoutParams(-1,-2))
            if (extras.childCount > 0) {
                selection?.updateLayoutParams<LinearLayout.LayoutParams> { width = 0; weight = 1f }
                infoColumn.addView(extras)
            }
            infoColumn.addView(taglineView); infoColumn.addView(overviewView); infoColumn.addView(overviewButton); infoColumn.addView(previewFallback)
            body.addView(infoColumn)
            body.addView(embedSlot, LinearLayout.LayoutParams(-1, dp(maxOf(200,(resources.configuration.screenWidthDp * 9f /16).toInt()))))
        }
        val lower = column().apply { setPadding(dp(if (wide) 40 else 20), dp(8), dp(if (wide) 40 else 20), dp(28)) }
        status = textSpace(label(14f, 0xffbdbdbd.toInt()), 6).apply { isVisible = false }.also { if (wide) caption.addView(it) else lower.addView(it) }
        val progress = row()
        spinner = ProgressBar(ctx).apply { isVisible = false }.also { progress.addView(it, LinearLayout.LayoutParams(dp(26),dp(26))) }
        cancel = button(android.R.string.cancel) { playback?.cancel(); setBusy(false); status?.isVisible = false }.apply { isVisible = false }.also { progress.addView(it) }
        if (wide) caption.addView(progress) else lower.addView(progress)

        if (item.media.kind != TrackingKind.MOVIE || arguments?.getBoolean("sourceKindUnknown") == true) {
            val panel = column().apply { setPadding(0, dp(12), 0, 0) }
            episodePanel = panel
            val heading = label(22f, Color.WHITE, true).apply { setText(R.string.next_catalog_episodes) }
            val season = button(R.string.season) { chooseSeason() }.also { seasonButton = it }
            val jump = button(R.string.next_catalog_jump_episode) { jumpToEpisode() }.also { jumpButton = it }
            val previous = button(R.string.next_catalog_prev_page) { changeEpisodePage(-1) }.apply {
                text = "‹"; contentDescription = getString(R.string.next_catalog_prev_page)
            }.also { previousEpisodes = it }
            val range = button(R.string.next_catalog_episode_range) { chooseEpisodeRange() }.also { rangeButton = it }
            val next = button(R.string.next_catalog_next_page) { changeEpisodePage(1) }.apply {
                text = "›"; contentDescription = getString(R.string.next_catalog_next_page)
            }.also { nextEpisodes = it }
            panel.addView(episodeNavigationLayout(ctx, wide, heading, jump, season, previous, range, next), LinearLayout.LayoutParams(-1,-2))
            episodeMessage = textSpace(label(14f, 0xffbdbdbd.toInt()), 8).also(panel::addView)
            episodeRows = column().also(panel::addView)
            lower.addView(panel)
            renderEpisodes()
        }
        val alternatives = sourceAlternatives()
        if (alternatives.size > 1) sourceSelect = button(R.string.next_catalog_primary_source) { chooseSource() }.also(lower::addView)
        franchiseShelf = CatalogRelatedShelf(ctx,wide) { item ->
            if (DataStoreHelper.currentAccount == profile) activity.navigate(R.id.navigation_catalog_detail,arguments(item))
        }.also { lower.addView(it,LinearLayout.LayoutParams(-1,-2)) }
        relatedShelf = CatalogRelatedShelf(ctx,wide) { item ->
            if (DataStoreHelper.currentAccount == profile) activity.navigate(R.id.navigation_catalog_detail,arguments(item))
        }.also { lower.addView(it,LinearLayout.LayoutParams(-1,-2)) }
        attribution = textSpace(label(12f, 0xff888888.toInt()), 20).also(lower::addView)
        body.addView(lower)
        renderInfo()
        updateActions()
        return root
    }
    private fun renderInfo() {
        val item = entry ?: return
        val details = info
        val data = details?.entry ?: item
        val source = sourcePage
        titleView?.text = localizedDetail?.title ?: details?.localizedTitle ?: source?.name ?: data.media.title
        franchiseShelf?.setHeading(getString(R.string.next_catalog_franchise,titleView?.text ?: data.media.title))
        val artwork = data.backdropUrl ?: source?.backgroundPosterUrl ?: item.backdropUrl ?: source?.posterUrl ?: data.media.posterUrl ?: item.media.posterUrl
        art?.loadImage(artwork, source?.posterHeaders?.takeIf { artwork == source.posterUrl || artwork == source.backgroundPosterUrl })
        val kind = getString(when (item.media.kind) { TrackingKind.MOVIE -> R.string.movies; TrackingKind.SHOW -> R.string.tv_series; TrackingKind.ANIME -> R.string.anime })
        val metadata = listOfNotNull((source?.year ?: data.media.year)?.toString(), kind, source?.contentRating ?: details?.certification, (source?.duration ?: details?.runtimeMinutes)?.let { getString(R.string.next_catalog_runtime, it) },
            (source?.score?.toDouble() ?: details?.rating)?.let { "★ " + String.format(Locale.getDefault(), "%.1f", it) }, item.releaseLabel)
        val genres = (source?.tags ?: details?.genres.orEmpty()).take(3).map { it.replace('-', ' ').replaceFirstChar { c -> c.uppercase() } }
        metaView?.text = (metadata + genres).joinToString("  ·  ")
        taglineView?.apply { text = details?.tagline; isVisible = !details?.tagline.isNullOrBlank() }
        overviewView?.apply { text = localizedDetail?.overview ?: details?.localizedOverview ?: source?.plot ?: data.overview ?: item.overview; isVisible = !text.isNullOrBlank() }
        overviewHasMore = false
        overviewView?.post { updateOverviewLink() }
        updateAttribution()
        sourceSelect?.text = getString(R.string.next_catalog_source_selected, arguments?.getString("sourceApi").orEmpty())
        updateActions(); updatePreviewControls()
    }
    private fun hydrate() {
        val item = entry ?: return
        val provider = TrackingRegistry.active(profile) as? CatalogMetadataProvider
        if (localizedDetail != null || infoJob?.isActive == true || item.media.ids.isEmpty()) return
        val identity = TrackingRegistry.identity(profile)
        val lang = resources.configuration.locales[0].toLanguageTag()
        infoJob = viewLifecycleOwner.lifecycleScope.launch {
            try {
                val (lookup,result,translation) = withContext(Dispatchers.IO) {
                    val target = if (item.media.kind == TrackingKind.ANIME && item.media.ids.keys.none { it in setOf("trakt","imdb","tmdb","tvdb") }) EpisodeTitleCatalog.crossReference(item.media) else item.media
                    val details = provider?.let { CatalogLocalization.attempt { it.details(identity,target,lang) } }?.takeIf { CatalogIdentity.same(target,it.entry.media) }
                    val translatedTarget = target.copy(ids=details?.entry?.media?.ids.orEmpty()+target.ids)
                    Triple(translatedTarget,details,CatalogLocalization.resolve(profile,translatedTarget,lang,details?.let { CatalogTranslation(it.localizedTitle,it.localizedOverview) }))
                }
                if (DataStoreHelper.currentAccount == profile && (TrackingRegistry.active(profile) as? CatalogMetadataProvider) === provider && entry === item) {
                    localizedDetail = translation
                    if (result != null) info = result.copy(aliases = (result.aliases+listOfNotNull(translation.title)).distinct())
                    entry = item.copy(media = item.media.copy(ids = lookup.ids + item.media.ids), releaseAtMs = item.releaseAtMs ?: result?.entry?.releaseAtMs)
                    renderInfo(); renderEpisodes(); maybePreview(); requestRelated()
                }
            } catch (e: CancellationException) { throw e } catch (_: Exception) { /* retain the initial catalog entry */ }
        }
    }
    private fun clearRelated() {
        relatedJob?.cancel(); relatedJob = null; relatedRequest = null
        val hadFocus = relatedShelf?.hasFocus() == true || franchiseShelf?.hasFocus() == true
        franchiseShelf?.submit(emptyList())
        relatedShelf?.submit(emptyList())
        if (hadFocus && rangeButton?.requestFocus() != true) play?.requestFocus()
    }
    private fun requestRelated() {
        if (relatedShelf == null) return
        val media = entry?.media
        val provider = TrackingRegistry.active(profile) as? CatalogRelatedProvider
        if (media == null || provider == null || DataStoreHelper.currentAccount != profile ||
            arguments?.getString("sourceUrl") != null && sourcePage == null) { clearRelated(); return }
        val request = RelatedRequest(profile,TrackingRegistry.identity(profile),provider,media.copy(posterUrl=null))
        if (relatedRequest == request) return
        clearRelated(); relatedRequest = request
        relatedJob = viewLifecycleOwner.lifecycleScope.launch {
            try {
                val items = withContext(Dispatchers.IO) { CatalogRelated.fetch(request.identity,provider,request.media) }
                if (relatedRequest == request && DataStoreHelper.currentAccount == request.profile && TrackingRegistry.active(profile) === provider) {
                    franchiseShelf?.setHeading(getString(R.string.next_catalog_franchise,titleView?.text ?: request.media.title))
                    franchiseShelf?.submit(items.franchise)
                    relatedShelf?.submit(items.recommendations)
                }
            } catch (e: CancellationException) { throw e } catch (_: Exception) {
                if (relatedRequest == request) { relatedRequest = null; franchiseShelf?.submit(emptyList()); relatedShelf?.submit(emptyList()) }
            }
        }
    }
    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        if (play?.isVisible == true) play?.requestFocus() else remind?.requestFocus()
        if (savedInstanceState == null) view.post { if (isAdded && this.view === view) (view as? ScrollView)?.scrollTo(0, 0) }
        if (arguments?.getString("sourceUrl") != null) loadSource() else {
            hydrate(); if (entry?.media?.kind != TrackingKind.MOVIE) fetchEpisodes()
        }
        requestRelated()
        viewLifecycleOwner.lifecycleScope.launch {
            TrackingRegistry.providers.revision.collect { requestRelated() }
        }
        if (savedInstanceState == null && arguments?.containsKey("cloudResumePercent") == true && validCloudResume()) {
            startPlayback()
        } else if (savedInstanceState == null && arguments?.getBoolean("autoCatalogPlay") == true) {
            arguments?.putBoolean("autoCatalogPlay", false)
            startPlayback()
        }
        // Local playback history is metadata only; do not query sources here.
        if (savedInstanceState == null) viewLifecycleOwner.lifecycleScope.launch {
            val media = entry?.media ?: return@launch
            if (media.kind == TrackingKind.MOVIE) return@launch
            val resume = withContext(Dispatchers.IO) { HomeViewModel.getResumeWatching().orEmpty().firstOrNull { !it.isFromDownload && CatalogIdentity.compatible(media.kind, CatalogIdentity.kind(it.type)) && com.lagradost.cloudstream3.ui.search.SearchIdentity.title(it.name) == com.lagradost.cloudstream3.ui.search.SearchIdentity.title(media.title) } }
            // Resume only from matching locally remembered identifiers or known year; old records may lack identity.
            if (!selectionChanged && sourcePage != null && resume != null && !resume.isFromDownload && DataStoreHelper.currentAccount == profile) {
                val known = resume.parentId?.let { com.lagradost.cloudstream3.CloudStreamApp.Companion.getKey<TrackingTitle>("$profile/next_tracking_media", it.toString()) }
                if (known != null && CatalogIdentity.same(media, known)) {
                    coordinates = CatalogCoordinates(resume.season ?: 1, resume.episode?.coerceAtLeast(1) ?: 1, resume.parentId?.let(DataStoreHelper::getDub))
                    updateActions(); renderEpisodes()
                }
            }
        }
    }
    private fun future(item: CatalogEntry) = item.releaseAtMs?.let { it > System.currentTimeMillis() } == true
    private fun updateActions() {
        val item = entry ?: return
        val upcoming = future(item)
        val parent = sourcePage?.getId() ?: arguments?.getInt("sourceParent")?.takeIf { arguments?.containsKey("sourceParent") == true }
        val resumed = parent?.let(DataStoreHelper::getLastWatched) != null || arguments?.containsKey("cloudResumePercent") == true
        play?.text = "▶  " + getString(if (resumed) R.string.next_catalog_resume_action else R.string.next_catalog_play)
        play?.isVisible = !upcoming && sourcePage?.comingSoon != true
        val sourceReady = arguments?.getString("sourceUrl") == null || sourcePage != null
        like?.isEnabled = sourceReady; dislike?.isEnabled = sourceReady
        save?.isEnabled = sourceReady
        play?.isEnabled = sourceReady && playback?.isActive != true
        selection?.isVisible = item.media.kind != TrackingKind.MOVIE
        audio?.isVisible = item.media.kind == TrackingKind.ANIME
        episodePanel?.isVisible = item.media.kind != TrackingKind.MOVIE
        save?.isVisible = !upcoming
        save?.text = (if (CatalogStore.contains(profile, item.media)) "✓  " else "+  ") + getString(R.string.next_catalog_my_list)
        save?.contentDescription = getString(if (CatalogStore.contains(profile, item.media)) R.string.next_catalog_remove else R.string.next_catalog_save)
        remind?.isVisible = upcoming
        remind?.setText(if (ReleaseReminder.isSet(profile, item)) R.string.next_catalog_cancel_reminder else R.string.next_catalog_reminder)
        val opinion = TasteJournal.opinion(profile, item.media)
        like?.text = "👍"; dislike?.text = "👎"
        like?.isSelected = opinion == true; dislike?.isSelected = opinion == false
        selection?.text = getString(R.string.next_catalog_episode_selection, coordinates.season, coordinates.episode)
        audio?.setText(when (coordinates.audio) { DubStatus.Subbed -> R.string.next_audio_sub; DubStatus.Dubbed -> R.string.next_audio_dub; else -> R.string.next_audio_all })
    }
    private fun chooseTaste(liked: Boolean) {
        val item = entry ?: return
        if (DataStoreHelper.currentAccount != profile) return
        val old = TasteJournal.opinion(profile, item.media)
        TasteJournal.choose(profile, item.media, if (old == liked) null else liked)
        updateActions()
        val provider = TrackingRegistry.active(profile) as? TrackingTasteProvider
        if (provider == null) { Toast.makeText(requireContext(), R.string.next_tracking_feedback_local, Toast.LENGTH_SHORT).show(); return }
        val identity = TrackingRegistry.identity(profile)
        val host = activity ?: return
        host.lifecycleScope.launch {
            val result = withContext(Dispatchers.IO) { TasteJournal.sync(profile, provider, identity) }
            if (isAdded && DataStoreHelper.currentAccount == profile) Toast.makeText(requireContext(), if (result.second == 0) R.string.next_tracking_feedback_synced else R.string.next_tracking_feedback_local, Toast.LENGTH_SHORT).show()
        }
    }
    @Suppress("DEPRECATION")
    private fun sourceAlternatives(): List<Bundle> = arguments?.getParcelableArrayList<Bundle>("sourceAlternatives").orEmpty()
    private fun chooseSource() {
        val choices = sourceAlternatives()
        if (choices.isEmpty() || playback?.isActive == true) return
        AlertDialog.Builder(requireContext()).setTitle(R.string.next_catalog_source_selected_title).setItems(choices.map { it.getString("api").orEmpty() }.toTypedArray()) { _, which ->
            val source = choices[which]
            arguments?.putString("sourceApi", source.getString("api")); arguments?.putString("sourceUrl", source.getString("url"))
            preferSavedResume = false
            arguments?.putBoolean("autoResume", false); arguments?.remove("resumeId"); arguments?.remove("sourceParent")
            sourceJob?.cancel(); sourceJob = null; sourcePage = null; infoJob?.cancel(); infoJob = null; info = null; localizedDetail = null; episodeJob?.cancel(); episodes = null; resetEpisodeMetadata()
            stopPreview(); previewMedia = null; previewCandidates = emptyList(); previewAttempted = false; loadSource()
        }.setNegativeButton(android.R.string.cancel,null).show()
    }
    private fun loadSource() {
        if (sourceJob?.isActive == true) return
        val name = arguments?.getString("sourceApi") ?: return
        val url = arguments?.getString("sourceUrl") ?: return
        val host = APIHolder.getApiFromNameNull(name)
        if (host == null) { status?.isVisible = true; status?.setText(R.string.next_catalog_no_sources); if (entry?.media?.ids?.isNotEmpty() == true) play?.isEnabled = true; return }
        if (sourcePage?.apiName == name && sourcePage?.url == url) { sourcePage?.let(::requestAnimeFillers); renderInfo(); renderEpisodes(); hydrate(); maybePreview(); requestRelated(); return }
        status?.isVisible = true; status?.setText(R.string.next_tracking_loading)
        sourceJob = viewLifecycleOwner.lifecycleScope.launch {
            try {
                val result = withContext(Dispatchers.IO) { APIRepository(host).load(url) }
                if (DataStoreHelper.currentAccount != profile || APIHolder.getApiFromNameNull(name) !== host) return@launch
                val page = (result as? Resource.Success)?.value
                val actual = page?.let(TrackingJournal::title)
                if (page == null || actual == null || page.apiName != name || (arguments?.getBoolean("sourceKindUnknown") != true && entry?.media?.let { !CatalogIdentity.compatible(it.kind, actual.kind) } == true)) {
                    status?.setText(R.string.next_catalog_no_playable); return@launch
                }
                sourcePage = page
                val existing = entry ?: return@launch
                infoJob?.cancel(); infoJob = null; localizedDetail = null
                TrackingJournal.remember(profile, page.getId(), page, existing.media.takeIf { it.ids.isNotEmpty() })
                val canonical = TrackingJournal.media(profile, page.getId()) ?: actual
                entry = existing.copy(media = canonical, backdropUrl = page.backgroundPosterUrl ?: existing.backdropUrl, overview = page.plot ?: existing.overview)
                val saved = DataStoreHelper.getLastWatched(page.getId())
                if (!selectionChanged && saved != null) {
                    coordinates = CatalogCoordinates(saved.season ?: 1, saved.episode?.coerceAtLeast(0) ?: 1, DataStoreHelper.getDub(page.getId())); selectionChanged = true
                }
                if (canonical.kind != TrackingKind.MOVIE) {
                    populateSourceEpisodes(page)
                    if (!selectionChanged && episodes.orEmpty().none { it.season == coordinates.season && it.episode == coordinates.episode }) {
                        episodes.orEmpty().sortedWith(compareBy({ it.season }, { it.episode })).firstOrNull()?.let { coordinates = coordinates.copy(season = it.season, episode = it.episode) }
                    }
                    renderEpisodes()
                    requestAnimeFillers(page)
                }
                status?.isVisible = false; renderInfo(); hydrate(); maybePreview(); requestRelated()
                if (arguments?.getBoolean("autoResume") == true) {
                    arguments?.putBoolean("autoResume", false)
                    startPlayback()
                }
            } catch (e: CancellationException) { throw e } catch (_: Exception) { status?.setText(R.string.next_catalog_no_playable) }
        }
    }
    private fun populateSourceEpisodes(page: LoadResponse) {
        val raw = when (page) {
            is TvSeriesLoadResponse -> page.episodes
            is AnimeLoadResponse -> page.episodes.values.flatten()
            else -> emptyList()
        }
        // Match the native player's numbering, including partially numbered provider responses.
        val numbered = when (page) {
            is AnimeLoadResponse -> page.episodes.values.flatMap { CatalogPlaybackMatch.nativeNumbered(page,it) }
            else -> CatalogPlaybackMatch.nativeNumbered(page,raw)
        }
        val local = numbered.mapNotNull { (ep,number) ->
            if (number < 0 || ep.data.isBlank()) return@mapNotNull null
            CatalogEpisodeMetadata(ep.season ?: 1,number,ep.name,ep.description,ep.posterUrl,
                ep.runTime?.takeIf { it > 0 }?.let { ((it+59)/60).coerceAtLeast(1) },ep.score?.toDouble(),ep.date)
        }
        localEpisodeMetadata = local.distinctBy { it.season to it.episode }.associateBy { it.season to it.episode }
        unseasonedEpisodeNumbers = raw.filter { it.season == null }.mapNotNull { it.episode }.toSet()
        explicitEpisodeCoordinates = raw.mapNotNull { ep -> ep.season?.let { season -> ep.episode?.let { season to it } } }.toSet()
        episodes = localEpisodeMetadata.values.map { CatalogEpisode(it.season,it.episode,it.title) }
    }
    private fun updateOverviewLink() {
        val text = overviewView ?: return
        if (!overviewExpanded) {
            val layout = text.layout
            if (layout != null && layout.lineCount > 0) overviewHasMore = layout.getEllipsisCount(layout.lineCount-1)>0 || layout.lineCount>overviewLines
        }
        overviewAction?.apply {
            isVisible = !text.text.isNullOrBlank() && (overviewExpanded || overviewHasMore)
            setText(if (overviewExpanded) R.string.next_catalog_less_overview else R.string.next_catalog_more_overview)
        }
    }
    private fun updatePreviewControls() {
        val enabled = CatalogPreviewPreferences.enabled(profile)
        val muted = CatalogPreviewPreferences.muted(profile)
        applyToggleIcon(previewButton, true, enabled, if (enabled) R.string.next_preview_on else R.string.next_preview_off)
        applyToggleIcon(muteButton, false, !muted, if (muted) R.string.next_preview_muted else R.string.next_preview_sound)
        previewFallback?.isVisible = enabled && previewState == PreviewState.UNAVAILABLE && previewMedia != null
    }
    private fun stopPreview() { previewJob?.cancel(); previewJob = null; preview?.release() }
    private fun maybePreview() {
        if (!isAdded || view == null || !lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED) || playback?.isActive == true || !CatalogPreviewPreferences.enabled(profile) || previewAttempted || DataStoreHelper.currentAccount != profile) return
        val item = entry ?: return
        val source = sourcePage
        val provider = TrackingRegistry.active(profile) as? CatalogTrailerProvider
        if (source == null && arguments?.getString("sourceUrl") != null && sourceJob?.isActive == true) return
        if (source?.trailers.isNullOrEmpty() && (provider == null || item.media.ids.isEmpty())) return
        previewAttempted = true
        val identity = TrackingRegistry.identity(profile)
        previewJob = viewLifecycleOwner.lifecycleScope.launch {
            try {
                kotlinx.coroutines.delay(750)
                val candidates = previewCandidates.ifEmpty { withContext(Dispatchers.IO) {
                    val trailers = source?.trailers.orEmpty().ifEmpty {
                        if (provider != null && TrackingRegistry.active(profile) === provider) runCatching { provider.trailers(identity, item.media) }.getOrDefault(emptyList()) else emptyList()
                    }
                    CatalogPreviewResolver.candidates(trailers)
                } }
                if (CatalogPreviewPreferences.enabled(profile) && lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED) && playback?.isActive != true && DataStoreHelper.currentAccount == profile) {
                    previewCandidates = candidates
                    previewMedia = candidates.firstOrNull { it.youtubeId != null } ?: candidates.firstOrNull()
                    if (candidates.isNotEmpty()) preview?.start(candidates, CatalogPreviewPreferences.muted(profile))
                    else { previewState=PreviewState.UNAVAILABLE; updatePreviewControls() }
                }
            } catch (e: CancellationException) { throw e } catch (_: Exception) { preview?.release(); previewState=PreviewState.UNAVAILABLE; updatePreviewControls() }
        }
    }
    override fun onResume() { super.onResume(); view?.post { if (isAdded && view != null) { maybePreview(); preview?.viewportChanged(); requestRelated() } } }
    override fun onPause() { stopPreview(); previewAttempted=false; super.onPause() }
    private fun chooseAudio() {
        val values = listOf(null, DubStatus.Subbed, DubStatus.Dubbed)
        AlertDialog.Builder(requireContext()).setTitle(R.string.next_audio_all)
            .setSingleChoiceItems(arrayOf(getString(R.string.next_audio_all), getString(R.string.next_audio_sub), getString(R.string.next_audio_dub)), values.indexOf(coordinates.audio).coerceAtLeast(0)) { dialog, index ->
                coordinates = coordinates.copy(audio = values[index]); preferSavedResume = false; selectionChanged = true; updateActions(); dialog.dismiss()
            }.setNegativeButton(android.R.string.cancel, null).show()
    }
    private fun chooseEpisodes() {
        val panel = episodePanel
        if (panel != null && !episodes.isNullOrEmpty()) {
            panel.requestRectangleOnScreen(android.graphics.Rect(0,0,panel.width, minOf(panel.height,dp(360))), false)
            seasonButton?.requestFocus()
        } else if (episodeLoading) {
            seasonButton?.requestFocus()
        } else manualEpisodes()
    }
    private fun fetchEpisodes() {
        val item = entry ?: return
        if (episodes != null || episodeJob?.isActive == true) return
        val provider = TrackingRegistry.active(profile) as? CatalogEpisodeProvider ?: return
        if (item.media.ids.isEmpty() && item.media.year == null) return
        val identity = TrackingRegistry.identity(profile)
        episodeLoading = true; renderEpisodes()
        episodeJob = viewLifecycleOwner.lifecycleScope.launch {
            try {
                val items = withContext(Dispatchers.IO) { provider.episodes(identity, item.media) }
                if (DataStoreHelper.currentAccount == profile && TrackingRegistry.active(profile) === provider)
                    episodes = items.filter { it.season >= 0 && it.episode > 0 }.distinctBy { it.season to it.episode }
            } catch (e: CancellationException) { throw e } catch (_: Exception) { episodes = emptyList() }
            finally { episodeLoading = false; renderEpisodes() }
        }
    }
    private fun chooseSeason() {
        val items = episodes.orEmpty()
        if (items.isEmpty()) { if (!episodeLoading) manualEpisodes(); return }
        val seasons = items.map { it.season }.distinct().sorted()
        AlertDialog.Builder(requireContext()).setTitle(R.string.season).setItems(seasons.map { getString(R.string.next_catalog_season_number, it) }.toTypedArray()) { _, which ->
            visibleSeason = seasons[which]; seasonPage = 0; renderEpisodes(); seasonButton?.requestFocus()
        }.setNeutralButton(R.string.next_catalog_manual) { _, _ -> manualEpisodes() }.setNegativeButton(android.R.string.cancel, null).show()
    }
    private fun episodePages(): EpisodePages? {
        val items = episodes.orEmpty()
        val season = visibleSeason?.takeIf { s -> items.any { it.season == s } }
            ?: coordinates.season.takeIf { s -> items.any { it.season == s } }
            ?: items.minOfOrNull { it.season } ?: return null
        return EpisodePages(items, season)
    }
    private fun changeEpisodePage(delta: Int) {
        val pages = episodePages() ?: return
        val destination = pages.adjacent(seasonPage,delta) ?: return
        visibleSeason = destination.season
        seasonPage = destination.page
        renderEpisodes()
        // Keep the arrow focused so consecutive OK presses can traverse seasons.
        val arrow = if (delta < 0) previousEpisodes else nextEpisodes
        if (arrow?.isEnabled != true || !arrow.requestFocus()) rangeButton?.requestFocus()
    }
    private fun chooseEpisodeRange() {
        val pages = episodePages() ?: return
        val labels = pages.pages.indices.map { index ->
            val range = requireNotNull(pages.range(index))
            getString(R.string.next_catalog_range_label, range.first, range.last)
        }.toTypedArray()
        AlertDialog.Builder(requireContext()).setTitle(R.string.next_catalog_episode_range)
            .setSingleChoiceItems(labels, seasonPage) { dialog,index ->
                dialog.dismiss(); seasonPage = index; visibleSeason = pages.season; renderEpisodes(); rangeButton?.requestFocus()
            }.setNegativeButton(android.R.string.cancel,null).show()
    }
    private fun jumpToEpisode() {
        val pages = episodePages() ?: return
        ChannelNumberDialog.show(requireContext(), R.string.next_catalog_jump_episode,
            R.string.next_catalog_episode_number_hint, R.string.next_catalog_episode_not_found) { number ->
            val target = pages.pageOf(number) ?: return@show false
            visibleSeason = pages.season; seasonPage = target; renderEpisodes()
            episodeRows?.post {
                episodeRows?.findViewWithTag<View>("episode:${pages.season}:$number")?.let { row ->
                    row.requestFocus()
                    row.requestRectangleOnScreen(android.graphics.Rect(0,0,row.width,row.height),false)
                }
            }
            true
        }
    }
    private fun requestSeasonMetadata(season: Int) {
        // Anime metadata uses MAL/AniList coordinates, not arbitrary tracker seasons.
        (sourcePage as? AnimeLoadResponse)?.let { requestAnimeFillers(it); return }
        val media = entry?.media ?: return
        val provider = TrackingRegistry.active(profile) as? CatalogEpisodeMetadataProvider
        if (media.ids.isEmpty() && media.year == null) return
        if (metadataProvider !== provider || metadataSeries != media) {
            metadataJob?.cancel(); metadataJob = null; metadataSeason = null; enrichedEpisodes.clear()
            metadataProvider = provider; metadataSeries = media; singleSeasonConfirmed = false; trackerEpisodeCoordinates.clear(); localizedEpisodeDescriptions.clear(); animeFillerCoordinates = emptySet()
        }
        if (enrichedEpisodes.containsKey(season) || (metadataSeason == season && metadataJob?.isActive == true)) return
        metadataJob?.cancel()
        metadataSeason = season
        val identity = provider?.let { TrackingRegistry.identity(profile) }
        val language = resources.configuration.locales[0].toLanguageTag()
        val page = sourcePage
        val localCoordinates = explicitEpisodeCoordinates
        val unseasoned = unseasonedEpisodeNumbers
        val localizedOnly = provider is CatalogLocalizedEpisodeProvider
        val trackerEpisodes = episodes.orEmpty().filter { it.season == season }
        val localByNumber = localEpisodeMetadata.values.filter { it.season == season }.associateBy { it.episode }
        metadataJob = viewLifecycleOwner.lifecycleScope.launch {
            val result = withContext(Dispatchers.IO) {
                val rich = if (provider != null && identity != null) try { EpisodeMetadata.fetch(identity,provider,media,season,language,localizedOnly) }
                    catch (e: CancellationException) { throw e } catch (_: Exception) { emptyList() } else emptyList()
                val canConfirm = season == 1 && unseasoned.isNotEmpty()
                val single = if (canConfirm && rich.isNotEmpty() && provider != null && identity != null) {
                    try { provider.episodes(identity,media).map { it.season }.filter { it > 0 }.toSet() == setOf(1) }
                    catch (e: CancellationException) { throw e } catch (_: Exception) { false }
                } else false
                val fallback = if (rich.isEmpty() || rich.any { !EpisodeMetadata.meaningful(it.title) }) EpisodeTitleCatalog.television(media) else emptyList()
                val fallbackSingle = canConfirm && fallback.isNotEmpty() && fallback.mapNotNull { it.season }.filter { it > 0 }.toSet() == setOf(1)
                val extra = fallback.filter { it.season == season && it.number != null &&
                    (page == null || (season to it.number) in localCoordinates || fallbackSingle && it.number in unseasoned) }
                    .map { it.metadata(season to requireNotNull(it.number),language) }
                val accepted = rich.filter { page == null || (season to it.episode) in localCoordinates || single && it.episode in unseasoned }
                val richByNumber = accepted.associateBy { it.episode }
                val candidatesForLocale = trackerEpisodes.mapNotNull { ep ->
                    if (page != null && (ep.season to ep.episode) !in localCoordinates && !(single && ep.episode in unseasoned)) return@mapNotNull null
                    val local = localByNumber[ep.episode] ?: CatalogEpisodeMetadata(ep.season,ep.episode,ep.title,null,null,null,null,null)
                    EpisodeMetadata.merge(local,richByNumber[ep.episode],preferLocalizedTitle=true,preferLocalizedOverview=true)
                }
                val translated = EpisodeTitleCatalog.localizedTrackerEpisodes(media,season,language,candidatesForLocale.filter { richByNumber[it.episode]?.title.isNullOrBlank() || richByNumber[it.episode]?.overview.isNullOrBlank() }).associateBy { it.episode }
                val indexed = extra.associateBy { it.episode }
                val merged = (accepted.map { EpisodeMetadata.merge(it,translated[it.episode]) } + translated.values.filter { it.episode !in richByNumber })
                    .let { rows -> rows.map { EpisodeMetadata.merge(it,indexed[it.episode]) } + extra.filter { item -> rows.none { it.episode == item.episode } } }
                val byNumber = merged.associateBy { it.episode }
                val candidates = trackerEpisodes.map { ep -> byNumber[ep.episode]?.let { it.copy(title=it.title ?: ep.title) }
                    ?: CatalogEpisodeMetadata(ep.season,ep.episode,ep.title,null,null,null,null,null) }
                val fillers = if (page == null) EpisodeTitleCatalog.trackerFillers(media,candidates) else emptySet()
                Triple(merged,single || fallbackSingle,(accepted + translated.values).map { it.season to it.episode }.toSet()) to (extra.isNotEmpty() to fillers)
            }
            if (DataStoreHelper.currentAccount != profile || (TrackingRegistry.active(profile) as? CatalogEpisodeMetadataProvider) !== provider || sourcePage !== page || metadataSeries != media || metadataSeason != season) return@launch
            if (season == 1) singleSeasonConfirmed = result.first.second
            enrichedEpisodes[season] = result.first.first
            trackerEpisodeCoordinates.removeAll { it.first == season }; trackerEpisodeCoordinates.addAll(result.first.third)
            localizedEpisodeDescriptions.removeAll { it.first == season }
            if (localizedOnly || provider == null) localizedEpisodeDescriptions.addAll(result.first.third)
            if (sourcePage == null) animeFillerCoordinates = animeFillerCoordinates.filterNot { it.first == season }.toSet() + result.second.second
            if (result.second.first) publicEpisodeAttribution = "TVmaze (CC BY-SA)"
            updateAttribution()
            renderEpisodes()
        }
    }
    private fun requestAnimeFillers(page: LoadResponse) {
        if (page !is AnimeLoadResponse || animeFillerJob?.isActive == true || animeMetadataPage === page) return
        val numbered = page.episodes.values.flatten().mapNotNull { ep -> ep.episode?.let { (ep.season ?: 1) to it } }.toSet()
        val local = localEpisodeMetadata.filterKeys { it in numbered }.values.toList()
        val language = resources.configuration.locales[0].toLanguageTag()
        animeMetadataPage = page
        animeFillerJob = viewLifecycleOwner.lifecycleScope.launch {
            // Known regional orders do not need an AniZip download to display fillers.
            val direct = withContext(Dispatchers.IO) { AnimeEpisodeIdentity.fillers(page,allowNetwork=false) }
            if (sourcePage !== page || DataStoreHelper.currentAccount != profile) return@launch
            if (direct.isNotEmpty()) { animeFillerCoordinates = direct; renderEpisodes() }
            val result = withContext(Dispatchers.IO) {
                val metadata = EpisodeTitleCatalog.anime(page,local)
                val fillers = AnimeEpisodeIdentity.fillers(page,allowNetwork=false,resolved=metadata.identity)
                metadata to fillers
            }
            if (sourcePage !== page || DataStoreHelper.currentAccount != profile) return@launch
            animeFillerCoordinates = direct + result.second
            animeOrder = result.first
            enrichedEpisodes.clear()
            val matches = result.first.matches
            localizedAnimeTitles = matches.filterValues { it.record.localized(language) != null }.keys
            enrichedEpisodes.putAll(matches.map { (coordinate, match) -> match.record.metadata(coordinate,language) }.groupBy { it.season })
            if (matches.isNotEmpty()) publicEpisodeAttribution = "AniZip"
            updateAttribution(); renderEpisodes()
        }
    }
    private fun requestAnimeDescriptions(visible: List<CatalogEpisode>) {
        val page = sourcePage as? AnimeLoadResponse ?: return
        val order = animeOrder ?: return
        val item = entry ?: return
        val provider = TrackingRegistry.active(profile) as? CatalogLocalizedEpisodeProvider
        val language = resources.configuration.locales[0].toLanguageTag()
        if (order.seriesIds.keys.none { it in setOf("tvdb","imdb","tmdb") } ||
            item.media.ids.keys.intersect(order.seriesIds.keys).any { item.media.ids[it] != order.seriesIds[it] }) return
        val media = item.media.copy(ids=order.seriesIds + item.media.ids,posterUrl=null)
        val request = AnimeDescriptionRequest(TrackingRegistry.identity(profile),provider,language,media)
        if (animeDescriptionRequest != request) {
            animeDescriptionJob?.cancel(); animeDescriptionJob = null; animeDescriptionRequest = request
            animeDescriptions.clear(); requestedAnimeDescriptions.clear()
        }
        if (animeDescriptionJob?.isActive == true) return
        val keys = visible.map { it.season to it.episode }.filter { it !in requestedAnimeDescriptions && (order.matches[it]?.record?.season != null || order.identity?.canonical(it.first,it.second) != null) }.toSet()
        if (keys.isEmpty()) return
        val seasons = keys.mapNotNull { order.matches[it]?.record?.season }.distinct()
        animeDescriptionJob = viewLifecycleOwner.lifecycleScope.launch {
            try {
                val translations = withContext(Dispatchers.IO) {
                    val rows = if (provider == null) emptyList() else seasons.flatMap { season ->
                        try { EpisodeMetadata.fetch(request.identity,provider,media,season,language,localizedOnly=true) }
                        catch (e: CancellationException) { throw e } catch (_: Exception) { emptyList() }
                    }
                    val primary = EpisodeTitleCatalog.localizedSourceEpisodes(order,media,keys,rows)
                    val missing = keys.filter { primary[it]?.title.isNullOrBlank() || primary[it]?.overview.isNullOrBlank() }.toSet()
                    val fallback = EpisodeTitleCatalog.localizedAnime(order,media,missing,language)
                    (primary.keys+fallback.keys).associateWith { key ->
                        val first = primary[key]
                        if (first == null) requireNotNull(fallback[key]) else EpisodeMetadata.merge(first.copy(firstAiredMs=null),fallback[key])
                    }
                }
                if (sourcePage !== page || DataStoreHelper.currentAccount != profile || (TrackingRegistry.active(profile) as? CatalogLocalizedEpisodeProvider) !== provider || animeDescriptionRequest != request) return@launch
                requestedAnimeDescriptions.addAll(keys); animeDescriptions.putAll(translations)
                animeDescriptionJob = null; renderEpisodes()
            } catch (e: CancellationException) { throw e } catch (_: Exception) { requestedAnimeDescriptions.addAll(keys) }
        }
    }
    private fun updateAttribution() {
        attribution?.text = listOfNotNull(sourcePage?.apiName, TrackingRegistry.active(profile)?.name?.takeIf { info != null }, publicEpisodeAttribution).distinct().joinToString(" · ")
    }
    private fun renderEpisodes() {
        val rows = episodeRows ?: return
        val focusedTag = rows.findFocus()?.tag
        rows.removeAllViews()
        val items = episodes.orEmpty()
        val seasons = items.map { it.season }.distinct().sorted()
        val season = visibleSeason?.takeIf { it in seasons } ?: coordinates.season.takeIf { it in seasons } ?: seasons.firstOrNull { it > 0 } ?: seasons.firstOrNull()
        seasonButton?.apply { text = season?.let { getString(R.string.next_catalog_season_number, it) } ?: getString(R.string.next_catalog_manual); isEnabled = !episodeLoading }
        episodeMessage?.apply { isVisible = episodeLoading || items.isEmpty(); setText(if (episodeLoading) R.string.next_tracking_loading else R.string.next_catalog_episodes_unavailable) }
        listOf(rangeButton, jumpButton, previousEpisodes, nextEpisodes).forEach { it?.isVisible = season != null }
        if (season == null) return
        requestSeasonMetadata(season)
        val remote = enrichedEpisodes[season].orEmpty().associateBy { it.episode }
        val pages = EpisodePages(items, season)
        if (visibleSeason != season) {
            visibleSeason = season
            seasonPage = if (coordinates.season == season) pages.pageOf(coordinates.episode) ?: 0 else 0
        }
        val maxPage = pages.pages.lastIndex.coerceAtLeast(0)
        seasonPage = seasonPage.coerceIn(0, maxPage)
        rangeButton?.text = pages.range(seasonPage)?.let { getString(R.string.next_catalog_range_label,it.first,it.last) } ?: getString(R.string.next_catalog_episode_range)
        val previous = pages.adjacent(seasonPage,-1)
        val next = pages.adjacent(seasonPage,1)
        previousEpisodes?.apply {
            isEnabled = previous != null
            contentDescription = getString(if (previous != null && previous.season != season) R.string.next_catalog_prev_season else R.string.next_catalog_prev_page)
        }
        nextEpisodes?.apply {
            isEnabled = next != null
            contentDescription = getString(if (next != null && next.season != season) R.string.next_catalog_next_season else R.string.next_catalog_next_page)
        }
        val visibleEpisodes = pages.pages.getOrNull(seasonPage).orEmpty()
        requestAnimeDescriptions(visibleEpisodes)
        for (episode in visibleEpisodes) {
            val key = episode.season to episode.episode
            val original = localEpisodeMetadata[key] ?: CatalogEpisodeMetadata(episode.season,episode.episode,episode.title,null,null,null,null,null)
            val filler = key in animeFillerCoordinates || AnimeEpisodeIdentity.sourceFiller(original.title)
            val local = original.copy(title=AnimeEpisodeIdentity.displayName(original.title))
            val details = if (sourcePage == null) {
                // The catalog title is already bound to this tracker's episode coordinates; prefer localized titles.
                EpisodeMetadata.merge(local,remote[episode.episode],preferLocalizedTitle=key in trackerEpisodeCoordinates,preferLocalizedOverview=key in localizedEpisodeDescriptions)
            } else if (sourcePage is AnimeLoadResponse) {
                val sourceLanguage = APIHolder.getApiFromNameNull(sourcePage?.apiName)?.lang
                val base = EpisodeMetadata.merge(local,remote[episode.episode],preferLocalizedTitle=key in localizedAnimeTitles &&
                    !sourceLanguage.equals(resources.configuration.locales[0].language,true))
                EpisodeMetadata.merge(base,animeDescriptions[key]?.copy(firstAiredMs=null),preferLocalizedTitle=!EpisodeMetadata.meaningful(base.title) ||
                    !sourceLanguage.equals(resources.configuration.locales[0].language,true),preferLocalizedOverview=true)
            }
            else {
                val sourceLanguage = APIHolder.getApiFromNameNull(sourcePage?.apiName)?.lang
                val localized = key in trackerEpisodeCoordinates && sourceLanguage != null && !sourceLanguage.equals(resources.configuration.locales[0].language,true)
                EpisodeMetadata.merge(local, remote[episode.episode]?.takeIf { key in explicitEpisodeCoordinates || (singleSeasonConfirmed && episode.season == 1 && episode.episode in unseasonedEpisodeNumbers) },preferLocalizedTitle=localized,preferLocalizedOverview=key in localizedEpisodeDescriptions)
            }
            val title = details.title ?: getString(R.string.next_catalog_episode_number, episode.episode)
            val selected = coordinates.season == episode.season && coordinates.episode == episode.episode
            val line = row().apply {
                tag = "episode:${episode.season}:${episode.episode}"
                minimumHeight = dp(84); setPadding(dp(12),dp(8),dp(12),dp(8)); isFocusable = true; isClickable = true
                background = GradientDrawable().apply { setColor(if (selected) 0xff303030.toInt() else 0xff202020.toInt()); cornerRadius = dp(8).toFloat() }
                foreground = androidx.appcompat.content.res.AppCompatResources.getDrawable(requireContext(), R.drawable.outline_drawable_less)
                setOnClickListener {
                    if (playback?.isActive == true) return@setOnClickListener
                    coordinates = coordinates.copy(season = episode.season, episode = episode.episode)
                    // Playback matching keeps the original title and explicit numbering, not the translated display name.
                    episodeTitle = episode.title; preferSavedResume = false; selectionChanged = true; updateActions(); startPlayback()
                }
            }
            val thumbnail = ImageView(requireContext()).apply {
                scaleType = ImageView.ScaleType.CENTER_CROP
                background = GradientDrawable().apply { setColor(0xff303030.toInt()); cornerRadius = dp(6).toFloat() }; clipToOutline = true
                loadImage(details.imageUrl ?: info?.entry?.backdropUrl ?: entry?.backdropUrl ?: entry?.media?.posterUrl)
            }
            line.addView(label(15f, 0xffaaaaaa.toInt(), true).apply { text = episode.episode.toString() }, LinearLayout.LayoutParams(dp(32),-2))
            line.addView(thumbnail, LinearLayout.LayoutParams(dp(112),dp(63)).apply { marginEnd = dp(12) })
            val textColumn = column()
            textColumn.addView(label(16f, Color.WHITE, true).apply { text = title; maxLines = 2; ellipsize = TextUtils.TruncateAt.END })
            val infoLine = listOfNotNull(if (filler) getString(R.string.filler) else null,details.runtimeMinutes?.let { getString(R.string.next_episode_runtime,it) },details.rating?.let { "★ " + String.format(Locale.getDefault(),"%.1f",it) }).joinToString(" · ")
            if (infoLine.isNotEmpty()) textColumn.addView(label(12f,0xffbbbbbb.toInt()).apply { text = infoLine })
            details.overview?.takeIf { it.isNotBlank() }?.let { overview -> textColumn.addView(label(13f,0xffcccccc.toInt()).apply { text = overview; maxLines=2; ellipsize=TextUtils.TruncateAt.END }) }
            line.addView(textColumn, LinearLayout.LayoutParams(0,-2,1f))
            line.addView(label(17f, Color.WHITE).apply { text = "▶" })
            line.contentDescription = listOfNotNull(getString(R.string.next_catalog_episode_selection, episode.season, episode.episode),title,if (filler) getString(R.string.filler) else null,getString(R.string.next_catalog_play)).joinToString(" · ")
            rows.addView(line, LinearLayout.LayoutParams(-1,-2).apply { topMargin = dp(6) })
            if (focusedTag != null && line.tag == focusedTag) line.requestFocus()
        }
    }
    private fun manualEpisodes() {
        val ctx = requireContext()
        val row = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER; setPadding(dp(12), dp(8), dp(12), dp(8)) }
        fun picker(label: Int, min: Int, max: Int, current: Int): NumberPicker {
            val col = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER }
            col.addView(TextView(ctx).apply { setText(label) })
            val picker = NumberPicker(ctx).apply { minValue = min; maxValue = max; value = current.coerceIn(min,max); wrapSelectorWheel = false }
            col.addView(picker); row.addView(col, LinearLayout.LayoutParams(0, -2, 1f)); return picker
        }
        val season = picker(R.string.season, 0, 100, coordinates.season)
        val episode = picker(R.string.next_catalog_episodes, 1, 2000, coordinates.episode)
        AlertDialog.Builder(ctx).setTitle(R.string.next_catalog_manual).setView(row).setPositiveButton(android.R.string.ok) { _, _ ->
            season.clearFocus(); episode.clearFocus(); coordinates = coordinates.copy(season = season.value, episode = episode.value); episodeTitle = null; preferSavedResume = false; selectionChanged = true; updateActions()
        }.setNegativeButton(android.R.string.cancel, null).show()
    }
    private fun setBusy(busy: Boolean) {
        play?.isEnabled = !busy && (arguments?.getString("sourceUrl") == null || sourcePage != null); selection?.isEnabled = !busy; audio?.isEnabled = !busy
        spinner?.isVisible = busy; cancel?.isVisible = busy
        if (busy) { status?.isVisible = true; cancel?.requestFocus() } else play?.requestFocus()
    }
    /** Local IDs are meaningful only on their original page, never on a tracker or fallback source. */
    private fun savedResume(page: LoadResponse): CatalogNativeResume? {
        if (!preferSavedResume || arguments?.containsKey("cloudResumePercent") == true) return null
        val parent=page.getId()
        val latest=DataStoreHelper.getLastWatched(parent)
        val latestId=latest?.episodeId
        if (latest != null && latestId != null && latest.parentId == parent && !latest.isFromDownload)
            return CatalogNativeResume(parent,latestId,latest.season,latest.episode)
        val args=arguments ?: return null
        if (!args.containsKey("resumeId") || !args.containsKey("sourceParent") || args.getInt("sourceParent") != parent) return null
        return CatalogNativeResume(parent,args.getInt("resumeId"),args.getInt("resumeSeason").takeIf { args.containsKey("resumeSeason") },args.getInt("resumeEpisode").takeIf { args.containsKey("resumeEpisode") })
    }

    private suspend fun trackerPlaybackHint(media: TrackingTitle, coordinate: CatalogCoordinates, hint: CatalogEpisodeHint): CatalogEpisodeHint {
        if (hint.aired != null || sourcePage != null || media.kind != TrackingKind.ANIME) return hint
        val provider=TrackingRegistry.active(profile) as? CatalogEpisodeMetadataProvider ?: return hint
        val identity=TrackingRegistry.identity(profile)
        val metadata=withTimeoutOrNull(12_000L) {
            withContext(Dispatchers.IO) { CatalogLocalization.attempt { provider.episodeMetadata(identity,media,coordinate.season,"en") } }
        }?.filter { it.season == coordinate.season && it.episode == coordinate.episode }?.singleOrNull() ?: return hint
        if (DataStoreHelper.currentAccount != profile || TrackingRegistry.active(profile) !== provider) return hint
        return CatalogEpisodeHint((hint.titles+listOfNotNull(metadata.title)).distinct(),metadata.firstAiredMs ?: hint.aired)
    }

    private fun startPlayback() {
        val item = entry ?: return
        if (playback?.isActive == true || DataStoreHelper.currentAccount != profile || future(item) || sourcePage?.comingSoon == true) return
        stopPreview()
        val ctx = requireContext()
        status?.isVisible = true
        status?.setText(R.string.next_catalog_idle_play)
        val statusView = status
        selectionChanged = true
        setBusy(true)
        playback = viewLifecycleOwner.lifecycleScope.launch {
            try {
                // Wait briefly for the official localized metadata already requested by the detail page.
                // The selected source must finish loading before native episode IDs are interpreted.
                // Metadata is optional for local resume and must not delay it.
                sourceJob?.join()
                if (sourcePage == null) withTimeoutOrNull(4000L) { infoJob?.join() }
                val current = entry ?: item
                if (future(current) || sourcePage?.comingSoon == true) { status?.setText(R.string.next_catalog_no_playable); return@launch }
                val origin=sourcePage
                val nativeResume=withContext(Dispatchers.IO) { origin?.let(::savedResume) }
                val selected = if (nativeResume != null) CatalogCoordinates(nativeResume.season ?: 1,nativeResume.episode ?: coordinates.episode,DataStoreHelper.getDub(nativeResume.parentId)) else coordinates
                val trackerMeta = enrichedEpisodes[selected.season]?.firstOrNull { it.episode == selected.episode }
                val originalTitle = episodes.orEmpty().firstOrNull { it.season == selected.season && it.episode == selected.episode }?.title
                val hint = trackerPlaybackHint(current.media,selected,CatalogEpisodeHint(listOfNotNull(episodeTitle,originalTitle,trackerMeta?.title).distinct(),trackerMeta?.firstAiredMs))
                val aliases=info?.aliases.orEmpty()
                val fillers=animeFillerCoordinates
                val (resolver,first) = withContext(Dispatchers.IO) {
                    val resolver=CatalogResolver(ctx,current.media,aliases,origin,fillers,hint)
                    resolver to resolver.first(selected,nativeResume) { name -> statusView?.post { if (isAdded && status === statusView) statusView?.text = getString(R.string.next_catalog_checking, name) } }
                }
                if (resolver.names.isEmpty()) { status?.setText(R.string.next_catalog_no_sources); return@launch }
                if (!resolver.active()) return@launch
                if (first == null) { status?.setText(R.string.next_catalog_no_playable); return@launch }
                val (sourceIndex, resolved) = first
                val page = resolved.page
                val mainId = page.getId()
                val trackerEntry = info?.entry ?: item.takeIf { arguments?.getString("sourceUrl") == null }
                val episodeArtwork = resolved.episodes.drop(resolved.selectedIndex).take(2).map { ep ->
                    val coordinate = (ep.season ?: 1) to ep.episode
                    val trackerImage = enrichedEpisodes[coordinate.first]?.firstOrNull { it.episode == coordinate.second }?.imageUrl
                    val safe = sourcePage !is AnimeLoadResponse && ep.season != null && (sourcePage == null || coordinate in explicitEpisodeCoordinates || (singleSeasonConfirmed && coordinate.first == 1 && coordinate.second in unseasonedEpisodeNumbers))
                    ep to ResumeArtwork.image(trackerImage?.takeIf { safe },true)
                }
                withContext(Dispatchers.IO) {
                    if (!resolver.active()) return@withContext
                    setKey(DOWNLOAD_HEADER_CACHE, mainId.toString(), DownloadObjects.DownloadHeaderCached(page.apiName, page.url, page.type, page.name, page.posterUrl, System.currentTimeMillis(), mainId))
                    TrackingJournal.remember(profile, mainId, page, current.media)
                    // Retain provider-independent artwork even if the video source has no poster or later changes URL.
                    trackerEntry?.let { ResumeArtwork.rememberCatalog(profile,mainId,it) }
                    episodeArtwork.forEach { (episode,art) -> ResumeArtwork.rememberEpisode(profile,episode,art) }
                    DataStoreHelper.setDub(mainId, resolved.audio)
                }
                if (!resolver.active()) return@launch
                val playerArgs = GeneratorPlayer.newInstance(CatalogPlaybackGenerator(resolver, sourceIndex, resolved), resolved.selectedIndex, HashMap(page.syncData))
                val cloudPercent = arguments?.getDouble("cloudResumePercent",-1.0)?.takeIf { it.isFinite() && it >= 0.0 && it < 100.0 }
                if (cloudPercent != null && validCloudResume() &&
                    (current.media.kind == TrackingKind.MOVIE || (selected.season == arguments?.getInt("resumeSeason") && selected.episode == arguments?.getInt("resumeEpisode")))) {
                    playerArgs.putDouble("cloudResumePercent",cloudPercent)
                    playerArgs.putString("cloudResumeBinding",arguments?.getString("cloudResumeBinding"))
                    playerArgs.putInt("cloudResumeId",resolved.episodes[resolved.selectedIndex].id)
                    arguments?.remove("cloudResumePercent")
                }
                // A tracker-only resume resolves a native source episode. Keep that verified source
                // on the detail page after returning, rather than displaying tracker coordinates.
                if (sourcePage == null && current.media.kind != TrackingKind.MOVIE && page is EpisodeResponse) {
                    val native = resolved.episodes[resolved.selectedIndex]
                    episodeJob?.cancel(); episodeJob = null
                    resetEpisodeMetadata()
                    sourcePage = page
                    arguments?.putString("sourceApi",page.apiName)
                    arguments?.putString("sourceUrl",page.url)
                    arguments?.putInt("sourceParent",mainId)
                    arguments?.putInt("resumeSeason",native.season ?: 1)
                    arguments?.putInt("resumeEpisode",native.episode)
                    arguments?.remove("cloudResumePercent")
                    coordinates = CatalogCoordinates(native.season ?: 1,native.episode,resolved.audio)
                    selectionChanged = true; visibleSeason = null; seasonPage = 0
                    populateSourceEpisodes(page)
                }
                if (nativeResume != null) {
                    val native=resolved.episodes[resolved.selectedIndex]
                    arguments?.remove("resumeId")
                    if (origin != null && origin.apiName == page.apiName && origin.uniqueUrl == page.uniqueUrl)
                        coordinates=CatalogCoordinates(native.season ?: 1,native.episode,resolved.audio)
                }
                activity?.navigate(R.id.global_to_navigation_player, playerArgs)
                status?.isVisible = false
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (e: Exception) { android.util.Log.w("NextCatalogPlayback","Episode resolution failed: ${e.javaClass.simpleName}"); status?.setText(R.string.next_catalog_no_playable) }
            finally { setBusy(false) }
        }
    }
    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putBoolean("overviewExpanded", overviewExpanded)
        outState.putBoolean("preferSavedResume",preferSavedResume)
        outState.putInt("season", coordinates.season); outState.putInt("episode", coordinates.episode)
        outState.putString("audio", coordinates.audio?.name); outState.putString("episodeTitle", episodeTitle); outState.putBoolean("selectionChanged", selectionChanged)
        visibleSeason?.let { outState.putInt("visibleEpisodeSeason",it) }
        outState.putInt("visibleEpisodePage",seasonPage)
    }
    override fun onDestroyView() {
        relatedJob?.cancel(); relatedJob = null; relatedRequest = null; relatedShelf = null; franchiseShelf = null
        stopPreview(); preview = null; previewButton = null; muteButton = null; previewFallback = null; like = null; dislike = null; sourceSelect = null
        sourceJob?.cancel(); sourceJob = null
        metadataJob?.cancel(); metadataJob = null; metadataSeason = null
        playback?.cancel(); episodeJob?.cancel(); infoJob?.cancel(); playback = null; episodeJob = null; infoJob = null
        play = null; save = null; selection = null; audio = null; remind = null; status = null; spinner = null; cancel = null
        art = null; titleView = null; metaView = null; taglineView = null; overviewView = null; overviewAction = null; attribution = null
        animeFillerJob?.cancel(); animeFillerJob = null
        animeDescriptionJob?.cancel(); animeDescriptionJob = null; animeDescriptionRequest = null; animeOrder = null
        requestedAnimeDescriptions.clear(); animeDescriptions.clear()
        animeMetadataPage = null
        episodePanel = null; episodeRows = null; seasonButton = null; episodeMessage = null
        rangeButton = null; jumpButton = null; previousEpisodes = null; nextEpisodes = null
        super.onDestroyView()
    }
}
