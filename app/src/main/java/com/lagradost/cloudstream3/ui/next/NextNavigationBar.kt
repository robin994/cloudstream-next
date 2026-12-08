package com.lagradost.cloudstream3.ui.next

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.StateListDrawable
import android.text.TextUtils
import android.util.AttributeSet
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.TextClock
import androidx.core.view.isVisible
import androidx.recyclerview.widget.RecyclerView
import androidx.appcompat.content.res.AppCompatResources
import android.widget.PopupMenu
import android.widget.PopupWindow
import android.graphics.drawable.ColorDrawable
import androidx.core.graphics.drawable.DrawableCompat
import com.lagradost.cloudstream3.TvType
import com.lagradost.cloudstream3.R
import android.widget.ImageView
import android.widget.FrameLayout
import android.view.ViewOutlineProvider
import android.graphics.Outline
import com.lagradost.cloudstream3.utils.DataStoreHelper
import com.lagradost.cloudstream3.utils.ImageLoader.loadImage
import com.lagradost.cloudstream3.ui.catalog.CatalogPage
import com.lagradost.cloudstream3.ui.settings.Globals.TV
import com.lagradost.cloudstream3.ui.settings.Globals.EMULATOR
import com.lagradost.cloudstream3.ui.settings.Globals.isLayout
import com.lagradost.cloudstream3.utils.UIHelper.getResourceColor

/** Shared top navigation. The TV personal Home can place its artwork underneath the header. */
class NextNavigationBar @JvmOverloads constructor(context: Context, attrs: AttributeSet? = null) : LinearLayout(context, attrs) {
    companion object {
        val navigation = listOf(
            Triple(R.id.next_nav_search, R.id.navigation_search, R.string.title_search),
            Triple(R.id.next_nav_home, R.id.navigation_home, R.string.title_home),
            Triple(R.id.next_nav_discover, R.id.navigation_discover, R.string.next_catalog_discover),
            Triple(R.id.next_nav_tv, R.id.navigation_live_tv, R.string.next_tv),
            Triple(R.id.next_nav_library, R.id.navigation_library, R.string.library),
            Triple(R.id.next_nav_settings, R.id.navigation_settings, R.string.title_settings)
        )
        fun tabId(destination: Int): Int = navigation.firstOrNull { it.second == destination }?.first ?: R.id.next_nav_home
    }
    private val categories = listOf(
        Triple(R.id.next_filter_all, BrowseCategory.ALL, R.string.next_browse_all),
        Triple(R.id.next_filter_movies, BrowseCategory.MOVIES, R.string.movies),
        Triple(R.id.next_filter_series, BrowseCategory.SERIES, R.string.tv_series),
        Triple(R.id.next_filter_anime, BrowseCategory.ANIME, R.string.anime),
        Triple(R.id.next_filter_live, BrowseCategory.LIVE, R.string.next_live),
        Triple(R.id.next_filter_cartoons, BrowseCategory.CARTOONS, R.string.cartoons),
        Triple(R.id.next_filter_documentaries, BrowseCategory.DOCUMENTARIES, R.string.documentaries),
        Triple(R.id.next_filter_other, BrowseCategory.OTHER, R.string.others)
    )
    private val audio = listOf(
        Triple(R.id.next_audio_all, AnimeAudio.ALL, R.string.next_audio_all),
        Triple(R.id.next_audio_dub, AnimeAudio.DUB, R.string.next_audio_dub),
        Triple(R.id.next_audio_sub, AnimeAudio.SUB, R.string.next_audio_sub)
    )
    var onNavigate: (Int) -> Unit = {}
    var onSource: () -> Unit = {}
    var onActions: (View) -> Unit = {}
    var onProfile: () -> Unit = {}
    var onFilter: (BrowseFilter) -> Unit = {}
    var onRecommendations: () -> Unit = {}
    var onBrowseSources: () -> Unit = {}
    var onImmersiveChanged: (Boolean) -> Unit = {}
    var immersiveHome = false
        private set
    private val tvLayout = isLayout(TV or EMULATOR)
    private var cinematicChrome = false
    private var quickSettings: PopupWindow? = null
    internal val quickSettingsView: View? get() = quickSettings?.takeIf { it.isShowing }?.contentView
    private var personalHome = false
    private var trackingAvailable = false
    private var discoverAvailable = false
    private val sourceRowsFocus = HomeContentFocus.SourceRows()
    fun cancelPendingSourceFocus() = sourceRowsFocus.cancel()
    private var selected = R.id.navigation_home
    private var liveTvAvailable = false
    private var filter = BrowseFilter()
    private var sourceName: String? = null
    private var sourceTypes: Set<TvType> = emptySet()
    private var homeEmpty = false
    private val top = row()
    private val nav = row()
    private val controls = row()
    private val navSlot = FrameLayout(context)
    private val categoryRow = row()
    private val audioRow = row()
    private val categoryScroll = scroller(categoryRow)
    private val source = pill(R.id.next_source, R.string.next_select_source) { onSource() }
    private val actions = pill(R.id.next_source_actions, R.string.next_source_actions) { onActions(it) }
    private val avatar = ImageView(context).apply {
        scaleType = ImageView.ScaleType.CENTER_CROP
        outlineProvider = object : ViewOutlineProvider() { override fun getOutline(view: View, outline: Outline) { outline.setOval(0,0,view.width,view.height) } }
        clipToOutline = true
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
    }
    private val profileName = TextView(context).apply {
        textSize = 12f; maxLines = 1; ellipsize = TextUtils.TruncateAt.END
        typeface = Typeface.create("sans-serif-medium",Typeface.NORMAL)
        isDuplicateParentStateEnabled = true
        setTextColor(ColorStateList(arrayOf(intArrayOf(android.R.attr.state_focused),intArrayOf()),intArrayOf(0xff10141b.toInt(),Color.WHITE)))
        isVisible = false
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
    }
    private val profile = FrameLayout(context).apply {
        id = R.id.next_profile; isFocusable = true; isClickable = true
        tag = context.getString(R.string.tv_no_focus_tag)
        layoutParams = LayoutParams(dp(46),dp(46)).apply { marginEnd = dp(3) }
        addView(avatar, FrameLayout.LayoutParams(dp(36),dp(36),Gravity.CENTER))
        addView(profileName, FrameLayout.LayoutParams(-1,-2,Gravity.CENTER_VERTICAL).apply { marginStart=dp(42); marginEnd=dp(8) })
        background = StateListDrawable().apply {
            addState(intArrayOf(android.R.attr.state_focused), shape(Color.WHITE))
            addState(intArrayOf(), shape(Color.TRANSPARENT))
        }
        setOnClickListener { onProfile() }
    }
    private val clock = TextClock(context).apply {
        textSize = 12f
        setTextColor(0xffc7c9ce.toInt())
        gravity = Gravity.CENTER_VERTICAL
        setPadding(dp(7), 0, dp(4), 0)
        minWidth = dp(44)
        gravity = Gravity.CENTER
        isFocusable = false
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
        isVisible = false
    }
    private val recommendations = pill(R.id.next_recommendations, R.string.next_tracking_for_you) { onRecommendations() }
    private val browseSources = pill(R.id.next_browse_sources, R.string.next_catalog_sources) { onBrowseSources() }
    private val categoryDropdown = pill(R.id.next_category_dropdown, R.string.next_categories) { showCategories() }
    private val notice = TextView(context)
    private val brand = TextView(context).apply {
        text = "NEXT"
        textSize = 23f
        typeface = Typeface.create("sans-serif-black", Typeface.BOLD)
        letterSpacing = 0.06f
        setTextColor(context.getResourceColor(R.attr.textColor))
        setPadding(dp(6), 0, dp(12), 0)
        gravity = Gravity.CENTER_VERTICAL
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
    }
    private val tabs = navigation.associate { (id, destination, title) ->
        id to pill(id, title) { anchor ->
            when {
                cinematicChrome && destination == R.id.navigation_settings -> showQuickSettings(anchor)
                cinematicChrome && destination == R.id.navigation_home -> onRecommendations()
                else -> onNavigate(destination)
            }
        }.also { nav.addView(it) }
    }
    private val categoryPills = categories.associate { (id, category, title) ->
        category to pill(id, title) {
            onFilter(BrowseFilter(category, if (category == filter.category) filter.audio else AnimeAudio.ALL))
        }.also { categoryRow.addView(it) }
    }
    private val audioPills = audio.associate { (id, value, title) ->
        value to pill(id, title) { onFilter(filter.copy(audio = value)) }.also { audioRow.addView(it) }
    }
    private val navScroll = scroller(nav)
    private var wide: Boolean? = null

    init {
        orientation = VERTICAL
        clipChildren = false
        clipToPadding = false
        descendantFocusability = FOCUS_AFTER_DESCENDANTS
        setBackgroundColor(context.getResourceColor(R.attr.primaryBlackBackground))
        setPadding(dp(12), dp(4), dp(12), dp(4))
        source.maxWidth = dp(150)
        source.ellipsize = TextUtils.TruncateAt.END
        actions.text = "\u22ef"
        actions.contentDescription = context.getString(R.string.next_source_actions)
        setProfile(DataStoreHelper.getCurrentAccount())
        tabs[R.id.next_nav_search]?.apply {
            text = ""
            contentDescription = context.getString(R.string.title_search)
            val icon = AppCompatResources.getDrawable(context, R.drawable.search_icon)?.mutate()
            icon?.let {
                it.setBounds(0, 0, dp(22), dp(22))
                DrawableCompat.setTintList(it, textColors)
                setCompoundDrawables(it, null, null, null)
            }
        }
        controls.addView(source)
        controls.addView(actions)
        controls.addView(profile)
        categoryRow.addView(categoryDropdown)
        categoryRow.addView(audioRow)
        categoryRow.addView(recommendations, 0)
        categoryRow.addView(browseSources, 1)
        notice.apply {
            text = context.getString(R.string.next_filtered_empty)
            textSize = 13f
            setTextColor(context.getResourceColor(R.attr.grayTextColor))
            setPadding(dp(10), dp(3), dp(10), dp(5))
            isVisible = false
        }
        layoutRows(resources.configuration.screenWidthDp >= 720)
        render()
    }

    private fun dp(value: Int) = (value * resources.displayMetrics.density + 0.5f).toInt()
    private fun row() = LinearLayout(context).apply {
        orientation = HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        clipChildren = false
        clipToPadding = false
        descendantFocusability = FOCUS_AFTER_DESCENDANTS
    }
    private fun scroller(child: LinearLayout) = HorizontalScrollView(context).apply {
        isHorizontalScrollBarEnabled = false
        isFocusable = false
        clipChildren = false
        clipToPadding = false
        descendantFocusability = FOCUS_AFTER_DESCENDANTS
        addView(child, android.widget.FrameLayout.LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT))
    }
    private fun shape(color: Int) = GradientDrawable().apply {
        setColor(color)
        cornerRadius = dp(18).toFloat()
    }
    private fun capsule() = NextTvStyle.capsule(context)
    private fun pill(id: Int, label: Int, click: (View) -> Unit) = TextView(context).apply {
        this.id = id
        setText(label)
        textSize = 14f
        typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        maxLines = 1
        ellipsize = TextUtils.TruncateAt.END
        gravity = Gravity.CENTER
        minHeight = dp(40)
        setPadding(dp(12), dp(8), dp(12), dp(8))
        isFocusable = true
        isClickable = true
        tag = context.getString(R.string.tv_no_focus_tag)
        val fg = context.getResourceColor(R.attr.textColor)
        val bg = context.getResourceColor(R.attr.primaryBlackBackground)
        setTextColor(ColorStateList(arrayOf(intArrayOf(android.R.attr.state_focused), intArrayOf()), intArrayOf(bg, fg)))
        background = StateListDrawable().apply {
            addState(intArrayOf(android.R.attr.state_focused), shape(fg))
            addState(intArrayOf(android.R.attr.state_selected), shape(context.getResourceColor(R.attr.boxItemBackground)))
            addState(intArrayOf(android.R.attr.state_pressed), shape(context.getResourceColor(R.attr.primaryGrayBackground)))
            addState(intArrayOf(), shape(Color.TRANSPARENT))
        }
        layoutParams = LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT).apply { marginEnd = dp(3) }
        setOnClickListener { click(it) }
    }
    private fun layoutRows(isWide: Boolean) {
        if (wide == isWide) return
        wide = isWide
        removeAllViews()
        top.removeAllViews()
        top.addView(brand)
        if (isWide) {
            (navScroll.parent as? ViewGroup)?.removeView(navScroll)
            if (tvLayout) {
                navSlot.addView(navScroll, FrameLayout.LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT, Gravity.CENTER))
                top.addView(navSlot, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
            } else top.addView(navScroll, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
            top.addView(controls)
            addView(top, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        } else {
            (navScroll.parent as? ViewGroup)?.removeView(navScroll)
            top.addView(View(context), LayoutParams(0, 1, 1f))
            top.addView(controls)
            addView(top, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
            addView(navScroll, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        }
        addView(categoryScroll, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        addView(notice, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
    }
    /** Keep the chrome independent of the current destination. Only the backdrop may extend beneath it. */
    private fun updateChrome(value: Boolean) {
        if (cinematicChrome == value) return
        dismissQuickSettings()
        cinematicChrome = value
        // Reparent only when the screen layout changes, never when navigating between TV pages.
        val search = tabs.getValue(R.id.next_nav_search)
        val settings = tabs.getValue(R.id.next_nav_settings)
        val focused = findFocus()
        listOf(search, settings, source, actions, browseSources).forEach { (it.parent as? ViewGroup)?.removeView(it) }
        if (value) {
            controls.addView(search, 0)
            controls.addView(settings, 1)
            nav.addView(browseSources, nav.indexOfChild(tabs.getValue(R.id.next_nav_home)) + 1)
            categoryRow.addView(source, 0)
            categoryRow.addView(actions)
            nav.background = capsule()
            nav.setPadding(dp(5), dp(2), dp(2), dp(2))
            controls.background = capsule()
            controls.setPadding(dp(3), 0, dp(2), 0)
            setBackgroundColor(context.getResourceColor(R.attr.primaryBlackBackground))
            categoryRow.background = capsule()
            categoryRow.setPadding(dp(4), 0, dp(1), 0)
            setPadding(dp(28), dp(9), dp(28), dp(10))
        } else {
            nav.addView(search, 0)
            nav.addView(settings)
            controls.addView(source, 0)
            controls.addView(actions, 1)
            categoryRow.addView(browseSources, categoryRow.indexOfChild(recommendations) + 1)
            nav.background = null; nav.setPadding(0, 0, 0, 0)
            controls.background = null; controls.setPadding(0, 0, 0, 0)
            categoryRow.background = null; categoryRow.setPadding(0, 0, 0, 0)
            setBackgroundColor(context.getResourceColor(R.attr.primaryBlackBackground))
            setPadding(dp(12), dp(4), dp(12), dp(4))
        }
        settings.apply {
            if (value) {
                text = ""
                contentDescription = context.getString(R.string.title_settings)
                val icon = AppCompatResources.getDrawable(context, R.drawable.ic_outline_settings_24)?.mutate()
                icon?.let { it.setBounds(0, 0, dp(22), dp(22)); DrawableCompat.setTintList(it, textColors) }
                setCompoundDrawables(icon, null, null, null)
            } else {
                setText(R.string.title_settings)
                setCompoundDrawables(null, null, null, null)
            }
        }
        if (clock.parent == null) controls.addView(clock)
        clock.isVisible = value && resources.configuration.screenWidthDp >= 960
        val showName = value && resources.configuration.screenWidthDp >= 900
        profileName.isVisible = showName
        profile.layoutParams = profile.layoutParams.apply { width=dp(if (showName) 132 else 46) }
        avatar.layoutParams = FrameLayout.LayoutParams(dp(36),dp(36),if (showName) Gravity.START or Gravity.CENTER_VERTICAL else Gravity.CENTER).apply { if (showName) marginStart=dp(3) }
        val text = context.getResourceColor(R.attr.textColor)
        val focusedText = if (value) 0xff10141b.toInt() else context.getResourceColor(R.attr.primaryBlackBackground)
        brand.setTextColor(text)
        (tabs.values + listOf(recommendations,browseSources,source,actions,categoryDropdown) + categoryPills.values + audioPills.values).forEach { pill ->
            if (value) {
                NextTvStyle.applyPill(pill, grouped = true)
                return@forEach
            }
            pill.setTextColor(ColorStateList(arrayOf(intArrayOf(android.R.attr.state_focused),intArrayOf()),intArrayOf(focusedText,text)))
            pill.background = StateListDrawable().apply {
                addState(intArrayOf(android.R.attr.state_focused),shape(text))
                addState(intArrayOf(android.R.attr.state_selected),shape(context.getResourceColor(R.attr.boxItemBackground)))
                addState(intArrayOf(),shape(Color.TRANSPARENT))
            }
            pill.compoundDrawables.filterNotNull().forEach { DrawableCompat.setTintList(it,pill.textColors) }
        }
        if (focused === search || focused === settings || focused === source || focused === actions || focused === browseSources) focused?.requestFocus()
    }

    private fun updateImmersive(value: Boolean) {
        if (immersiveHome == value) return
        immersiveHome = value
        // This is a background/host constraint change, not a navigation-layout change.
        if (value) background = GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
            intArrayOf(0xf2090c12.toInt(), 0xaa090c12.toInt(), 0x00090c12))
        else setBackgroundColor(context.getResourceColor(R.attr.primaryBlackBackground))
        brand.setTextColor(if (value) Color.WHITE else context.getResourceColor(R.attr.textColor))
        onImmersiveChanged(value)
    }
    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        val nextWide = w >= dp(720)
        if (w > 0 && wide != nextWide) post { if (wide != nextWide) { layoutRows(nextWide); render() } }
    }
    fun setProfile(account: DataStoreHelper.Account?) {
        profile.contentDescription = account?.let { context.getString(R.string.next_profile_active, it.name) } ?: context.getString(R.string.account)
        profileName.text = account?.name ?: context.getString(R.string.account)
        // Cancel any old asynchronous image request, including when switching to a built-in avatar.
        avatar.loadImage(account?.image)
        if (account == null) avatar.setImageResource(R.drawable.ic_outline_account_circle_24)
    }
    fun selectDestination(destination: Int) { if (selected == destination) return; dismissQuickSettings(); sourceRowsFocus.cancel(); selected = destination; render() }
    fun setLiveTvAvailable(value: Boolean) {
        if (liveTvAvailable == value) return
        val hadFocus = tabs[R.id.next_nav_tv]?.hasFocus() == true
        liveTvAvailable = value
        render()
        if (!value && hadFocus) (tabs[R.id.next_nav_discover]?.takeIf { it.isVisible } ?: tabs[R.id.next_nav_home]?.takeIf { it.isVisible } ?: browseSources).requestFocus()
    }
    fun setTrackingAvailable(value: Boolean, discover: Boolean) {
        if (trackingAvailable == value && discoverAvailable == discover) return
        val focusedPersonal = recommendations.hasFocus() || tabs[R.id.next_nav_home]?.hasFocus() == true
        val focusedDiscover = tabs[R.id.next_nav_discover]?.hasFocus() == true
        trackingAvailable = value
        discoverAvailable = discover
        if (!value) { dismissQuickSettings(); personalHome = false; sourceRowsFocus.cancel() }
        render()
        if (!value && focusedPersonal) browseSources.requestFocus()
        if (!discover && focusedDiscover) (tabs[R.id.next_nav_home]?.takeIf { it.isVisible } ?: browseSources).requestFocus()
    }
    fun setSource(name: String?, types: Set<TvType>) { if (sourceName == name && sourceTypes == types) return; dismissQuickSettings(); sourceName = name; sourceTypes = types; render() }
    fun setFilter(value: BrowseFilter) { if (filter == value) return; dismissQuickSettings(); filter = value; render() }
    fun setPersonalHome(value: Boolean) { val next = value && trackingAvailable; if (personalHome == next) return; dismissQuickSettings(); sourceRowsFocus.cancel(); personalHome = next; render() }
    fun setHomeEmpty(value: Boolean) { if (homeEmpty == value) return; homeEmpty = value; render() }
    private fun activeTabId() = if (cinematicChrome && selected == R.id.navigation_home && !personalHome) browseSources.id else tabId(selected)
    fun focusSelected(): Boolean = findViewById<View>(activeTabId())?.requestFocus() == true
    fun ownsFocus(view: View?): Boolean {
        var parent = view?.parent
        while (parent != null) { if (parent == this) return true; parent = parent.parent }
        return false
    }
    /** The second Home row must enter the active page, not the legacy carousel's focus sentinels. */
    fun handleHomeContentDown(focused: View?, host: View?): Boolean {
        if (selected != R.id.navigation_home || !isShown || focused == null) return false
        if (!personalHome) {
            val master = host?.findViewById<View>(R.id.home_master_recycler) as? RecyclerView
            if (master != null && sourceRowsFocus.down(master,focused)) return true
        }
        var parent = focused.parent
        while (parent != null && parent !== categoryRow) parent = parent.parent
        val fromMain = cinematicChrome && ownsFocus(focused) && (personalHome || !categoryScroll.isShown)
        if (parent !== categoryRow && !fromMain) return false

        // The current selection determines the visible content, not the pill currently focused.
        if (personalHome) {
            host?.findViewById<CatalogPage>(R.id.next_catalog_page)?.takeIf { it.isShown }?.requestEntryFocus()
        } else if (host != null) {
            val recycler = host.findViewById<View>(R.id.home_master_recycler)
            if (recycler?.isShown == true) {
                val banner = recycler.findViewById<View>(R.id.home_preview_info_btt)
                val artwork = recycler.findViewById<View>(R.id.home_preview_viewpager)
                if (artwork?.isShown == true && (HomeContentFocus.request(recycler.findViewById(R.id.next_source_hero_play)) || HomeContentFocus.request(banner))) return true
                if (HomeContentFocus.requestFirst(recycler, exclude = setOf(R.id.home_preview_info_btt))) return true
            }
            // Errors may expose a retry button outside the recycler. Do not select hidden or off-screen views.
            HomeContentFocus.requestFirst(host, exclude = setOf(R.id.home_preview_info_btt))
        }
        // During loading there may be no real focus target yet. Stay in the strip rather than wrap to Home.
        return true
    }
    private fun render() {
        val home = selected == R.id.navigation_home
        val browse = home && !personalHome
        updateChrome(tvLayout && wide == true)
        updateImmersive(cinematicChrome && home)
        val available = BrowseCategory.available(sourceTypes)
        categoryPills.forEach { (category, view) -> view.isVisible = !cinematicChrome && browse && category in available }
        recommendations.isVisible = !cinematicChrome && home && trackingAvailable
        browseSources.isVisible = cinematicChrome || home
        recommendations.isSelected = home && personalHome
        browseSources.isSelected = home && !personalHome
        categoryScroll.isVisible = !cinematicChrome && home
        categoryDropdown.isVisible = false
        categoryDropdown.isEnabled = available.isNotEmpty()
        val categoryLabel = categories.firstOrNull { it.second == filter.category }?.third ?: R.string.next_browse_all
        val categoryText = context.getString(R.string.next_categories) + ": " + context.getString(categoryLabel) + " \u2304"
        if (categoryDropdown.text.toString() != categoryText) categoryDropdown.text = categoryText
        source.isVisible = !cinematicChrome && browse
        actions.isVisible = !cinematicChrome && browse
        val sourceText = if (selected == R.id.navigation_search) context.getString(R.string.next_search_sources) + " \u2304"
            else (sourceName ?: context.getString(R.string.next_select_source)) + " \u2304"
        if (source.text.toString() != sourceText) source.text = sourceText
        source.contentDescription = if (selected == R.id.navigation_search) context.getString(R.string.next_search_sources)
            else context.getString(R.string.next_source_label) + ": " + (sourceName ?: context.getString(R.string.none))
        notice.isVisible = !cinematicChrome && browse && homeEmpty && filter.category != BrowseCategory.ALL
        audioRow.isVisible = !cinematicChrome && browse && filter.category == BrowseCategory.ANIME && BrowseCategory.ANIME in available
        tabs[R.id.next_nav_tv]?.isVisible = liveTvAvailable
        tabs[R.id.next_nav_discover]?.isVisible = discoverAvailable
        tabs[R.id.next_nav_home]?.isVisible = !cinematicChrome || trackingAvailable
        navigation.forEach { (id, dest, _) -> tabs[id]?.isSelected = dest == selected && (dest != R.id.navigation_home || !cinematicChrome || personalHome) }
        categoryPills.forEach { (c, v) -> v.isSelected = c == filter.category }
        audioPills.forEach { (a, v) -> v.isSelected = a == filter.audio }
        // Explicit left/right order, including the scrolling strip. Vertical navigation uses spatial focus.
        val visibleTabs = (0 until nav.childCount).map(nav::getChildAt).filter { it.isVisible && it.isFocusable }
        val visibleControls = (0 until controls.childCount).map(controls::getChildAt).filter { it.isVisible && it.isFocusable }
        val upper = visibleTabs + visibleControls
        linkHorizontal(if (wide == true) upper else visibleTabs)
        if (wide != true) linkHorizontal(visibleControls)
        val lower = (0 until categoryRow.childCount).map(categoryRow::getChildAt).flatMap { child ->
            if (child === audioRow) { if (audioRow.isVisible) audioPills.values.toList() else emptyList() }
            else if (child.isVisible && child.isFocusable) listOf(child) else emptyList()
        }
        linkHorizontal(lower)
        val down = if (!home) View.NO_ID else if (cinematicChrome) View.NO_ID else if (personalHome) recommendations.id else browseSources.id
        upper.forEach { it.nextFocusDownId = down }
        lower.forEach { it.nextFocusUpId = activeTabId(); it.nextFocusDownId = View.NO_ID }
    }
    private fun showCategories(anchor: View = categoryDropdown) {
        if (selected != R.id.navigation_home || personalHome) return
        val available = BrowseCategory.available(sourceTypes)
        val choices = categories.filter { it.second in available }
        if (choices.isEmpty()) return
        val openingSource = sourceName
        PopupMenu(context, anchor).apply {
            choices.forEachIndexed { index, (id, _, label) -> menu.add(1,id,index,label) }
            menu.setGroupCheckable(1,true,true)
            choices.firstOrNull { it.second == filter.category }?.let { menu.findItem(it.first).isChecked = true }
            setOnMenuItemClickListener { item ->
                val category = choices.firstOrNull { it.first == item.itemId }?.second ?: return@setOnMenuItemClickListener false
                if (selected == R.id.navigation_home && !personalHome && sourceName == openingSource && category in BrowseCategory.available(sourceTypes)) {
                    onFilter(BrowseFilter(category, if (category == filter.category) filter.audio else AnimeAudio.ALL))
                }
                true
            }
            show()
        }
    }
    /** Contextual actions in a separate window: opening them never resizes the Home header. */
    private fun showQuickSettings(anchor: View) {
        if (quickSettings?.isShowing == true) { dismissQuickSettings(); return }
        if (!anchor.isAttachedToWindow || !anchor.isShown) return
        val panel = LinearLayout(context).apply {
            orientation = VERTICAL
            setPadding(dp(6),dp(6),dp(6),dp(6))
            background = GradientDrawable().apply { setColor(0xf2191e27.toInt()); cornerRadius = dp(20).toFloat() }
            descendantFocusability = FOCUS_AFTER_DESCENDANTS
        }
        val entries = mutableListOf<TextView>()
        fun item(id: Int, title: Int, label: String? = null, chosen: Boolean = false, callback: () -> Unit) {
            val entry = pill(id,title) { dismissQuickSettings(); callback() }.apply {
                label?.let { text = it }
                gravity = Gravity.START or Gravity.CENTER_VERTICAL
                setPadding(dp(15),dp(8),dp(15),dp(8))
                isFocusableInTouchMode = true
                isSelected = chosen
                NextTvStyle.applyPill(this,grouped=true)
            }
            entries.add(entry)
            panel.addView(entry,LayoutParams(LayoutParams.MATCH_PARENT,LayoutParams.WRAP_CONTENT))
        }
        if (selected == R.id.navigation_home && !personalHome) {
            item(R.id.next_source,R.string.next_select_source,
                (sourceName ?: context.getString(R.string.next_select_source)) + " \u2304") { onSource() }
            item(R.id.next_category_dropdown,R.string.next_categories,categoryDropdown.text.toString()) { showCategories(anchor) }
            if (filter.category == BrowseCategory.ANIME && BrowseCategory.ANIME in BrowseCategory.available(sourceTypes)) {
                audio.forEach { (id,value,label) -> item(id,label,chosen=filter.audio==value) { onFilter(filter.copy(audio=value)) } }
            }
            item(R.id.next_source_actions,R.string.next_source_actions,"\u22ef  " + context.getString(R.string.next_source_actions)) { onActions(anchor) }
            if (homeEmpty && filter.category != BrowseCategory.ALL) panel.addView(TextView(context).apply {
                setText(R.string.next_filtered_empty); textSize=12f; setTextColor(0xffb7bec9.toInt()); setPadding(dp(12),dp(4),dp(12),dp(4))
            },LayoutParams(-1,-2))
        }
        item(R.id.next_open_settings_page,R.string.next_open_settings_page) { onNavigate(R.id.navigation_settings) }
        entries.forEachIndexed { index,entry ->
            entry.nextFocusUpId = entries.getOrNull(index-1)?.id ?: entry.id
            entry.nextFocusDownId = entries.getOrNull(index+1)?.id ?: entry.id
            entry.nextFocusLeftId = entry.id; entry.nextFocusRightId = entry.id
        }
        val popup=PopupWindow(panel,dp(310),LayoutParams.WRAP_CONTENT,true).apply {
            setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            isOutsideTouchable=true
            inputMethodMode=PopupWindow.INPUT_METHOD_NOT_NEEDED
            elevation=0f
        }
        quickSettings=popup
        popup.setOnDismissListener {
            if (quickSettings === popup) quickSettings=null
            if (anchor.isAttachedToWindow && anchor.isShown) anchor.requestFocus()
        }
        popup.showAsDropDown(anchor,0,dp(7),Gravity.END)
        entries.firstOrNull()?.requestFocus()
    }
    private fun dismissQuickSettings() { quickSettings?.dismiss(); quickSettings=null }
    override fun onDetachedFromWindow() { dismissQuickSettings(); super.onDetachedFromWindow() }
    private fun linkHorizontal(items: List<View>) {
        items.forEachIndexed { index, v ->
            v.nextFocusLeftId = items.getOrNull(index - 1)?.id ?: View.NO_ID
            v.nextFocusRightId = items.getOrNull(index + 1)?.id ?: View.NO_ID
        }
    }
}
