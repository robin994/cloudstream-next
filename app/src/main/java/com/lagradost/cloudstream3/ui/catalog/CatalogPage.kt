package com.lagradost.cloudstream3.ui.catalog

import android.content.Context
import android.graphics.Color
import android.graphics.Rect
import android.os.SystemClock
import android.view.MotionEvent
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import android.widget.PopupMenu
import com.lagradost.cloudstream3.ui.result.VideoWatchState
import com.lagradost.cloudstream3.tracking.TrackingJournal
import com.lagradost.cloudstream3.tracking.TrackingRegistry
import androidx.lifecycle.findViewTreeLifecycleOwner
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import androidx.appcompat.app.AlertDialog
import androidx.core.view.isVisible
import androidx.core.view.doOnNextLayout
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import com.lagradost.cloudstream3.R
import com.lagradost.cloudstream3.ui.next.HomeContentFocus
import com.lagradost.cloudstream3.SearchResponse
import com.lagradost.cloudstream3.tracking.CatalogEntry
import com.lagradost.cloudstream3.tracking.CatalogSection
import com.lagradost.cloudstream3.tracking.TrackingKind
import com.lagradost.cloudstream3.tracking.TrackingTitle
import com.lagradost.cloudstream3.utils.DataStoreHelper
import com.lagradost.cloudstream3.utils.ImageLoader.loadImage
import com.lagradost.cloudstream3.utils.UIHelper.getResourceColor

private data class CatalogCard(val entry: CatalogEntry?, val local: SearchResponse? = null, val resume: Boolean = false) {
    val title get() = entry?.media?.title ?: local?.name.orEmpty()
    val poster get() = entry?.media?.posterUrl ?: local?.posterUrl
    val key get() = local?.let { "${it.apiName}:${it.url}:${it.id}" } ?: entry?.media?.let(CatalogIdentity::key).orEmpty()
}

/** Lightweight native catalogue screen, shared between TV and phone. No vendor-specific API calls. */
class CatalogPage(
    context: Context,
    private val discover: Boolean,
    private val tv: Boolean,
    private val refresh: () -> Unit,
    private val manage: () -> Unit,
    private val open: (CatalogEntry) -> Unit,
    private val openLocal: (SearchResponse, Boolean) -> Unit,
    private val changed: () -> Unit,
) : ScrollView(context) {
    private fun dp(value: Int) = (value * resources.displayMetrics.density + 0.5f).toInt()
    private val body = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(16), dp(6), dp(16), dp(28))
        clipChildren = false
        clipToPadding = false
    }
    private val fg = context.getResourceColor(R.attr.textColor)
    private val bg = context.getResourceColor(R.attr.primaryBlackBackground)
    private val sub = context.getResourceColor(R.attr.grayTextColor)
    private val surface = context.getResourceColor(R.attr.boxItemBackground)
    private var state = CatalogState()
    private var kindFilter: TrackingKind? = null
    private val filterButtons = mutableMapOf<TrackingKind?, TextView>()
    private val sourceLabel = label(12f, sub)
    private val hero = FrameLayout(context)
    private val heroImage = ImageView(context).apply { scaleType = ImageView.ScaleType.CENTER_CROP }
    private val heroRank = label(14f, Color.WHITE, true)
    private val heroTitle = label(if (tv) 35f else 25f, Color.WHITE, true).apply { maxLines = 2; ellipsize = TextUtils.TruncateAt.END }
    private val heroDescription = label(15f, Color.WHITE).apply { maxLines = if (tv) 3 else 2; ellipsize = TextUtils.TruncateAt.END }
    private val heroOpen = button(R.string.next_catalog_details) { heroItems.getOrNull(heroIndex)?.let(open) }
    private val heroSave = button(R.string.next_catalog_save) { heroItems.getOrNull(heroIndex)?.let {
        val profile = DataStoreHelper.currentAccount
        if (it.releaseAtMs?.let { date -> date > System.currentTimeMillis() } == true) ReleaseReminder.toggle(context, profile, it)
        else CatalogStore.toggle(profile, it.media)
        changed(); renderHero()
    } }
    private var heroItems: List<CatalogEntry> = emptyList()
    private var heroIndex = 0
    private val heroEmpty = label(18f, fg, true)
    private val heroControls = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
    private val heroPrev = buttonText("‹") { cycle(-1) }.apply { contentDescription = context.getString(R.string.next_catalog_prev) }
    private val heroNext = buttonText("›") { cycle(1) }.apply { contentDescription = context.getString(R.string.next_catalog_next) }
    private val rows = linkedMapOf<String, Shelf>()
    private var heroProfile = ""
    private var lastHeroInteraction = 0L
    private val heroTimer = object : Runnable {
        override fun run() {
            if (!isAttachedToWindow || discover) return
            val visible = Rect()
            if (isShown && hasWindowFocus() && heroItems.size > 1 && !hero.hasFocus() &&
                hero.getGlobalVisibleRect(visible) && visible.height() >= hero.height / 2 &&
                SystemClock.elapsedRealtime() - lastHeroInteraction >= 6000L) cycle(1, manual = false)
            postDelayed(this, 6000L)
        }
    }
    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        removeCallbacks(heroTimer)
        if (!discover) postDelayed(heroTimer, 6000L)
    }
    override fun onDetachedFromWindow() {
        removeCallbacks(heroTimer)
        super.onDetachedFromWindow()
    }
    override fun dispatchTouchEvent(event: MotionEvent): Boolean {
        if (event.actionMasked == MotionEvent.ACTION_DOWN || event.actionMasked == MotionEvent.ACTION_UP) lastHeroInteraction = SystemClock.elapsedRealtime()
        return super.dispatchTouchEvent(event)
    }


    init {
        id = R.id.next_catalog_page
        isFillViewport = true
        isVerticalScrollBarEnabled = false
        descendantFocusability = ViewGroup.FOCUS_AFTER_DESCENDANTS
        setBackgroundColor(bg)
        addView(body, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        val top = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        val titleGroup = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        titleGroup.addView(label(24f, fg, true).apply { setText(if (discover) R.string.next_catalog_discover else R.string.next_tracking_for_you) })
        titleGroup.addView(sourceLabel)
        top.addView(titleGroup, LinearLayout.LayoutParams(0, -2, 1f))
        top.addView(button(R.string.next_tracking_services, manage))
        top.addView(button(R.string.next_catalog_refresh, refresh))
        body.addView(top)
        if (discover) {
            val filter = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL }
            for ((type, text) in listOf(null to R.string.next_browse_all, TrackingKind.MOVIE to R.string.movies, TrackingKind.SHOW to R.string.tv_series, TrackingKind.ANIME to R.string.anime)) {
                val b = button(text) { kindFilter = type; render(state) }
                filterButtons[type] = b; filter.addView(b)
            }
            body.addView(filter)
        } else {
            buildHero()
            shelf("mine", R.string.next_catalog_my_list)
            shelf("pending", R.string.next_catalog_pending)
            shelf("resume", R.string.next_catalog_continue)
            shelf("recommended", R.string.next_catalog_recommended)
        }
        if (discover) {
            shelf("trending", R.string.next_catalog_trending)
            shelf("popular", R.string.next_catalog_popular)
            shelf("upcoming", R.string.next_catalog_upcoming)
            shelf("anticipated", R.string.next_catalog_anticipated)
        } else {
            shelf("upcoming", R.string.next_catalog_upcoming)
            shelf("popular", R.string.next_catalog_popular)
        }
    }
    /** Prefer the actual video catalog over the management actions when entering from the Home strip. */
    fun requestEntryFocus(): Boolean {
        if (heroItems.isNotEmpty() && HomeContentFocus.request(heroOpen)) return true
        if (rows.values.any { HomeContentFocus.requestFirst(it.recycler) }) return true
        return HomeContentFocus.requestFirst(this)
    }
    private fun label(size: Float, color: Int, bold: Boolean = false) = TextView(context).apply {
        textSize = size; setTextColor(color)
        if (bold) typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
    }
    private fun button(res: Int, action: () -> Unit) = buttonText(context.getString(res), action)
    private fun buttonText(text: String, action: () -> Unit) = label(14f, fg, true).apply {
        this.text = text; gravity = Gravity.CENTER; minHeight = dp(44); setPadding(dp(12), dp(7), dp(12), dp(7))
        maxLines = 2; isFocusable = true; isClickable = true
        background = GradientDrawable().apply { setColor(surface); cornerRadius = dp(10).toFloat() }
        foreground = androidx.appcompat.content.res.AppCompatResources.getDrawable(context, R.drawable.outline_drawable_less)
        layoutParams = LinearLayout.LayoutParams(-2, -2).apply { marginEnd = dp(6); topMargin = dp(4); bottomMargin = dp(4) }
        setOnClickListener { action() }
    }
    private fun buildHero() {
        hero.background = GradientDrawable().apply { setColor(surface); cornerRadius = dp(12).toFloat() }
        hero.clipToOutline = true
        hero.setOnClickListener { heroItems.getOrNull(heroIndex)?.let(open) }
        hero.isFocusable = false
        hero.addView(heroImage, FrameLayout.LayoutParams(-1, -1))
        hero.addView(View(context).apply { setBackgroundResource(R.drawable.next_hero_scrim) }, FrameLayout.LayoutParams(-1, -1))
        val caption = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL; setPadding(dp(20), dp(16), dp(20), dp(16))
        }
        caption.addView(heroRank); caption.addView(heroTitle); caption.addView(heroDescription)
        heroControls.addView(heroOpen); heroControls.addView(heroSave); heroControls.addView(heroPrev); heroControls.addView(heroNext)
        caption.addView(heroControls)
        hero.addView(caption, FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM))
        heroEmpty.gravity = Gravity.CENTER
        heroEmpty.setPadding(dp(16), dp(16), dp(16), dp(16))
        hero.addView(heroEmpty, FrameLayout.LayoutParams(-1, -1))
        body.addView(hero, LinearLayout.LayoutParams(-1, dp(if (tv) 310 else 300)).apply { topMargin = dp(12); bottomMargin = dp(8) })
    }
    private fun cycle(step: Int, manual: Boolean = true) {
        if (manual) lastHeroInteraction = SystemClock.elapsedRealtime()
        if (heroItems.isEmpty()) return
        heroIndex = (heroIndex + step + heroItems.size) % heroItems.size
        renderHero()
    }
    private fun renderHero() {
        val item = heroItems.getOrNull(heroIndex)
        heroEmpty.isVisible = item == null
        heroControls.isVisible = item != null
        heroTitle.isVisible = item != null
        heroRank.isVisible = item != null
        heroDescription.isVisible = !item?.overview.isNullOrBlank()
        if (item == null) {
            heroImage.loadImage(null as String?)
            heroEmpty.text = context.getString(messageFor(CatalogSection.TRENDING))
            return
        }
        heroImage.loadImage(item.backdropUrl ?: item.media.posterUrl)
        heroRank.text = context.getString(R.string.next_catalog_hero_rank, heroIndex + 1, heroItems.size)
        heroTitle.text = item.media.title
        heroDescription.text = item.overview
        val profile = DataStoreHelper.currentAccount
        heroSave.setText(if (item.releaseAtMs?.let { it > System.currentTimeMillis() } == true) {
            if (ReleaseReminder.isSet(profile, item)) R.string.next_catalog_cancel_reminder else R.string.next_catalog_reminder
        } else if (CatalogStore.contains(profile, item.media)) R.string.next_catalog_remove else R.string.next_catalog_save)
        heroPrev.isVisible = heroItems.size > 1; heroNext.isVisible = heroItems.size > 1
    }
    private inner class Shelf(title: Int, private val upcoming: Boolean, private val hideWhenEmpty: Boolean) {
        val heading = label(21f, fg, true).apply { setText(title); setPadding(0, dp(18), 0, dp(8)) }
        val empty = label(14f, sub).apply { setPadding(0, dp(6), 0, dp(12)) }
        val adapter = CardAdapter(upcoming)
        val recycler = RecyclerView(context).apply {
            layoutManager = LinearLayoutManager(context, LinearLayoutManager.HORIZONTAL, false)
            adapter = this@Shelf.adapter
            isHorizontalScrollBarEnabled = false
            clipToPadding = false
            clipChildren = false
            descendantFocusability = ViewGroup.FOCUS_AFTER_DESCENDANTS
            itemAnimator = null
        }
        init {
            if (hideWhenEmpty) { heading.isVisible = false; empty.isVisible = false; recycler.isVisible = false }
            body.addView(heading); body.addView(empty)
            body.addView(recycler, LinearLayout.LayoutParams(-1, dp(if (tv) 220 else 210)))
        }
        fun bind(items: List<CatalogCard>, message: Int) {
            val populated = items.isNotEmpty()
            val recoverFocus = tv && hideWhenEmpty && !populated && recycler.hasFocus()
            heading.isVisible = populated || !hideWhenEmpty
            recycler.isVisible = populated
            empty.isVisible = !populated && !hideWhenEmpty
            empty.setText(message)
            adapter.submitList(items)
            // Removing the final focused card must not strand TV focus on a now-hidden shelf.
            if (recoverFocus) body.doOnNextLayout {
                if (isShown && hasWindowFocus() && (findFocus() == null || findFocus() === this@CatalogPage)) requestEntryFocus()
            }
        }
    }
    private fun shelf(key: String, title: Int) {
        rows[key] = Shelf(title, key == "upcoming", key in setOf("mine", "resume", "pending"))
    }
    private fun messageFor(section: CatalogSection): Int = when {
        section in state.loading -> R.string.next_tracking_loading
        section in state.failures -> R.string.next_catalog_unavailable
        !state.connected -> R.string.next_catalog_connect
        else -> R.string.next_catalog_no_titles
    }
    fun render(newState: CatalogState) {
        state = newState
        sourceLabel.text = state.providerName?.let { context.getString(R.string.next_catalog_data_from, it) } ?: context.getString(R.string.next_catalog_local_only)
        filterButtons.forEach { (kind, view) -> view.isSelected = kindFilter == kind; view.alpha = if (kindFilter == kind) 1f else .7f }
        fun entries(section: CatalogSection) = state.sections[section].orEmpty().filter { kindFilter == null || it.media.kind == kindFilter }.map { CatalogCard(it) }
        if (!discover) {
            val nextHero = state.sections[CatalogSection.TRENDING].orEmpty().take(10)
            val oldKey = heroItems.getOrNull(heroIndex)?.media?.let(CatalogIdentity::key)
            if (heroProfile != state.profile || heroItems != nextHero) {
                heroProfile = state.profile; heroItems = nextHero
                heroIndex = nextHero.indexOfFirst { CatalogIdentity.key(it.media) == oldKey }.coerceAtLeast(0)
                renderHero()
            } else if (nextHero.isEmpty()) renderHero()
            val remote = state.sections[CatalogSection.WATCHLIST].orEmpty()
            val catalog = state.sections.values.flatten()
            val mine = mutableListOf<CatalogCard>()
            fun add(card: CatalogCard) {
                val media = card.entry?.media ?: card.local?.let(CatalogIdentity::from)
                if (media == null || mine.none { previous ->
                        val other = previous.entry?.media ?: previous.local?.let(CatalogIdentity::from)
                        other != null && CatalogIdentity.same(media, other)
                    }) mine.add(card)
            }
            state.saved.forEach { title ->
                val entry = catalog.firstOrNull { CatalogIdentity.same(it.media, title) } ?: CatalogEntry(title, null, null, null, null)
                add(CatalogCard(entry))
            }
            state.bookmarks.filterNot { card -> CatalogIdentity.from(card)?.let { CatalogStore.isPending(state.profile, it) } == true }.forEach { add(CatalogCard(null, it)) }
            remote.filterNot { CatalogStore.isPending(state.profile, it.media) }.forEach { add(CatalogCard(it)) }
            rows["mine"]?.bind(mine, R.string.next_catalog_list_empty)
            val pending = CatalogStore.pending(state.profile).map { title -> CatalogCard(catalog.firstOrNull { CatalogIdentity.same(it.media, title) } ?: CatalogEntry(title, null, null, null, null)) }
            rows["pending"]?.bind(pending, R.string.next_catalog_no_titles)
            rows["resume"]?.bind(state.resume.map { CatalogCard(null, it, true) }, R.string.next_catalog_resume_empty)
            rows["recommended"]?.bind(entries(CatalogSection.RECOMMENDED), messageFor(CatalogSection.RECOMMENDED))
        }
        rows["trending"]?.bind(entries(CatalogSection.TRENDING), messageFor(CatalogSection.TRENDING))
        rows["upcoming"]?.bind(entries(CatalogSection.UPCOMING), messageFor(CatalogSection.UPCOMING))
        rows["popular"]?.bind(entries(CatalogSection.POPULAR), messageFor(CatalogSection.POPULAR))
        rows["anticipated"]?.bind(entries(CatalogSection.ANTICIPATED), messageFor(CatalogSection.ANTICIPATED))
    }
    private fun options(entry: CatalogEntry, upcoming: Boolean) {
        val profile = DataStoreHelper.currentAccount
        val saved = CatalogStore.contains(profile, entry.media)
        val canRemind = entry.releaseAtMs?.let { it > System.currentTimeMillis() } == true
        val action = if (canRemind) {
            if (ReleaseReminder.isSet(profile, entry)) R.string.next_catalog_cancel_reminder else R.string.next_catalog_reminder
        } else if (saved) R.string.next_catalog_remove else R.string.next_catalog_save
        val actions = arrayOf(context.getString(R.string.next_catalog_details), context.getString(action))
        AlertDialog.Builder(context).setTitle(entry.media.title + (entry.releaseLabel?.let { " · $it" } ?: ""))
            .setItems(actions) { _, which ->
                if (DataStoreHelper.currentAccount != profile) return@setItems
                if (which == 0) open(entry)
                else if (canRemind) {
                    val result = ReleaseReminder.toggle(context, profile, entry)
                    Toast.makeText(context, when (result) { true -> R.string.next_catalog_reminder_set; false -> R.string.next_catalog_reminder_cancelled; null -> R.string.next_catalog_reminder_unavailable }, Toast.LENGTH_LONG).show()
                    changed()
                } else { CatalogStore.toggle(profile, entry.media); changed() }
            }.setNegativeButton(android.R.string.cancel, null).show()
    }
    private fun resumeOptions(anchor: View, card: DataStoreHelper.ResumeWatchingResult) {
        val profile = DataStoreHelper.currentAccount
        PopupMenu(context, anchor).apply {
            menu.add(0, 1, 0, R.string.next_resume_mark_watched)
            menu.add(0, 2, 1, R.string.next_resume_remove)
            setOnMenuItemClickListener { item ->
                if (DataStoreHelper.currentAccount != profile || card.parentId == null) return@setOnMenuItemClickListener false
                if (item.itemId == 1) {
                    val event = TrackingJournal.markResume(profile, card)
                    DataStoreHelper.setVideoWatchState(card.id, VideoWatchState.Watched)
                    card.watchPos?.duration?.takeIf { it >= 30_000 }?.let { DataStoreHelper.setViewPos(card.id, it, it) }
                    val provider = TrackingRegistry.active(profile)
                    if (event != null && provider != null) {
                        val identity = TrackingRegistry.identity(profile)
                        findViewTreeLifecycleOwner()?.lifecycleScope?.launch {
                            val synced = withContext(Dispatchers.IO) {
                                if (TrackingRegistry.active(profile) !== provider || DataStoreHelper.currentAccount != profile) false
                                else if (TrackingJournal.pending(profile, provider).none { it.id == event.id && it.watchedAtMs == event.watchedAtMs }) true
                                else runCatching { provider.record(identity, event) }.getOrDefault(false).also { if (it) TrackingJournal.acknowledge(profile, provider, event) }
                            }
                            if (DataStoreHelper.currentAccount == profile) Toast.makeText(context, if (synced) R.string.next_tracking_feedback_synced else R.string.next_tracking_feedback_local, Toast.LENGTH_SHORT).show()
                        }
                    }
                }
                DataStoreHelper.removeLastWatched(card.parentId)
                changed()
                true
            }
            show()
        }
    }
    private inner class CardAdapter(private val upcoming: Boolean) : ListAdapter<CatalogCard, CardHolder>(object : DiffUtil.ItemCallback<CatalogCard>() {
        override fun areItemsTheSame(a: CatalogCard, b: CatalogCard) = a.key == b.key
        override fun areContentsTheSame(a: CatalogCard, b: CatalogCard) = a == b
    }) {
        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): CardHolder {
            val root = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL; isFocusable = true; isClickable = true
                setPadding(dp(3), dp(3), dp(3), dp(3))
                layoutParams = RecyclerView.LayoutParams(dp(if (tv) 127 else 116), -1).apply { marginEnd = dp(7) }
                foreground = androidx.appcompat.content.res.AppCompatResources.getDrawable(context, R.drawable.outline_drawable_less)
            }
            val image = ImageView(context).apply {
                scaleType = ImageView.ScaleType.CENTER_CROP
                background = GradientDrawable().apply { setColor(surface); cornerRadius = dp(8).toFloat() }
                clipToOutline = true
            }
            root.addView(image, LinearLayout.LayoutParams(-1, dp(if (tv) 158 else 150)))
            val title = label(13f, fg, true).apply { maxLines = 2; minLines = 2; ellipsize = TextUtils.TruncateAt.END; setPadding(0, dp(3), 0, 0) }
            root.addView(title)
            val info = label(11f, sub).apply { maxLines = 1; ellipsize = TextUtils.TruncateAt.END }
            root.addView(info)
            val progress = ProgressBar(context, null, android.R.attr.progressBarStyleHorizontal).apply { max = 100 }
            root.addView(progress, LinearLayout.LayoutParams(-1, dp(3)))
            return CardHolder(root, image, title, info, progress)
        }
        override fun onBindViewHolder(holder: CardHolder, position: Int) {
            val card = getItem(position)
            holder.image.loadImage(card.poster, card.local?.posterHeaders)
            holder.title.text = card.title
            holder.info.text = card.entry?.releaseLabel ?: card.entry?.media?.year?.toString() ?: card.local?.apiName.orEmpty()
            val resume = card.local as? DataStoreHelper.ResumeWatchingResult
            holder.progress.isVisible = card.resume && resume?.watchPos?.duration?.let { it > 0 } == true
            if (holder.progress.isVisible) resume?.watchPos?.let { holder.progress.progress = (it.position * 100L / it.duration).coerceIn(0, 100).toInt() }
            holder.itemView.contentDescription = card.title + " · " + holder.info.text
            holder.itemView.setOnClickListener {
                card.local?.let { openLocal(it, card.resume) } ?: card.entry?.let(open)
            }
            holder.itemView.setOnLongClickListener {
                val resume = card.local as? DataStoreHelper.ResumeWatchingResult
                if (card.resume && resume != null) { resumeOptions(holder.itemView, resume); true }
                else card.entry?.let { options(it, upcoming); true } ?: false
            }
        }
        override fun onViewRecycled(holder: CardHolder) { holder.image.loadImage(null as String?); super.onViewRecycled(holder) }
    }
    private class CardHolder(root: View, val image: ImageView, val title: TextView, val info: TextView, val progress: ProgressBar) : RecyclerView.ViewHolder(root)
}
