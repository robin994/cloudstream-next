package com.lagradost.cloudstream3.ui.catalog

import android.content.Context
import android.graphics.Color
import android.content.res.ColorStateList
import android.graphics.Rect
import android.os.SystemClock
import android.view.MotionEvent
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.LayerDrawable
import android.graphics.drawable.ClipDrawable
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
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.withContext
import androidx.appcompat.app.AlertDialog
import androidx.core.view.isVisible
import androidx.core.view.doOnNextLayout
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.GridLayoutManager
import android.widget.HorizontalScrollView
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import com.lagradost.cloudstream3.R
import com.lagradost.cloudstream3.ui.next.HomeContentFocus
import com.lagradost.cloudstream3.ui.next.NextTvStyle
import com.lagradost.cloudstream3.SearchResponse
import com.lagradost.cloudstream3.tracking.CatalogEntry
import com.lagradost.cloudstream3.tracking.CatalogSection
import com.lagradost.cloudstream3.tracking.TrackingKind
import com.lagradost.cloudstream3.tracking.TrackingTitle
import com.lagradost.cloudstream3.utils.DataStoreHelper
import com.lagradost.cloudstream3.utils.ImageLoader.loadImage
import com.lagradost.cloudstream3.utils.UIHelper.getResourceColor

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
    private val embeddedPersonal: Boolean = false,
    private val libraryMode: Boolean = false,
    private val openOtherLibraries: (() -> Unit)? = null,
    private val openCloudResume: (com.lagradost.cloudstream3.tracking.PlaybackCheckpoint) -> Unit = {},
    private val playFeatured: (CatalogEntry) -> Unit = open,
) : ScrollView(context) {
    private fun dp(value: Int) = (value * resources.displayMetrics.density + 0.5f).toInt()
    private val wideTv = tv && resources.configuration.screenWidthDp >= 720
    private val cinematic = wideTv && !discover && !embeddedPersonal && !libraryMode
    private val cinematicBackground = 0xff0a0d13.toInt()
    private val contentInset = dp(38)
    private val body = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        val inset = if (cinematic) 0 else if (wideTv && !embeddedPersonal) contentInset else dp(16)
        setPadding(inset, if (cinematic) 0 else dp(6), inset, dp(28))
        clipChildren = false
        clipToPadding = false
    }
    private val fg = if (cinematic) 0xfff4f4f5.toInt() else context.getResourceColor(R.attr.textColor)
    private val bg = if (cinematic) cinematicBackground else context.getResourceColor(R.attr.primaryBlackBackground)
    private val sub = if (cinematic) 0xffb7bec9.toInt() else context.getResourceColor(R.attr.grayTextColor)
    private val surface = context.getResourceColor(R.attr.boxItemBackground)
    private var state = CatalogState()
    private var kindFilter: TrackingKind? = null
    private val filterButtons = mutableMapOf<TrackingKind?, TextView>()
    private val sourceLabel = label(12f, sub)
    private var libraryTab = "all"
    private var libraryLimit = 36
    private val libraryButtons = linkedMapOf<String, TextView>()
    private var libraryMore: TextView? = null
    private val hero = FrameLayout(context)
    private val heroImage = ImageView(context).apply { scaleType = ImageView.ScaleType.CENTER_CROP }
    private val heroTitle = label(if (cinematic) 42f else if (tv) 35f else 25f, Color.WHITE, true).apply {
        id = R.id.next_hero_title; maxLines = 2; ellipsize = TextUtils.TruncateAt.END
        if (cinematic) { typeface = Typeface.create("sans-serif-black", Typeface.BOLD); includeFontPadding = false }
    }
    private val heroLocalization = CatalogTextBinding(heroTitle)
    private val heroDescription = label(15f, if (cinematic) sub else Color.WHITE).apply { maxLines = if (tv) 3 else 2; ellipsize = TextUtils.TruncateAt.END }
    private val heroBadge = label(10f, 0xffdeebf8.toInt(), true).apply {
        setText(R.string.next_hero_featured); letterSpacing = .06f; setPadding(dp(8),dp(3),dp(8),dp(3))
        setBackgroundResource(R.drawable.next_hero_badge)
    }
    private val heroMetadata = label(13f, fg, true).apply { maxLines = 1; ellipsize = TextUtils.TruncateAt.END }
    private val heroLogo = ImageView(context).apply { scaleType = ImageView.ScaleType.FIT_START; isVisible = false }
    private val heroCaption = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
    private val heroPrimary = button(R.string.next_catalog_play) { heroItems.getOrNull(heroIndex)?.let(::playHero) }.apply { id = R.id.next_hero_primary }
    private val heroOpen = button(R.string.next_catalog_details) { heroItems.getOrNull(heroIndex)?.let(open) }
    private val heroSave = button(R.string.next_catalog_save) { heroItems.getOrNull(heroIndex)?.let {
        performCatalogAction(state.profile, it)
    } }
    private var actionJob: Job? = null
    private var optionsJob: Job? = null
    private var heroActionOverride: Pair<CatalogEntry, CatalogActionState>? = null
    private var heroItems: List<CatalogEntry> = emptyList()
    private var heroIndex = 0
    private var heroImageUrl: String? = null
    private val heroEmpty = label(18f, fg, true)
    private val heroControls = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
    private val heroPrev = buttonText("‹") { cycle(-1) }.apply { contentDescription = context.getString(R.string.next_catalog_prev) }
    private val heroNext = buttonText("›") { cycle(1) }.apply { contentDescription = context.getString(R.string.next_catalog_next) }
    private val heroDots = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO }
    private val dotViews = ArrayList<View>(10)
    private var dotCount = -1
    private var dotIndex = -1
    private var heroDetailsJob: Job? = null
    private var heroDetailKey: Triple<String, TrackingTitle, String>? = null
    private var heroPresentation: CatalogHeroPresentation.Data? = null
    private var heroLogoUrl: String? = null
    private val rows = linkedMapOf<String, Shelf>()
    private val posterPool = RecyclerView.RecycledViewPool().apply { setMaxRecycledViews(0, 12) }
    private data class SectionCards(val entries: List<CatalogEntry>, val filter: TrackingKind?, val cards: List<CatalogCard>)
    private val sectionCards = mutableMapOf<CatalogSection, SectionCards>()
    private var heroProfile = ""
    private var lastHeroInteraction = 0L
    private var captionHeader: View? = null
    private val captionHeaderListener = View.OnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> resizeCinematicHero(width,height) }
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
        if (cinematic) {
            captionHeader = rootView.findViewById(R.id.next_top_bar)
            captionHeader?.addOnLayoutChangeListener(captionHeaderListener)
            resizeCinematicHero(width,height)
        }
        removeCallbacks(heroTimer)
        if (!discover && !embeddedPersonal && !libraryMode) postDelayed(heroTimer, 6000L)
        if (cinematic && heroItems.isNotEmpty()) renderHero()
    }
    override fun onDetachedFromWindow() {
        captionHeader?.removeOnLayoutChangeListener(captionHeaderListener); captionHeader = null
        removeCallbacks(heroTimer)
        heroDetailsJob?.cancel(); heroDetailsJob = null; heroDetailKey = null
        optionsJob?.cancel()
        optionsJob = null
        super.onDetachedFromWindow()
    }
    override fun dispatchTouchEvent(event: MotionEvent): Boolean {
        if (event.actionMasked == MotionEvent.ACTION_DOWN || event.actionMasked == MotionEvent.ACTION_UP) lastHeroInteraction = SystemClock.elapsedRealtime()
        return super.dispatchTouchEvent(event)
    }


    init {
        id = if (embeddedPersonal) R.id.next_source_personal_shelves else R.id.next_catalog_page
        isFillViewport = !embeddedPersonal
        if (embeddedPersonal) { isNestedScrollingEnabled = false; body.setPadding(dp(16), 0, dp(16), 0) }
        isVerticalScrollBarEnabled = false
        descendantFocusability = ViewGroup.FOCUS_AFTER_DESCENDANTS
        setBackgroundColor(bg)
        addView(body, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        val top = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        val titleGroup = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        titleGroup.addView(label(24f, fg, true).apply { setText(when { libraryMode -> R.string.library; discover -> R.string.next_catalog_discover; else -> R.string.next_tracking_for_you }) })
        titleGroup.addView(sourceLabel)
        top.addView(titleGroup, LinearLayout.LayoutParams(0, -2, 1f))
        top.addView(button(R.string.next_catalog_refresh, refresh))
        if (libraryMode && openOtherLibraries != null) top.addView(button(R.string.next_library_other_services, openOtherLibraries))
        if (!embeddedPersonal && !cinematic) body.addView(top)
        if (libraryMode) {
            val tabs = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL }
            for ((key, title) in listOf("all" to R.string.next_browse_all, "watching" to R.string.type_watching, "completed" to R.string.type_completed,
                "favorites" to R.string.next_library_favorites, "mine" to R.string.next_catalog_my_list, "onhold" to R.string.type_on_hold,
                "dropped" to R.string.type_dropped, "history" to R.string.next_library_history, "pending" to R.string.next_catalog_pending)) {
                val tab = button(title) { libraryTab = key; libraryLimit = 36; render(state) }
                libraryButtons[key] = tab; tabs.addView(tab)
            }
            body.addView(HorizontalScrollView(context).apply { isHorizontalScrollBarEnabled = false; addView(tabs, FrameLayout.LayoutParams(-2,-2)) })
            rows["library"] = Shelf(R.string.library, false, false, grid = true)
            rows["library"]?.heading?.visibility = View.GONE
            libraryMore = button(R.string.next_library_more) { libraryLimit += 36; render(state) }.also { body.addView(it) }
        } else if (embeddedPersonal) {
            shelf("mine", R.string.next_catalog_my_list)
            shelf("pending", R.string.next_catalog_pending)
            shelf("resume", R.string.next_catalog_continue)
        } else if (discover) {
            val filter = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL }
            for ((type, text) in listOf(null to R.string.next_browse_all, TrackingKind.MOVIE to R.string.movies, TrackingKind.SHOW to R.string.tv_series, TrackingKind.ANIME to R.string.anime)) {
                val b = button(text) { kindFilter = type; render(state) }
                filterButtons[type] = b; filter.addView(b)
            }
            body.addView(filter)
        } else {
            buildHero()
            if (cinematic) shelf("resume", R.string.next_catalog_continue)
            shelf("mine", R.string.next_catalog_my_list)
            shelf("pending", R.string.next_catalog_pending)
            if (!cinematic) shelf("resume", R.string.next_catalog_continue)
            shelf("recommended", R.string.next_catalog_recommended)
        }
        if (!libraryMode && !embeddedPersonal && discover) {
            shelf("trending", R.string.next_catalog_trending)
            shelf("popular", R.string.next_catalog_popular)
            shelf("upcoming", R.string.next_catalog_upcoming)
            shelf("anticipated", R.string.next_catalog_anticipated)
        } else if (!libraryMode && !embeddedPersonal) {
            shelf("upcoming", R.string.next_catalog_upcoming)
            shelf("popular", R.string.next_catalog_popular)
        }
        if (cinematic) {
            // Catalog source and manual refresh remain available without duplicating the Home header.
            body.addView(top, LinearLayout.LayoutParams(-1,-2).apply { marginStart=contentInset; marginEnd=contentInset; topMargin=dp(16) })
        }
    }
    /** Prefer the actual video catalog over the management actions when entering from the Home strip. */
    fun requestEntryFocus(): Boolean {
        if (heroItems.isNotEmpty() && HomeContentFocus.request(if (cinematic && heroPrimary.isVisible) heroPrimary else heroOpen)) return true
        if (rows.values.any { HomeContentFocus.requestFirst(it.recycler) }) return true
        return HomeContentFocus.requestFirst(this)
    }
    /** Used only by the source-header vertical traversal. Hidden shelves and empty adapters are skipped. */
    internal fun requestNextSourceShelf(focused: View?): Boolean {
        if (!embeddedPersonal || !isShown) return false
        val shelves = rows.values.toList()
        val current = if (focused == null) -1 else shelves.indexOfFirst { HomeContentFocus.contains(it.recycler,focused) }
        return shelves.drop(current+1).any { it.recycler.isShown && it.adapter.itemCount > 0 && HomeContentFocus.requestFirstAttached(it.recycler) }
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
        if (wideTv) NextTvStyle.applyPill(this)
        layoutParams = LinearLayout.LayoutParams(-2, -2).apply { marginEnd = dp(6); topMargin = dp(4); bottomMargin = dp(4) }
        setOnClickListener { action() }
    }
    private fun buildHero() {
        hero.id = R.id.next_hero_container
        hero.background = GradientDrawable().apply { setColor(if (cinematic) bg else surface); cornerRadius = if (cinematic) 0f else dp(12).toFloat() }
        hero.clipToOutline = !cinematic
        hero.setOnClickListener { heroItems.getOrNull(heroIndex)?.let(open) }
        hero.isFocusable = false
        hero.addView(heroImage, FrameLayout.LayoutParams(-1, -1))
        hero.addView(View(context).apply { setBackgroundResource(if (cinematic) R.drawable.next_cinematic_hero_scrim else R.drawable.next_hero_scrim) }, FrameLayout.LayoutParams(-1, -1))
        heroCaption.setPadding(if (cinematic) contentInset else dp(20), dp(16), dp(20), if (cinematic) dp(31) else dp(16))
        if (cinematic) {
            heroCaption.addView(heroBadge, LinearLayout.LayoutParams(-2,-2).apply { bottomMargin=dp(9) })
            heroCaption.addView(heroLogo, LinearLayout.LayoutParams(-1,dp(80)).apply { bottomMargin=dp(6) })
            heroCaption.addView(heroTitle, LinearLayout.LayoutParams(-1,-2).apply { bottomMargin=dp(9) })
            heroCaption.addView(heroMetadata, LinearLayout.LayoutParams(-1,-2).apply { bottomMargin=dp(5) })
            heroCaption.addView(heroDescription, LinearLayout.LayoutParams(-1,-2).apply { bottomMargin=dp(9) })
            styleHeroAction(heroPrimary, R.drawable.ic_baseline_play_arrow_24, primary=true)
            styleHeroAction(heroOpen, R.drawable.ic_outline_info_24)
            styleHeroAction(heroSave, R.drawable.ic_baseline_add_24)
            styleHeroAction(heroPrev); styleHeroAction(heroNext)
            heroControls.addView(heroPrimary)
        } else {
            heroCaption.addView(heroTitle); heroCaption.addView(heroDescription)
        }
        heroControls.addView(heroOpen); heroControls.addView(heroSave); heroControls.addView(heroPrev); heroControls.addView(heroNext)
        heroCaption.addView(heroControls)
        if (cinematic) heroCaption.addView(heroDots, LinearLayout.LayoutParams(-2,dp(18)).apply { topMargin=dp(6) })
        hero.addView(heroCaption, FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM or Gravity.START))
        heroEmpty.gravity = Gravity.CENTER
        heroEmpty.setPadding(dp(16), dp(16), dp(16), dp(16))
        hero.addView(heroEmpty, FrameLayout.LayoutParams(-1, -1))
        body.addView(hero, LinearLayout.LayoutParams(-1, dp(if (tv) 310 else 300)).apply { topMargin = dp(12); bottomMargin = dp(8) })
        if (cinematic) (hero.layoutParams as LinearLayout.LayoutParams).apply { topMargin = 0; bottomMargin = 0; hero.layoutParams = this }
    }
    private fun styleHeroAction(view: TextView, icon: Int? = null, primary: Boolean = false) = NextTvStyle.applyHeroAction(view,icon,primary)
    private fun setHeroIcon(view: TextView, res: Int?, primary: Boolean = false) = NextTvStyle.setHeroIcon(view,res,primary)
    override fun onSizeChanged(w: Int,h: Int,oldw: Int,oldh: Int) {
        super.onSizeChanged(w,h,oldw,oldh)
        resizeCinematicHero(w,h)
    }
    private fun resizeCinematicHero(w: Int,h: Int) {
        if (!cinematic || w <= 0 || h <= 0) return
        // Keep the first shelf visible at the bottom of a 16:9 screen, like a streaming service.
        val height = NextTvStyle.heroHeight(h,resources.displayMetrics.density)
        if (hero.layoutParams.height != height) hero.layoutParams = hero.layoutParams.apply { this.height = height }
        val inset = captionHeader?.takeIf { it.isShown }?.height ?: 0
        NextTvStyle.fitHeroCaption(heroCaption,heroTitle,heroDescription,heroLogo,w,height,inset)
    }
    override fun computeScrollDeltaToGetChildRectOnScreen(rect: Rect): Int {
        if (!cinematic) return super.computeScrollDeltaToGetChildRectOnScreen(rect)
        val header = rootView.findViewById<View>(R.id.next_top_bar)
        val adjusted = Rect(rect)
        if (header?.isShown == true) adjusted.top -= header.height
        return super.computeScrollDeltaToGetChildRectOnScreen(adjusted)
    }
    private fun playHero(item: CatalogEntry) {
        if (DataStoreHelper.currentAccount != state.profile) return
        val resume = state.heroResume[item]
        when {
            resume?.cloud != null -> openCloudResume(resume.cloud)
            resume?.local != null -> openLocal(resume.local,true)
            else -> playFeatured(item)
        }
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
        heroCaption.isVisible = item != null
        heroControls.isVisible = item != null
        if (!cinematic) heroTitle.isVisible = item != null
        heroDescription.isVisible = !item?.overview.isNullOrBlank()
        if (item == null) {
            heroLocalization.clear()
            heroDetailsJob?.cancel(); heroDetailsJob = null; heroDetailKey = null; heroPresentation = null
            updateHeroLogo(null)
            if (heroImageUrl != null) {
                heroImageUrl = null
                heroImage.loadImage(null as String?)
                heroImage.setImageDrawable(null)
            }
            heroEmpty.text = context.getString(messageFor(CatalogSection.TRENDING))
            return
        }
        val url = item.backdropUrl ?: item.media.posterUrl
        if (heroImageUrl != url) {
            heroImageUrl = url
            heroImage.loadImage(url)
            if (url == null) heroImage.setImageDrawable(null)
        }
        if (cinematic) {
            val key = Triple(state.profile,item.media,resources.configuration.locales[0].toLanguageTag())
            if (heroDetailKey != key) {
                heroDetailsJob?.cancel(); heroDetailsJob = null; heroPresentation = null
                heroDetailKey = key; updateHeroLogo(null)
            }
            if (heroPresentation == null && heroDetailsJob?.isActive != true && isAttachedToWindow && isShown) {
                heroDetailsJob = findViewTreeLifecycleOwner()?.lifecycleScope?.launch {
                    val data = CatalogHeroPresentation.load(key.first,key.second,key.third)
                    if (heroDetailKey == key && DataStoreHelper.currentAccount == key.first && isAttachedToWindow) {
                        heroPresentation = data ?: CatalogHeroPresentation.Data(null,com.lagradost.cloudstream3.tracking.CatalogTranslation(null,null))
                        applyHeroPresentation(item)
                    }
                }
            }
            applyHeroPresentation(item)
        } else {
            if (heroTitle.text.toString() != item.media.title) heroTitle.text = item.media.title
            if (heroDescription.text.toString() != item.overview.orEmpty()) heroDescription.text = item.overview
            heroLocalization.bind(state.profile, item.media) { translation ->
                heroTitle.text = translation.title ?: item.media.title
                heroDescription.text = translation.overview ?: item.overview
                heroDescription.isVisible = !heroDescription.text.isNullOrBlank()
            }
        }
        val action = heroActionOverride?.takeIf { it.first == item }?.second ?: state.heroActions[item] ?: CatalogActionState(false, false)
        val actionText = context.getString(action.label(item))
        if (cinematic) {
            val future = item.releaseAtMs?.let { it > System.currentTimeMillis() } == true
            heroPrimary.isVisible = !future
            val resume = state.heroResume[item]
            val episode = (resume?.local as? DataStoreHelper.ResumeWatchingResult)?.episode?.takeIf { it > 0 }
            val primaryText = when {
                episode != null -> context.getString(R.string.next_hero_resume_episode,episode)
                resume != null -> context.getString(R.string.next_hero_resume)
                else -> context.getString(R.string.next_catalog_play)
            }
            if (heroPrimary.text.toString() != primaryText) heroPrimary.text = primaryText
            heroPrimary.maxWidth = dp(195)
            heroPrimary.ellipsize = TextUtils.TruncateAt.END
            val icon = if (action.saved || action.reminder) R.drawable.ic_baseline_check_24 else R.drawable.ic_baseline_add_24
            if (heroSave.contentDescription != actionText) { heroSave.contentDescription = actionText; setHeroIcon(heroSave,icon) }
            updateHeroDots()
        } else if (heroSave.text.toString() != actionText) heroSave.text = actionText
        heroPrev.isVisible = heroItems.size > 1; heroNext.isVisible = heroItems.size > 1
    }
    private fun applyHeroPresentation(item: CatalogEntry) {
        val data = heroPresentation
        val title = data?.text?.title ?: item.media.title
        val description = data?.text?.overview ?: item.overview
        if (heroTitle.text.toString() != title) heroTitle.text = title
        if (heroDescription.text.toString() != description.orEmpty()) heroDescription.text = description
        heroDescription.isVisible = !description.isNullOrBlank()
        val meta = listOfNotNull(data?.info?.rating?.takeIf { it in 0.1..10.0 }?.let { "★ " + String.format(resources.configuration.locales[0],"%.1f",it) },
            item.media.year?.toString(),context.getString(when(item.media.kind) { TrackingKind.MOVIE -> R.string.movies; TrackingKind.ANIME -> R.string.anime; else -> R.string.tv_series }),
            data?.info?.runtimeMinutes?.takeIf { it > 0 }?.let { context.getString(R.string.next_catalog_runtime,it) }).joinToString("  ·  ")
        if (heroMetadata.text.toString() != meta) heroMetadata.text = meta
        heroLogo.contentDescription = title
        // A provider logo has no language tag. Prefer the localized text if the title differs.
        updateHeroLogo(data?.info?.logoUrl?.takeIf { it.startsWith("https://") && title.equals(item.media.title,true) })
    }
    private fun updateHeroLogo(url: String?) {
        if (!cinematic) return
        if (heroLogoUrl == url) { heroTitle.isVisible = !heroLogo.isVisible; return }
        heroLogoUrl = url
        heroLogo.loadImage(null as String?)
        heroLogo.setImageDrawable(null)
        heroLogo.isVisible = false; heroTitle.isVisible = true
        if (url != null) heroLogo.loadImage(url) {
            size(dp(420),dp(80))
            listener(onSuccess={ _,_ -> if (heroLogoUrl == url) { heroLogo.isVisible=true; heroTitle.isVisible=false } },
                onError={ _,_ -> if (heroLogoUrl == url) { heroLogo.isVisible=false; heroTitle.isVisible=true } })
        }
    }
    private fun updateHeroDots() {
        if (dotCount == heroItems.size && dotIndex == heroIndex) return
        if (dotCount != heroItems.size) {
            dotCount = heroItems.size
            heroDots.removeAllViews(); dotViews.clear()
            repeat(dotCount) { dotViews.add(View(context).also { heroDots.addView(it,LinearLayout.LayoutParams(dp(6),dp(5)).apply { marginEnd=dp(5) }) }) }
        }
        dotIndex = heroIndex
        dotViews.forEachIndexed { index, dot ->
            dot.layoutParams = dot.layoutParams.apply { width=dp(if (index==heroIndex) 18 else 6) }
            dot.background = GradientDrawable().apply { setColor(if (index==heroIndex) Color.WHITE else 0x66ffffff); cornerRadius=dp(4).toFloat() }
        }
        heroDots.isVisible = dotCount > 1
    }
    private inner class Shelf(title: Int, private val upcoming: Boolean, private val hideWhenEmpty: Boolean, private val grid: Boolean = false, private val resumeShelf: Boolean = false) {
        private var lastSubmitted: List<CatalogCard>? = null
        private var lastMessage: Int? = null
        val heading = label(if (cinematic) 19f else 21f, fg, true).apply { setText(title); setPadding(if (cinematic) contentInset else 0, dp(18), if (cinematic) contentInset else 0, dp(10)) }
        val empty = label(14f, sub).apply { setPadding(if (cinematic) contentInset else 0, dp(6), if (cinematic) contentInset else 0, dp(12)) }
        val adapter = CardAdapter(upcoming, grid, resumeShelf)
        val recycler = RecyclerView(context).apply {
            layoutManager = if (grid) GridLayoutManager(context, 1) else LinearLayoutManager(context, LinearLayoutManager.HORIZONTAL, false)
            if (grid) {
                isNestedScrollingEnabled = false
                addOnLayoutChangeListener { _, left, _, right, _, _, _, _, _ ->
                    val lm = layoutManager as GridLayoutManager
                    val count = ((right-left)/dp(if (tv) 138 else 125)).coerceAtLeast(1)
                    if (lm.spanCount != count) lm.spanCount = count
                }
            }
            adapter = this@Shelf.adapter
            isHorizontalScrollBarEnabled = false
            clipToPadding = false
            clipChildren = false
            if (cinematic) setPadding(contentInset-dp(3),0,contentInset-dp(3),0)
            descendantFocusability = ViewGroup.FOCUS_AFTER_DESCENDANTS
            itemAnimator = null
            setHasFixedSize(!grid)
            if (!grid && !resumeShelf) setRecycledViewPool(posterPool)
        }
        init {
            if (hideWhenEmpty) { heading.isVisible = false; empty.isVisible = false; recycler.isVisible = false }
            body.addView(heading); body.addView(empty)
            body.addView(recycler, LinearLayout.LayoutParams(-1, if (grid) -2 else dp(if (resumeShelf) { if (tv) 205 else 187 } else if (tv) 220 else 210)))
        }
        fun bind(items: List<CatalogCard>, message: Int) {
            if (lastSubmitted == items && lastMessage == message) return
            val populated = items.isNotEmpty()
            val recoverFocus = tv && hideWhenEmpty && !populated && recycler.hasFocus()
            heading.isVisible = !grid && (populated || !hideWhenEmpty)
            recycler.isVisible = populated
            empty.isVisible = !populated && !hideWhenEmpty
            if (lastMessage != message) { lastMessage = message; empty.setText(message) }
            if (lastSubmitted != items) {
                lastSubmitted = items
                adapter.submitList(items)
            }
            // Removing the final focused card must not strand TV focus on a now-hidden shelf.
            if (recoverFocus) body.doOnNextLayout {
                if (isShown && hasWindowFocus() && (findFocus() == null || findFocus() === this@CatalogPage)) requestEntryFocus()
            }
        }
    }
    private fun shelf(key: String, title: Int) {
        rows[key] = Shelf(title, key == "upcoming", key in setOf("mine", "resume", "pending", "recommended"), resumeShelf = key == "resume")
    }
    private fun messageFor(section: CatalogSection): Int = when {
        section in state.loading -> R.string.next_tracking_loading
        section in state.failures -> R.string.next_catalog_unavailable
        !state.connected -> R.string.next_catalog_connect
        else -> R.string.next_catalog_no_titles
    }
    fun render(newState: CatalogState) {
        if (state !== newState) heroActionOverride = null
        if (state.profile != newState.profile) sectionCards.clear()
        state = newState
        val source = state.providerName?.let { context.getString(R.string.next_catalog_data_from, it) } ?: context.getString(R.string.next_catalog_local_only)
        if (sourceLabel.text.toString() != source) sourceLabel.text = source
        filterButtons.forEach { (kind, view) -> view.isSelected = kindFilter == kind; view.alpha = if (wideTv || kindFilter == kind) 1f else .7f }
        fun entries(section: CatalogSection): List<CatalogCard> {
            val items = state.sections[section].orEmpty()
            sectionCards[section]?.takeIf { it.entries === items && it.filter == kindFilter }?.let { return it.cards }
            val cards = items.asSequence().filter { kindFilter == null || it.media.kind == kindFilter }.map { CatalogCard(it) }.toList()
            sectionCards[section] = SectionCards(items, kindFilter, cards)
            return cards
        }
        val personal = if (discover) null else state.projection ?: PersonalLibrary(state)
        if (libraryMode) {
            requireNotNull(personal)
            val tabs = mapOf("watching" to personal.watching, "completed" to personal.completed, "favorites" to personal.favorites,
                "mine" to personal.mine, "onhold" to personal.onHold, "dropped" to personal.dropped, "history" to personal.history, "pending" to personal.pending)
            val items = if (libraryTab == "all") personal.all else tabs[libraryTab].orEmpty()
            libraryButtons.forEach { (key, button) ->
                button.isSelected = key == libraryTab; button.alpha = if (key == libraryTab) 1f else .65f
            }
            rows["library"]?.bind(items.take(libraryLimit), R.string.next_library_empty)
            libraryMore?.isVisible = items.size > libraryLimit
            return
        }
        if (!discover) {
            requireNotNull(personal)
            if (!embeddedPersonal) {
                val nextHero = state.sections[CatalogSection.TRENDING].orEmpty().take(10)
                val oldKey = heroItems.getOrNull(heroIndex)?.media?.let(CatalogIdentity::key)
                if (heroProfile != state.profile || heroItems != nextHero) {
                    heroProfile = state.profile; heroItems = nextHero
                    heroIndex = nextHero.indexOfFirst { CatalogIdentity.key(it.media) == oldKey }.coerceAtLeast(0)
                }
                renderHero()
            }
            rows["mine"]?.bind(personal.mine, R.string.next_catalog_list_empty)
            rows["pending"]?.bind(personal.pending, R.string.next_catalog_no_titles)
            rows["resume"]?.bind(personal.resume, R.string.next_catalog_resume_empty)
            rows["recommended"]?.bind(entries(CatalogSection.RECOMMENDED), messageFor(CatalogSection.RECOMMENDED))
            if (embeddedPersonal) {
                isVisible = personal.mine.isNotEmpty() || personal.pending.isNotEmpty() || personal.resume.isNotEmpty()
                return
            }
        }
        rows["trending"]?.bind(entries(CatalogSection.TRENDING), messageFor(CatalogSection.TRENDING))
        rows["upcoming"]?.bind(entries(CatalogSection.UPCOMING), messageFor(CatalogSection.UPCOMING))
        rows["popular"]?.bind(entries(CatalogSection.POPULAR), messageFor(CatalogSection.POPULAR))
        rows["anticipated"]?.bind(entries(CatalogSection.ANTICIPATED), messageFor(CatalogSection.ANTICIPATED))
    }
    private fun performCatalogAction(profile: String, entry: CatalogEntry) {
        if (profile != DataStoreHelper.currentAccount || actionJob?.isActive == true) return
        val owner = findViewTreeLifecycleOwner() ?: return
        val app = context.applicationContext
        actionJob = owner.lifecycleScope.launch {
            val (action, notice) = try {
                withContext(Dispatchers.IO) {
                    if (DataStoreHelper.currentAccount != profile) return@withContext null to null
                    val notice = if (entry.releaseAtMs?.let { it > System.currentTimeMillis() } == true) {
                        when (ReleaseReminder.toggle(app, profile, entry)) {
                            true -> R.string.next_catalog_reminder_set
                            false -> R.string.next_catalog_reminder_cancelled
                            null -> R.string.next_catalog_reminder_unavailable
                        }
                    } else { CatalogStore.toggle(profile, entry.media); null }
                    CatalogActionState.read(profile, listOf(entry))[entry] to notice
                }
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) { null to R.string.next_tracking_error }
            if (DataStoreHelper.currentAccount != profile || !isAttachedToWindow) return@launch
            if (action != null && state.profile == profile) {
                heroActionOverride = entry to action
                if (heroItems.getOrNull(heroIndex) == entry) renderHero()
            }
            notice?.let { Toast.makeText(context, it, Toast.LENGTH_SHORT).show() }
            changed()
        }
    }
    private fun options(entry: CatalogEntry, upcoming: Boolean) {
        val profile = DataStoreHelper.currentAccount
        val owner = findViewTreeLifecycleOwner() ?: return
        optionsJob?.cancel()
        optionsJob = owner.lifecycleScope.launch {
            val action = try {
                withContext(Dispatchers.IO) { CatalogActionState.read(profile, listOf(entry))[entry] }
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) { null } ?: return@launch
            if (DataStoreHelper.currentAccount != profile || !isAttachedToWindow || !isShown) return@launch
            val actions = arrayOf(context.getString(R.string.next_catalog_details), context.getString(action.label(entry)))
            AlertDialog.Builder(context).setTitle(entry.media.title + (entry.releaseLabel?.let { " · $it" } ?: ""))
                .setItems(actions) { _, which ->
                    if (DataStoreHelper.currentAccount != profile) return@setItems
                    if (which == 0) open(entry) else performCatalogAction(profile, entry)
                }.setNegativeButton(android.R.string.cancel, null).show()
        }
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
                val media = TrackingJournal.media(profile,card.parentId) ?: CatalogIdentity.from(card)
                if (media != null) {
                    val cloud = com.lagradost.cloudstream3.tracking.PlaybackSync.snapshot(profile).firstOrNull { point ->
                        com.lagradost.cloudstream3.tracking.PlaybackMatch.sameMedia(point.media,media) && (media.kind == TrackingKind.MOVIE || (point.season == card.season && point.episode == card.episode))
                    }
                    if (cloud != null) com.lagradost.cloudstream3.tracking.PlaybackSync.dismiss(profile,cloud)
                }
                DataStoreHelper.removeLastWatched(card.parentId)
                changed()
                true
            }
            show()
        }
    }
    private inner class CardAdapter(private val upcoming: Boolean, private val grid: Boolean = false, private val resumeShelf: Boolean = false) : ListAdapter<CatalogCard, CardHolder>(object : DiffUtil.ItemCallback<CatalogCard>() {
        override fun areItemsTheSame(a: CatalogCard, b: CatalogCard) = a.key == b.key
        override fun areContentsTheSame(a: CatalogCard, b: CatalogCard) = a == b
    }) {
        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): CardHolder {
            val root = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL; isFocusable = true; isClickable = true
                setPadding(dp(3), dp(3), dp(3), dp(3))
                val width = if (grid) -1 else if (resumeShelf) dp(if (tv) 232 else 200) else dp(if (tv) 127 else 116)
                layoutParams = RecyclerView.LayoutParams(width, if (grid) dp(if (tv) 242 else 234) else -1).apply { marginEnd = dp(if (cinematic && resumeShelf) 24 else 7) }
                foreground = androidx.appcompat.content.res.AppCompatResources.getDrawable(context, R.drawable.outline_drawable_less)
            }
            val image = ImageView(context).apply {
                scaleType = ImageView.ScaleType.CENTER_CROP
                background = GradientDrawable().apply { setColor(surface); cornerRadius = dp(8).toFloat() }
                clipToOutline = true
            }
            root.addView(image, LinearLayout.LayoutParams(-1, dp(if (resumeShelf) { if (tv) 127 else 109 } else if (tv) 158 else 150)))
            // High-contrast progress directly underneath the thumbnail, not below the small print.
            val progress = ProgressBar(context, null, android.R.attr.progressBarStyleHorizontal).apply {
                max = 100; isIndeterminate = false
                fun track(color: Int) = GradientDrawable().apply { setColor(color); cornerRadius = dp(2).toFloat() }
                progressDrawable = LayerDrawable(arrayOf(track(0xff565656.toInt()), ClipDrawable(track(0xffe50914.toInt()),Gravity.LEFT,ClipDrawable.HORIZONTAL))).apply {
                    setId(0,android.R.id.background); setId(1,android.R.id.progress)
                }
                progressTintList = ColorStateList.valueOf(0xffe50914.toInt())
                progressBackgroundTintList = ColorStateList.valueOf(0xff565656.toInt())
                minimumHeight = 0
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                isVisible = false
            }
            root.addView(progress, LinearLayout.LayoutParams(-1, dp(5)).apply { topMargin = dp(3) })
            val title = label(13f, fg, true).apply { maxLines = 2; minLines = if (resumeShelf) 1 else 2; ellipsize = TextUtils.TruncateAt.END; setPadding(0, dp(3), 0, 0) }
            root.addView(title)
            val info = label(11f, sub).apply { maxLines = 1; ellipsize = TextUtils.TruncateAt.END }
            root.addView(info)
            val remaining = label(11f, sub).apply { maxLines = 1; ellipsize = TextUtils.TruncateAt.END; isVisible = false }
            root.addView(remaining)
            return CardHolder(root, image, title, info, progress, remaining)
        }
        private fun bindArtwork(holder: CardHolder, card: CatalogCard) {
            val images = if (card.resume) {
                // On the mixed Library grid prefer portrait art to preserve the grid's poster format.
                if (resumeShelf) card.resumeImages else card.resumeImages.sortedBy { it.landscape }
            } else ResumeArtwork.candidates(card.posterImages + listOf(ResumeArtwork.image(card.entry?.media?.posterUrl,false),
                ResumeArtwork.image(card.local?.posterUrl,false,card.local?.posterHeaders),ResumeArtwork.image(card.entry?.backdropUrl,true)))
            val signature = Triple(card.key,images,card.poster)
            if (holder.artworkSignature == signature) return
            holder.artworkSignature = signature
            val epoch = ++holder.artworkEpoch
            holder.image.loadImage(null as String?)
            holder.image.setImageDrawable(null)
            fun next(index: Int) {
                if (holder.artworkEpoch != epoch) return
                val image = images.getOrNull(index) ?: return
                holder.image.scaleType = if (resumeShelf != image.landscape) ImageView.ScaleType.FIT_CENTER else ImageView.ScaleType.CENTER_CROP
                holder.image.loadImage(image.url,image.headers) {
                    listener(onError = { _, _ -> holder.image.post { next(index+1) } })
                }
            }
            if (images.isEmpty() && !card.resume) {
                // Preserve upstream handling of non-HTTP custom image formats for normal cards.
                holder.image.scaleType = ImageView.ScaleType.CENTER_CROP
                holder.image.loadImage(card.poster,card.local?.posterHeaders)
            } else next(0)
        }
        override fun onBindViewHolder(holder: CardHolder, position: Int) {
            val card = getItem(position)
            bindArtwork(holder,card)
            holder.title.text = card.title
            val resume = (card.local as? DataStoreHelper.ResumeWatchingResult)?.takeIf { card.resume }
            val cloud = card.cloud
            val coordinates = (cloud?.episode ?: resume?.episode)?.takeIf { it > 0 }?.let { number ->
                (cloud?.season ?: resume?.season)?.let { season -> context.getString(R.string.next_resume_coordinates,season,number) } ?: context.getString(R.string.next_catalog_episode_number,number)
            }
            holder.info.text = coordinates ?: card.entry?.releaseLabel ?: card.entry?.media?.year?.toString() ?: card.local?.apiName.orEmpty()
            val cloudDuration = cloud?.durationMs
            val progress = if (cloud != null && cloudDuration != null) ResumeProgress.from((cloudDuration*cloud.percent/100).toLong(),cloudDuration) else ResumeProgress.from(resume?.watchPos?.position,resume?.watchPos?.duration)
            holder.progress.isVisible = resume != null || cloud != null
            holder.progress.progress = progress?.percent ?: cloud?.percent?.toInt() ?: 0
            holder.remaining.isVisible = holder.progress.isVisible
            holder.remaining.text = when {
                cloud != null && cloud.percent == 0.0 -> context.getString(R.string.next_resume_not_started)
                cloud != null && cloudDuration == null -> context.getString(R.string.next_cloud_percent,cloud.percent.toInt())
                cloud != null && progress != null -> context.getString(R.string.next_cloud_remaining,progress.percent,progress.remainingMinutes)
                progress?.percent == 0 -> context.getString(R.string.next_resume_not_started)
                progress != null -> context.getString(R.string.next_resume_progress,progress.percent,progress.remainingMinutes)
                resume?.watchPos == null -> context.getString(R.string.next_resume_not_started)
                else -> context.getString(R.string.next_resume_unknown)
            }
            holder.itemView.contentDescription = listOf(card.title,holder.info.text.toString(),holder.remaining.text.toString().takeIf { holder.remaining.isVisible }).filterNotNull().joinToString(" · ")
            holder.localization.bind(state.profile, card.entry?.media ?: card.cloud?.media) { translation ->
                val title = translation.title ?: card.title
                holder.title.text = title
                holder.itemView.contentDescription = listOf(title, holder.info.text.toString(), holder.remaining.text.toString().takeIf { holder.remaining.isVisible }).filterNotNull().joinToString(" · ")
            }
            holder.itemView.setOnClickListener {
                if (cloud != null) openCloudResume(cloud) else card.local?.let { openLocal(it, card.resume) } ?: card.entry?.let(open)
            }
            holder.itemView.setOnLongClickListener {
                if (cloud != null) {
                    AlertDialog.Builder(context).setTitle(card.title).setItems(arrayOf(context.getString(if (cloud.remoteId == null && cloud.percent == 0.0) R.string.next_resume_remove else R.string.next_cloud_remove))) { _, _ ->
                        if (DataStoreHelper.currentAccount == state.profile) {
                            com.lagradost.cloudstream3.tracking.PlaybackSync.dismiss(state.profile,cloud)
                            changed()
                        }
                    }.setNegativeButton(android.R.string.cancel,null).show(); true
                } else if (resume != null) { resumeOptions(holder.itemView, resume); true }
                else (card.entry ?: card.media(state.profile)?.let { CatalogEntry(it, null, null, null, null) })?.let { options(it, upcoming); true } ?: false
            }
        }
        override fun onViewRecycled(holder: CardHolder) {
            holder.localization.clear()
            holder.artworkEpoch++
            holder.artworkSignature = null
            holder.image.loadImage(null as String?)
            holder.image.setImageDrawable(null)
            holder.progress.progress = 0; holder.progress.isVisible = false
            holder.remaining.isVisible = false
            super.onViewRecycled(holder)
        }
    }
    private class CardHolder(root: View, val image: ImageView, val title: TextView, val info: TextView, val progress: ProgressBar, val remaining: TextView) : RecyclerView.ViewHolder(root) {
        val localization = CatalogTextBinding(root)
        var artworkEpoch = 0L
        var artworkSignature: Triple<String,List<ResumeImage>,String?>? = null
    }
}
