package com.lagradost.cloudstream3.ui.catalog

import android.graphics.Color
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
import com.lagradost.cloudstream3.tracking.CatalogEntry
import com.lagradost.cloudstream3.tracking.CatalogInfo
import com.lagradost.cloudstream3.tracking.CatalogMetadataProvider
import com.lagradost.cloudstream3.tracking.CatalogEpisode
import com.lagradost.cloudstream3.tracking.CatalogEpisodeProvider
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
    private var coordinates = CatalogCoordinates()
    private var episodeTitle: String? = null
    private var entry: CatalogEntry? = null
    private var episodes: List<CatalogEpisode>? = null
    private var playback: Job? = null
    private var episodeJob: Job? = null
    private var infoJob: Job? = null
    private var sourceJob: Job? = null
    private var sourcePage: LoadResponse? = null
    private var sourceSelect: TextView? = null
    private var previewJob: Job? = null
    private var preview: CatalogPreview? = null
    private var previewButton: TextView? = null
    private var muteButton: TextView? = null
    private var previewMedia: PreviewMedia? = null
    private var previewAttempted = false
    private var heroHeight = 0
    private var like: TextView? = null
    private var dislike: TextView? = null
    private var info: CatalogInfo? = null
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
    private var episodeMessage: TextView? = null
    private var seasonPage = 0
    private var visibleSeason: Int? = null
    private var episodeLoading = false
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
    private fun row() = LinearLayout(requireContext()).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; clipChildren = false; clipToPadding = false }
    private fun column() = LinearLayout(requireContext()).apply { orientation = LinearLayout.VERTICAL; clipChildren = false; clipToPadding = false }
    private fun textSpace(view: TextView, top: Int) = view.apply { setPadding(0, dp(top), 0, 0) }
    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View {
        val ctx = requireContext()
        val item = read(arguments) ?: return TextView(ctx).apply { setText(R.string.next_catalog_no_titles) }
        val previousEntry = entry
        val currentProfile = DataStoreHelper.currentAccount
        if (profile.isNotEmpty() && profile != currentProfile) { info = null; episodes = null; visibleSeason = null; seasonPage = 0; sourcePage = null; previewMedia = null }
        profile = currentProfile
        entry = previousEntry?.takeIf { old -> CatalogIdentity.same(old.media, item.media) || sourcePage != null } ?: item
        savedInstanceState?.let { data ->
            coordinates = CatalogCoordinates(data.getInt("season", 1), data.getInt("episode", 1), data.getString("audio")?.let { runCatching { DubStatus.valueOf(it) }.getOrNull() })
            episodeTitle = data.getString("episodeTitle"); selectionChanged = data.getBoolean("selectionChanged")
        }
        if (savedInstanceState == null && arguments?.containsKey("resumeId") == true && !selectionChanged) {
            coordinates = CatalogCoordinates(arguments?.getInt("resumeSeason",1) ?: 1, (arguments?.getInt("resumeEpisode",1) ?: 1).coerceAtLeast(1), arguments?.getInt("sourceParent")?.let(DataStoreHelper::getDub))
            selectionChanged = true
        }
        val wide = resources.configuration.screenWidthDp >= 720 || isLayout(TV or EMULATOR)
        val bg = 0xff101010.toInt()
        val root = ScrollView(ctx).apply { isFillViewport = true; isVerticalScrollBarEnabled = false; overScrollMode = View.OVER_SCROLL_NEVER; setBackgroundColor(bg); clipToPadding = false }
        val body = column()
        root.addView(body, FrameLayout.LayoutParams(-1, -2))
        val hero = FrameLayout(ctx).apply { setBackgroundColor(bg); clipChildren = false }
        art = ImageView(ctx).apply { scaleType = ImageView.ScaleType.CENTER_CROP; loadImage(item.backdropUrl ?: item.media.posterUrl) }
        hero.addView(art, FrameLayout.LayoutParams(-1, -1))
        val texture = TextureView(ctx).apply { alpha = 0f; visibility = View.GONE; isFocusable = false; importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO }
        hero.addView(texture, FrameLayout.LayoutParams(-1, -1))
        preview = CatalogPreview(ctx.applicationContext, texture)
        previewAttempted = false
        hero.doOnLayout { heroHeight = it.height }
        root.setOnScrollChangeListener { _, _, y, _, oldY ->
            if (heroHeight > 0 && y > heroHeight / 2) stopPreview()
            else if (oldY > heroHeight / 2 && y <= heroHeight / 2 && !previewAttempted) maybePreview()
        }
        if (wide) hero.addView(View(ctx).apply {
            background = GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT, intArrayOf(bg, 0xf0101010.toInt(), 0x90101010.toInt(), 0x00101010))
        }, FrameLayout.LayoutParams(-1, -1))
        hero.addView(View(ctx).apply { background = GradientDrawable(GradientDrawable.Orientation.BOTTOM_TOP, intArrayOf(bg, 0x77101010, 0x00101010)) }, FrameLayout.LayoutParams(-1, -1))
        val back = button(R.string.next_catalog_back) { activity?.onBackPressedDispatcher?.onBackPressed() }.apply {
            text = "‹  " + getString(R.string.next_catalog_back); minHeight = dp(40); textSize = 14f
        }
        hero.addView(back, FrameLayout.LayoutParams(-2, -2, Gravity.TOP or Gravity.START).apply { topMargin = dp(20); marginStart = dp(if (wide) 36 else 16) })
        val previewControls = row()
        previewButton = button(R.string.next_preview_enabled) {
            val enabled = !CatalogPreviewPreferences.enabled(profile)
            CatalogPreviewPreferences.setEnabled(profile, enabled); updatePreviewControls()
            if (enabled) { previewAttempted = false; maybePreview() } else stopPreview()
        }.apply { minHeight = dp(38); textSize = 12f }.also(previewControls::addView)
        muteButton = button(R.string.next_preview_muted) {
            val muted = !CatalogPreviewPreferences.muted(profile)
            CatalogPreviewPreferences.setMuted(profile, muted); preview?.mute(muted); updatePreviewControls()
        }.apply { minHeight = dp(38); textSize = 12f }.also(previewControls::addView)
        hero.addView(previewControls, FrameLayout.LayoutParams(-2,-2,Gravity.TOP or Gravity.END).apply { topMargin = dp(12); marginEnd = dp(if (wide) 24 else 4) })
        val caption = column().apply { setPadding(dp(if (wide) 40 else 20), dp(8), dp(20), dp(if (wide) 28 else 12)) }
        titleView = label(if (wide) 36f else 29f, Color.WHITE, true).apply { maxLines = if (wide) 2 else 3; ellipsize = TextUtils.TruncateAt.END; letterSpacing = -0.02f; text = item.media.title }
        caption.addView(titleView)
        metaView = textSpace(label(14f, 0xffd0d0d0.toInt(), true), 10).apply { maxLines = 3 }
        caption.addView(metaView)
        taglineView = textSpace(label(16f, 0xffd9d9d9.toInt(), true), 14).apply { maxLines = 2; ellipsize = TextUtils.TruncateAt.END; isVisible = false }
        overviewView = textSpace(label(15f, 0xffededed.toInt()), 12).apply {
            maxLines = if (wide) 3 else 6; ellipsize = TextUtils.TruncateAt.END; setLineSpacing(dp(2).toFloat(), 1f)
        }
        val overviewButton = button(R.string.next_catalog_full_overview) {
            val overview = info?.localizedOverview ?: sourcePage?.plot ?: info?.entry?.overview ?: entry?.overview
            if (!overview.isNullOrBlank()) AlertDialog.Builder(ctx).setTitle(info?.localizedTitle ?: item.media.title).setMessage(overview).setPositiveButton(android.R.string.ok, null).show()
        }.apply { textSize = 13f; minHeight = dp(36); isVisible = !item.overview.isNullOrBlank() }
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
        val tasteRow = row()
        like = button(R.string.next_taste_like) { chooseTaste(true) }.also(tasteRow::addView)
        dislike = button(R.string.next_taste_dislike) { chooseTaste(false) }.also(tasteRow::addView)
        // Ratings stay in a compact second row; avoid stretching the Play control.
        // On wide screens the backdrop fills the right side; controls and synopsis remain readable on the left.
        if (wide) {
            caption.addView(taglineView); caption.addView(overviewView); caption.addView(actions); caption.addView(extras)
            hero.addView(caption, FrameLayout.LayoutParams(-1,-2,Gravity.BOTTOM or Gravity.START))
            hero.doOnLayout { caption.updateLayoutParams<FrameLayout.LayoutParams> { width = (hero.width * .59f).toInt() } }
            val height = (resources.configuration.screenHeightDp * .98f).toInt().coerceIn(505, 720)
            body.addView(hero, LinearLayout.LayoutParams(-1, dp(height)))
        } else {
            hero.addView(caption, FrameLayout.LayoutParams(-1,-2,Gravity.BOTTOM))
            body.addView(hero, LinearLayout.LayoutParams(-1, dp((resources.configuration.screenWidthDp * .78f).toInt().coerceIn(260, 380))))
            val infoColumn = column().apply { setPadding(dp(20), 0, dp(20), dp(8)) }
            // Equal-width primary actions keep the portrait layout comfortable.
            play?.updateLayoutParams<LinearLayout.LayoutParams> { width = 0; weight = 1f }
            save?.updateLayoutParams<LinearLayout.LayoutParams> { width = 0; weight = 1f }
            remind?.updateLayoutParams<LinearLayout.LayoutParams> { width = 0; weight = 1f }
            infoColumn.addView(actions); infoColumn.addView(tasteRow)
            if (extras.childCount > 0) {
                selection?.updateLayoutParams<LinearLayout.LayoutParams> { width = 0; weight = 1f }
                infoColumn.addView(extras)
            }
            infoColumn.addView(taglineView); infoColumn.addView(overviewView); infoColumn.addView(overviewButton)
            body.addView(infoColumn)
        }
        val lower = column().apply { setPadding(dp(if (wide) 40 else 20), dp(8), dp(if (wide) 40 else 20), dp(28)) }
        status = textSpace(label(14f, 0xffbdbdbd.toInt()), 6).apply { isVisible = false }.also { if (wide) caption.addView(it) else lower.addView(it) }
        val progress = row()
        spinner = ProgressBar(ctx).apply { isVisible = false }.also { progress.addView(it, LinearLayout.LayoutParams(dp(26),dp(26))) }
        cancel = button(android.R.string.cancel) { playback?.cancel(); setBusy(false); status?.isVisible = false }.apply { isVisible = false }.also { progress.addView(it) }
        if (wide) caption.addView(progress) else lower.addView(progress)
        if (wide) { lower.addView(tasteRow); lower.addView(overviewButton) }
        if (item.media.kind != TrackingKind.MOVIE || arguments?.getBoolean("sourceKindUnknown") == true) {
            val panel = column().apply { setPadding(0, dp(12), 0, 0) }
            episodePanel = panel
            val heading = row(); heading.addView(label(22f, Color.WHITE, true).apply { setText(R.string.next_catalog_episodes) }, LinearLayout.LayoutParams(0,-2,1f))
            seasonButton = button(R.string.season) { chooseSeason() }.also { heading.addView(it) }
            panel.addView(heading)
            episodeMessage = textSpace(label(14f, 0xffbdbdbd.toInt()), 8).also(panel::addView)
            episodeRows = column().also(panel::addView)
            lower.addView(panel)
            renderEpisodes()
        }
        val alternatives = sourceAlternatives()
        if (alternatives.size > 1) sourceSelect = button(R.string.next_catalog_primary_source) { chooseSource() }.also(lower::addView)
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
        titleView?.text = details?.localizedTitle ?: source?.name ?: data.media.title
        val artwork = data.backdropUrl ?: source?.backgroundPosterUrl ?: item.backdropUrl ?: source?.posterUrl ?: data.media.posterUrl ?: item.media.posterUrl
        art?.loadImage(artwork, source?.posterHeaders?.takeIf { artwork == source.posterUrl || artwork == source.backgroundPosterUrl })
        val kind = getString(when (item.media.kind) { TrackingKind.MOVIE -> R.string.movies; TrackingKind.SHOW -> R.string.tv_series; TrackingKind.ANIME -> R.string.anime })
        val metadata = listOfNotNull((source?.year ?: data.media.year)?.toString(), kind, source?.contentRating ?: details?.certification, (source?.duration ?: details?.runtimeMinutes)?.let { getString(R.string.next_catalog_runtime, it) },
            (source?.score?.toDouble() ?: details?.rating)?.let { "★ " + String.format(Locale.getDefault(), "%.1f", it) }, item.releaseLabel)
        val genres = (source?.tags ?: details?.genres.orEmpty()).take(3).map { it.replace('-', ' ').replaceFirstChar { c -> c.uppercase() } }
        metaView?.text = (metadata + genres).joinToString("  ·  ")
        taglineView?.apply { text = details?.tagline; isVisible = !details?.tagline.isNullOrBlank() }
        overviewView?.apply { text = details?.localizedOverview ?: source?.plot ?: data.overview ?: item.overview; isVisible = !text.isNullOrBlank() }
        overviewAction?.isVisible = !overviewView?.text.isNullOrBlank()
        attribution?.text = listOfNotNull(source?.apiName, TrackingRegistry.active(profile)?.name?.takeIf { details != null }).distinct().joinToString(" · ")
        sourceSelect?.text = getString(R.string.next_catalog_source_selected, arguments?.getString("sourceApi").orEmpty())
        updateActions(); updatePreviewControls()
    }
    private fun hydrate() {
        val item = entry ?: return
        val provider = TrackingRegistry.active(profile) as? CatalogMetadataProvider ?: return
        if (info != null || infoJob?.isActive == true || item.media.ids.isEmpty()) return
        val identity = TrackingRegistry.identity(profile)
        val lang = Locale.getDefault().language
        infoJob = viewLifecycleOwner.lifecycleScope.launch {
            try {
                val result = withContext(Dispatchers.IO) { provider.details(identity, item.media, lang) }
                if (DataStoreHelper.currentAccount == profile && TrackingRegistry.active(profile) === provider && result != null && CatalogIdentity.same(item.media, result.entry.media)) {
                    info = result
                    entry = item.copy(media = item.media.copy(ids = result.entry.media.ids + item.media.ids), releaseAtMs = item.releaseAtMs ?: result.entry.releaseAtMs)
                    renderInfo(); maybePreview()
                }
            } catch (e: CancellationException) { throw e } catch (_: Exception) { /* retain the initial catalog entry */ }
        }
    }
    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        if (play?.isVisible == true) play?.requestFocus() else remind?.requestFocus()
        if (savedInstanceState == null) view.post { if (isAdded && this.view === view) (view as? ScrollView)?.scrollTo(0, 0) }
        if (arguments?.getString("sourceUrl") != null) loadSource() else {
            hydrate(); if (entry?.media?.kind != TrackingKind.MOVIE) fetchEpisodes()
        }
        // Local playback history is metadata only; do not query sources here.
        if (savedInstanceState == null) viewLifecycleOwner.lifecycleScope.launch {
            val media = entry?.media ?: return@launch
            if (media.kind == TrackingKind.MOVIE) return@launch
            val resume = withContext(Dispatchers.IO) { HomeViewModel.getResumeWatching().orEmpty().firstOrNull { !it.isFromDownload && CatalogIdentity.compatible(media.kind, CatalogIdentity.kind(it.type)) && com.lagradost.cloudstream3.ui.search.SearchIdentity.title(it.name) == com.lagradost.cloudstream3.ui.search.SearchIdentity.title(media.title) } }
            // Resume only from matching locally remembered identifiers or known year; old records may lack identity.
            if (!selectionChanged && resume != null && !resume.isFromDownload && DataStoreHelper.currentAccount == profile) {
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
        val resumed = parent?.let(DataStoreHelper::getLastWatched) != null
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
        like?.text = (if (opinion == true) "✓  " else "") + getString(R.string.next_taste_like)
        dislike?.text = (if (opinion == false) "✓  " else "") + getString(R.string.next_taste_dislike)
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
            arguments?.putBoolean("autoResume", false); arguments?.remove("resumeId"); arguments?.remove("sourceParent")
            sourceJob?.cancel(); sourceJob = null; sourcePage = null; infoJob?.cancel(); infoJob = null; info = null; episodeJob?.cancel(); episodes = null
            stopPreview(); previewMedia = null; previewAttempted = false; loadSource()
        }.setNegativeButton(android.R.string.cancel,null).show()
    }
    private fun loadSource() {
        if (sourceJob?.isActive == true) return
        val name = arguments?.getString("sourceApi") ?: return
        val url = arguments?.getString("sourceUrl") ?: return
        val host = APIHolder.getApiFromNameNull(name)
        if (host == null) { status?.isVisible = true; status?.setText(R.string.next_catalog_no_sources); if (entry?.media?.ids?.isNotEmpty() == true) play?.isEnabled = true; return }
        if (sourcePage?.apiName == name && sourcePage?.url == url) { renderInfo(); hydrate(); maybePreview(); return }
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
                TrackingJournal.remember(profile, page.getId(), page, existing.media.takeIf { it.ids.isNotEmpty() })
                val canonical = TrackingJournal.media(profile, page.getId()) ?: actual
                entry = existing.copy(media = canonical, backdropUrl = page.backgroundPosterUrl ?: existing.backdropUrl, overview = page.plot ?: existing.overview)
                val saved = DataStoreHelper.getLastWatched(page.getId())
                if (!selectionChanged && saved != null) {
                    coordinates = CatalogCoordinates(saved.season ?: 1, saved.episode?.coerceAtLeast(1) ?: 1, DataStoreHelper.getDub(page.getId())); selectionChanged = true
                }
                if (canonical.kind != TrackingKind.MOVIE) {
                    val raw = when (page) {
                        is TvSeriesLoadResponse -> page.episodes
                        is AnimeLoadResponse -> page.episodes.values.flatten()
                        else -> emptyList()
                    }
                    episodes = raw.mapIndexedNotNull { index, ep -> val number = ep.episode ?: if (raw.all { it.episode == null }) index+1 else return@mapIndexedNotNull null
                        CatalogEpisode(ep.season ?: 1, number, ep.name) }.distinctBy { it.season to it.episode }
                    if (!selectionChanged && episodes.orEmpty().none { it.season == coordinates.season && it.episode == coordinates.episode }) {
                        episodes.orEmpty().sortedWith(compareBy({ it.season }, { it.episode })).firstOrNull()?.let { coordinates = coordinates.copy(season = it.season, episode = it.episode) }
                    }
                    renderEpisodes()
                }
                status?.isVisible = false; renderInfo(); hydrate(); maybePreview()
                if (arguments?.getBoolean("autoResume") == true) {
                    arguments?.putBoolean("autoResume", false)
                    startPlayback()
                }
            } catch (e: CancellationException) { throw e } catch (_: Exception) { status?.setText(R.string.next_catalog_no_playable) }
        }
    }
    private fun updatePreviewControls() {
        val enabled = CatalogPreviewPreferences.enabled(profile)
        previewButton?.setText(if (enabled) R.string.next_preview_on else R.string.next_preview_off)
        muteButton?.isVisible = enabled
        muteButton?.setText(if (CatalogPreviewPreferences.muted(profile)) R.string.next_preview_muted else R.string.next_preview_sound)
    }
    private fun stopPreview() { previewJob?.cancel(); previewJob = null; preview?.release() }
    private fun maybePreview() {
        if (!isAdded || view == null || !lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED) || playback?.isActive == true || !CatalogPreviewPreferences.enabled(profile) || previewAttempted || DataStoreHelper.currentAccount != profile) return
        if (heroHeight > 0 && (view as? ScrollView)?.scrollY?.let { it > heroHeight / 2 } == true) return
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
                val media = previewMedia ?: withContext(Dispatchers.IO) {
                    val trailers = source?.trailers.orEmpty().ifEmpty {
                        if (provider != null && TrackingRegistry.active(profile) === provider) runCatching { provider.trailers(identity, item.media) }.getOrDefault(emptyList()) else emptyList()
                    }
                    CatalogPreviewResolver.find(trailers)
                }
                if (media != null && CatalogPreviewPreferences.enabled(profile) && lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED) && playback?.isActive != true && DataStoreHelper.currentAccount == profile) {
                    previewMedia = media; preview?.start(media, CatalogPreviewPreferences.muted(profile))
                }
            } catch (e: CancellationException) { throw e } catch (_: Exception) { preview?.release() }
        }
    }
    override fun onResume() { super.onResume(); maybePreview() }
    override fun onPause() { stopPreview(); super.onPause() }
    private fun chooseAudio() {
        val values = listOf(null, DubStatus.Subbed, DubStatus.Dubbed)
        AlertDialog.Builder(requireContext()).setTitle(R.string.next_audio_all)
            .setSingleChoiceItems(arrayOf(getString(R.string.next_audio_all), getString(R.string.next_audio_sub), getString(R.string.next_audio_dub)), values.indexOf(coordinates.audio).coerceAtLeast(0)) { dialog, index ->
                coordinates = coordinates.copy(audio = values[index]); selectionChanged = true; updateActions(); dialog.dismiss()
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
        if (item.media.ids.isEmpty()) return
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
    private fun renderEpisodes() {
        val rows = episodeRows ?: return
        rows.removeAllViews()
        val items = episodes.orEmpty()
        val seasons = items.map { it.season }.distinct().sorted()
        val season = visibleSeason?.takeIf { it in seasons } ?: coordinates.season.takeIf { it in seasons } ?: seasons.firstOrNull { it > 0 } ?: seasons.firstOrNull()
        seasonButton?.apply { text = season?.let { getString(R.string.next_catalog_season_number, it) } ?: getString(R.string.next_catalog_manual); isEnabled = !episodeLoading }
        episodeMessage?.apply { isVisible = episodeLoading || items.isEmpty(); setText(if (episodeLoading) R.string.next_tracking_loading else R.string.next_catalog_episodes_unavailable) }
        if (season == null) return
        val list = items.filter { it.season == season }.sortedBy { it.episode }
        val maxPage = ((list.size - 1).coerceAtLeast(0)) / 10
        seasonPage = seasonPage.coerceIn(0, maxPage)
        for (episode in list.drop(seasonPage * 10).take(10)) {
            val selected = coordinates.season == episode.season && coordinates.episode == episode.episode
            val line = row().apply {
                minimumHeight = dp(56); setPadding(dp(16),dp(8),dp(16),dp(8)); isFocusable = true; isClickable = true
                background = GradientDrawable().apply { setColor(if (selected) 0xff303030.toInt() else 0xff202020.toInt()); cornerRadius = dp(8).toFloat() }
                foreground = androidx.appcompat.content.res.AppCompatResources.getDrawable(requireContext(), R.drawable.outline_drawable_less)
                setOnClickListener {
                    if (playback?.isActive == true) return@setOnClickListener
                    coordinates = coordinates.copy(season = episode.season, episode = episode.episode)
                    episodeTitle = episode.title; selectionChanged = true; updateActions(); startPlayback()
                }
            }
            line.addView(label(16f, 0xffaaaaaa.toInt(), true).apply { text = episode.episode.toString() }, LinearLayout.LayoutParams(dp(36),-2))
            line.addView(label(16f, Color.WHITE, true).apply { text = episode.title ?: getString(R.string.next_catalog_episode_number, episode.episode); maxLines = 2; ellipsize = TextUtils.TruncateAt.END }, LinearLayout.LayoutParams(0,-2,1f))
            line.addView(label(17f, Color.WHITE).apply { text = "▶" })
            line.contentDescription = getString(R.string.next_catalog_episode_selection, episode.season, episode.episode) + " · " + (episode.title ?: "") + " · " + getString(R.string.next_catalog_play)
            rows.addView(line, LinearLayout.LayoutParams(-1,-2).apply { topMargin = dp(6) })
        }
        if (maxPage > 0) {
            val controls = row()
            val prev = button(R.string.next_catalog_prev_page) { seasonPage--; renderEpisodes(); seasonButton?.requestFocus() }.apply { isEnabled = seasonPage > 0 }
            val next = button(R.string.next_catalog_next_page) { seasonPage++; renderEpisodes(); seasonButton?.requestFocus() }.apply { isEnabled = seasonPage < maxPage }
            controls.addView(prev); controls.addView(label(14f,0xffbbbbbb.toInt()).apply { text = "${seasonPage + 1} / ${maxPage + 1}" }); controls.addView(next)
            rows.addView(controls)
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
            season.clearFocus(); episode.clearFocus(); coordinates = coordinates.copy(season = season.value, episode = episode.value); episodeTitle = null; selectionChanged = true; updateActions()
        }.setNegativeButton(android.R.string.cancel, null).show()
    }
    private fun setBusy(busy: Boolean) {
        play?.isEnabled = !busy && (arguments?.getString("sourceUrl") == null || sourcePage != null); selection?.isEnabled = !busy; audio?.isEnabled = !busy
        spinner?.isVisible = busy; cancel?.isVisible = busy
        if (busy) { status?.isVisible = true; cancel?.requestFocus() } else play?.requestFocus()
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
                withTimeoutOrNull(8000L) { sourceJob?.join() }
                withTimeoutOrNull(4000L) { infoJob?.join() }
                val current = entry ?: item
                if (future(current) || sourcePage?.comingSoon == true) { status?.setText(R.string.next_catalog_no_playable); return@launch }
                val resolver = CatalogResolver(ctx, current.media, info?.aliases.orEmpty(), sourcePage)
                if (resolver.names.isEmpty()) { status?.setText(R.string.next_catalog_no_sources); return@launch }
                val selected = coordinates
                val first = withContext(Dispatchers.IO) {
                    resolver.first(selected) { name -> statusView?.post { if (isAdded && status === statusView) statusView?.text = getString(R.string.next_catalog_checking, name) } }
                }
                if (!resolver.active()) return@launch
                if (first == null) { status?.setText(R.string.next_catalog_no_playable); return@launch }
                val (sourceIndex, resolved) = first
                val page = resolved.page
                val mainId = page.getId()
                withContext(Dispatchers.IO) {
                    if (!resolver.active()) return@withContext
                    setKey(DOWNLOAD_HEADER_CACHE, mainId.toString(), DownloadObjects.DownloadHeaderCached(page.apiName, page.url, page.type, page.name, page.posterUrl, System.currentTimeMillis(), mainId))
                    TrackingJournal.remember(profile, mainId, page, current.media)
                    DataStoreHelper.setDub(mainId, resolved.audio)
                }
                if (!resolver.active()) return@launch
                activity?.navigate(R.id.global_to_navigation_player, GeneratorPlayer.newInstance(CatalogPlaybackGenerator(resolver, sourceIndex, resolved), resolved.selectedIndex, HashMap(page.syncData)))
                status?.isVisible = false
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (_: Exception) { status?.setText(R.string.next_catalog_no_playable) }
            finally { setBusy(false) }
        }
    }
    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putInt("season", coordinates.season); outState.putInt("episode", coordinates.episode)
        outState.putString("audio", coordinates.audio?.name); outState.putString("episodeTitle", episodeTitle); outState.putBoolean("selectionChanged", selectionChanged)
    }
    override fun onDestroyView() {
        stopPreview(); preview = null; previewButton = null; muteButton = null; like = null; dislike = null; sourceSelect = null
        sourceJob?.cancel(); sourceJob = null
        playback?.cancel(); episodeJob?.cancel(); infoJob?.cancel(); playback = null; episodeJob = null; infoJob = null
        play = null; save = null; selection = null; audio = null; remind = null; status = null; spinner = null; cancel = null
        art = null; titleView = null; metaView = null; taglineView = null; overviewView = null; overviewAction = null; attribution = null
        episodePanel = null; episodeRows = null; seasonButton = null; episodeMessage = null
        super.onDestroyView()
    }
}
