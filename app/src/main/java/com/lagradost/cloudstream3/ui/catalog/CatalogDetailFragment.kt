package com.lagradost.cloudstream3.ui.catalog

import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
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
        setText(res); isFocusable = true; isClickable = true; gravity = Gravity.CENTER; minHeight = dp(48)
        setPadding(dp(16), dp(10), dp(16), dp(10)); maxLines = 2
        background = GradientDrawable().apply { setColor(if (primary) Color.WHITE else 0xff383838.toInt()); cornerRadius = dp(10).toFloat() }
        foreground = androidx.appcompat.content.res.AppCompatResources.getDrawable(requireContext(), R.drawable.outline_drawable_less)
        layoutParams = LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) }
        setOnClickListener { action() }
    }
    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View {
        val ctx = requireContext()
        val item = read(arguments) ?: return TextView(ctx).apply { setText(R.string.next_catalog_no_titles) }
        entry = item
        profile = DataStoreHelper.currentAccount
        savedInstanceState?.let { data ->
            coordinates = CatalogCoordinates(data.getInt("season", 1), data.getInt("episode", 1), data.getString("audio")?.let { runCatching { DubStatus.valueOf(it) }.getOrNull() })
            episodeTitle = data.getString("episodeTitle"); selectionChanged = data.getBoolean("selectionChanged")
        }
        val tv = isLayout(TV or EMULATOR)
        val root = ScrollView(ctx).apply { isFillViewport = true; isVerticalScrollBarEnabled = false; setBackgroundColor(ctx.getResourceColor(R.attr.primaryBlackBackground)) }
        val body = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(20), dp(12), dp(20), dp(28)); clipChildren = false }
        root.addView(body, FrameLayout.LayoutParams(-1, -2))
        val hero = FrameLayout(ctx).apply { background = GradientDrawable().apply { setColor(0xff252525.toInt()); cornerRadius = dp(14).toFloat() }; clipToOutline = true }
        val art = ImageView(ctx).apply { scaleType = ImageView.ScaleType.CENTER_CROP; loadImage(item.backdropUrl ?: item.media.posterUrl) }
        hero.addView(art, FrameLayout.LayoutParams(-1, -1))
        hero.addView(View(ctx).apply { setBackgroundResource(R.drawable.next_hero_scrim) }, FrameLayout.LayoutParams(-1, -1))
        val title = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(20), dp(16), dp(20), dp(20)) }
        title.addView(label(if (tv) 35f else 27f, Color.WHITE, true).apply { text = item.media.title })
        title.addView(label(15f, 0xffdddddd.toInt()).apply {
            text = listOfNotNull(item.media.year?.toString(), getString(when (item.media.kind) { TrackingKind.MOVIE -> R.string.movies; TrackingKind.SHOW -> R.string.tv_series; TrackingKind.ANIME -> R.string.anime }), item.releaseLabel).joinToString(" · ")
        })
        hero.addView(title, FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM))
        body.addView(hero, LinearLayout.LayoutParams(-1, dp(if (tv) 265 else 255)))
        val actions = LinearLayout(ctx).apply { orientation = if (tv) LinearLayout.HORIZONTAL else LinearLayout.VERTICAL; gravity = Gravity.CENTER_VERTICAL }
        fun addAction(view: TextView) {
            if (tv) actions.addView(view, LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = dp(8); topMargin = dp(8) })
            else actions.addView(view)
        }
        play = button(R.string.next_catalog_play, true) { startPlayback() }.also(::addAction)
        save = button(R.string.next_catalog_save) {
            if (DataStoreHelper.currentAccount == profile) { CatalogStore.toggle(profile, item.media); updateActions() }
        }.also(::addAction)
        if (item.releaseAtMs?.let { it > System.currentTimeMillis() } == true || ReleaseReminder.isSet(profile, item)) {
            remind = button(R.string.next_catalog_reminder) {
                if (DataStoreHelper.currentAccount != profile) return@button
                val result = ReleaseReminder.toggle(ctx, profile, item)
                Toast.makeText(ctx, when (result) { true -> R.string.next_catalog_reminder_set; false -> R.string.next_catalog_reminder_cancelled; null -> R.string.next_catalog_reminder_unavailable }, Toast.LENGTH_LONG).show()
                updateActions()
            }.also(::addAction)
        }
        body.addView(actions)
        if (item.media.kind != TrackingKind.MOVIE) {
            val episodeActions = LinearLayout(ctx).apply { orientation = if (tv) LinearLayout.HORIZONTAL else LinearLayout.VERTICAL }
            selection = button(R.string.next_catalog_episodes) { chooseEpisodes() }.also { v ->
                episodeActions.addView(v, if (tv) LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = dp(8); topMargin = dp(8) } else LinearLayout.LayoutParams(-1,-2))
            }
            if (item.media.kind == TrackingKind.ANIME) audio = button(R.string.next_audio_all) { chooseAudio() }.also { v ->
                episodeActions.addView(v, if (tv) LinearLayout.LayoutParams(0, -2, 1f).apply { topMargin = dp(8) } else LinearLayout.LayoutParams(-1,-2))
            }
            body.addView(episodeActions)
        }
        status = label(14f, ctx.getResourceColor(R.attr.grayTextColor)).apply { setPadding(0, dp(10), 0, dp(4)) }.also(body::addView)
        spinner = ProgressBar(ctx).apply { isVisible = false }.also { body.addView(it, LinearLayout.LayoutParams(dp(32), dp(32))) }
        cancel = button(android.R.string.cancel) { playback?.cancel(); episodeJob?.cancel(); setBusy(false); status?.setText(R.string.next_catalog_idle_play) }.apply { isVisible = false }.also(body::addView)
        if (!item.overview.isNullOrBlank()) body.addView(label(16f, ctx.getResourceColor(R.attr.textColor)).apply { setPadding(0, dp(16), 0, dp(10)); text = item.overview })
        body.addView(button(R.string.next_catalog_back) { activity?.onBackPressedDispatcher?.onBackPressed() })
        updateActions()
        status?.setText(R.string.next_catalog_idle_play)
        return root
    }
    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        play?.requestFocus()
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
                    updateActions()
                }
            }
        }
    }
    private fun updateActions() {
        val item = entry ?: return
        save?.setText(if (CatalogStore.contains(profile, item.media)) R.string.next_catalog_remove else R.string.next_catalog_save)
        remind?.setText(if (ReleaseReminder.isSet(profile, item)) R.string.next_catalog_cancel_reminder else R.string.next_catalog_reminder)
        selection?.text = getString(R.string.next_catalog_episode_selection, coordinates.season, coordinates.episode) + (episodeTitle?.let { " · $it" } ?: "")
        audio?.setText(when (coordinates.audio) { DubStatus.Subbed -> R.string.next_audio_sub; DubStatus.Dubbed -> R.string.next_audio_dub; else -> R.string.next_audio_all })
    }
    private fun chooseAudio() {
        val values = listOf(null, DubStatus.Subbed, DubStatus.Dubbed)
        AlertDialog.Builder(requireContext()).setTitle(R.string.next_audio_all)
            .setSingleChoiceItems(arrayOf(getString(R.string.next_audio_all), getString(R.string.next_audio_sub), getString(R.string.next_audio_dub)), values.indexOf(coordinates.audio).coerceAtLeast(0)) { dialog, index ->
                coordinates = coordinates.copy(audio = values[index]); selectionChanged = true; updateActions(); dialog.dismiss()
            }.setNegativeButton(android.R.string.cancel, null).show()
    }
    private fun chooseEpisodes() {
        val item = entry ?: return
        episodes?.takeIf { it.isNotEmpty() }?.let { showSeasons(it); return }
        val provider = TrackingRegistry.active(profile) as? CatalogEpisodeProvider
        if (provider == null || item.media.ids.isEmpty()) { manualEpisodes(); return }
        if (episodeJob?.isActive == true || playback?.isActive == true) return
        val identity = TrackingRegistry.identity(profile)
        setBusy(true); status?.setText(R.string.next_tracking_loading)
        episodeJob = viewLifecycleOwner.lifecycleScope.launch {
            try {
                val items = withContext(Dispatchers.IO) { provider.episodes(identity, item.media) }
                if (DataStoreHelper.currentAccount != profile || TrackingRegistry.active(profile) !== provider) return@launch
                episodes = items.filter { it.season >= 0 && it.episode > 0 }.distinctBy { it.season to it.episode }
                if (episodes.isNullOrEmpty()) manualEpisodes() else showSeasons(episodes.orEmpty())
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) { if (isAdded) manualEpisodes() }
            finally { setBusy(false); status?.setText(R.string.next_catalog_idle_play) }
        }
    }
    private fun showSeasons(items: List<CatalogEpisode>) {
        val seasons = items.map { it.season }.distinct().sorted()
        AlertDialog.Builder(requireContext()).setTitle(R.string.season).setItems(seasons.map { getString(R.string.next_catalog_season_number, it) }.toTypedArray()) { _, which ->
            val values = items.filter { it.season == seasons[which] }.sortedBy { it.episode }
            AlertDialog.Builder(requireContext()).setTitle(R.string.next_catalog_episodes).setItems(values.map { getString(R.string.next_catalog_episode_number, it.episode) + (it.title?.let { name -> " · $name" } ?: "") }.toTypedArray()) { _, index ->
                val selected = values[index]
                coordinates = coordinates.copy(season = selected.season, episode = selected.episode); episodeTitle = selected.title; selectionChanged = true; updateActions()
            }.setNegativeButton(android.R.string.cancel, null).show()
        }.setNeutralButton(R.string.next_catalog_manual) { _, _ -> manualEpisodes() }.setNegativeButton(android.R.string.cancel, null).show()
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
        play?.isEnabled = !busy; selection?.isEnabled = !busy; audio?.isEnabled = !busy
        spinner?.isVisible = busy; cancel?.isVisible = busy
        if (busy) cancel?.requestFocus() else play?.requestFocus()
    }
    private fun startPlayback() {
        val item = entry ?: return
        if (playback?.isActive == true || episodeJob?.isActive == true || DataStoreHelper.currentAccount != profile) return
        val ctx = requireContext()
        val resolver = CatalogResolver(ctx, item.media)
        if (resolver.names.isEmpty()) { status?.setText(R.string.next_catalog_no_sources); return }
        val selected = coordinates
        val statusView = status
        selectionChanged = true
        setBusy(true)
        playback = viewLifecycleOwner.lifecycleScope.launch {
            try {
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
                    TrackingJournal.remember(profile, mainId, page)
                    DataStoreHelper.setDub(mainId, resolved.audio)
                }
                if (!resolver.active()) return@launch
                activity?.navigate(R.id.global_to_navigation_player, GeneratorPlayer.newInstance(CatalogPlaybackGenerator(resolver, sourceIndex, resolved), resolved.selectedIndex, HashMap(page.syncData)))
                status?.setText(R.string.next_catalog_idle_play)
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
        playback?.cancel(); episodeJob?.cancel(); playback = null; episodeJob = null
        play = null; save = null; selection = null; audio = null; remind = null; status = null; spinner = null; cancel = null
        super.onDestroyView()
    }
}
