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
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.view.isVisible
import androidx.recyclerview.widget.RecyclerView
import androidx.appcompat.content.res.AppCompatResources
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
import com.lagradost.cloudstream3.utils.UIHelper.getResourceColor

/** Shared, non-overlay top navigation. Native focusables support touch, keyboard and TV remotes. */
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
    private val profile = FrameLayout(context).apply {
        id = R.id.next_profile; isFocusable = true; isClickable = true
        tag = context.getString(R.string.tv_no_focus_tag)
        layoutParams = LayoutParams(dp(46),dp(46)).apply { marginEnd = dp(3) }
        addView(avatar, FrameLayout.LayoutParams(dp(36),dp(36),Gravity.CENTER))
        background = StateListDrawable().apply {
            addState(intArrayOf(android.R.attr.state_focused), shape(Color.WHITE))
            addState(intArrayOf(), shape(Color.TRANSPARENT))
        }
        setOnClickListener { onProfile() }
    }
    private val recommendations = pill(R.id.next_recommendations, R.string.next_tracking_for_you) { onRecommendations() }
    private val browseSources = pill(R.id.next_browse_sources, R.string.next_catalog_sources) { onBrowseSources() }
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
        id to pill(id, title) { onNavigate(destination) }.also { nav.addView(it) }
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
            top.addView(navScroll, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
            top.addView(controls)
            addView(top, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        } else {
            top.addView(View(context), LayoutParams(0, 1, 1f))
            top.addView(controls)
            addView(top, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
            addView(navScroll, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        }
        addView(categoryScroll, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        addView(notice, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
    }
    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        val nextWide = w >= dp(720)
        if (w > 0 && wide != nextWide) post { layoutRows(nextWide); render() }
    }
    fun setProfile(account: DataStoreHelper.Account?) {
        profile.contentDescription = account?.let { context.getString(R.string.next_profile_active, it.name) } ?: context.getString(R.string.account)
        // Cancel any old asynchronous image request, including when switching to a built-in avatar.
        avatar.loadImage(account?.image)
        if (account == null) avatar.setImageResource(R.drawable.ic_outline_account_circle_24)
    }
    fun selectDestination(destination: Int) { if (selected != destination) sourceRowsFocus.cancel(); selected = destination; render() }
    fun setLiveTvAvailable(value: Boolean) {
        if (liveTvAvailable == value) return
        val hadFocus = tabs[R.id.next_nav_tv]?.hasFocus() == true
        liveTvAvailable = value
        render()
        if (!value && hadFocus) (tabs[R.id.next_nav_discover]?.takeIf { it.isVisible } ?: tabs[R.id.next_nav_home])?.requestFocus()
    }
    fun setTrackingAvailable(value: Boolean, discover: Boolean) {
        if (trackingAvailable == value && discoverAvailable == discover) return
        val focusedPersonal = recommendations.hasFocus()
        val focusedDiscover = tabs[R.id.next_nav_discover]?.hasFocus() == true
        trackingAvailable = value
        discoverAvailable = discover
        if (!value) { personalHome = false; sourceRowsFocus.cancel() }
        render()
        if (!value && focusedPersonal) browseSources.requestFocus()
        if (!discover && focusedDiscover) tabs[R.id.next_nav_home]?.requestFocus()
    }
    fun setSource(name: String?, types: Set<TvType>) { sourceName = name; sourceTypes = types; render() }
    fun setFilter(value: BrowseFilter) { filter = value; render() }
    fun setPersonalHome(value: Boolean) { val next = value && trackingAvailable; if (personalHome != next) sourceRowsFocus.cancel(); personalHome = next; render() }
    fun setHomeEmpty(value: Boolean) { homeEmpty = value; render() }
    fun focusSelected(): Boolean = tabs[tabId(selected)]?.requestFocus() == true
    fun ownsFocus(view: View?): Boolean {
        var parent = view?.parent
        while (parent != null) { if (parent == this) return true; parent = parent.parent }
        return false
    }
    /** The second Home row must enter the active page, not the legacy carousel's focus sentinels. */
    fun handleHomeContentDown(focused: View?, host: View?): Boolean {
        if (selected != R.id.navigation_home || !isShown || !categoryScroll.isShown || focused == null) return false
        if (!personalHome) {
            val master = host?.findViewById<View>(R.id.home_master_recycler) as? RecyclerView
            if (master != null && sourceRowsFocus.down(master,focused)) return true
        }
        var parent = focused.parent
        while (parent != null && parent !== categoryRow) parent = parent.parent
        if (parent !== categoryRow) return false

        // The current selection determines the visible content, not the pill currently focused.
        if (personalHome) {
            host?.findViewById<CatalogPage>(R.id.next_catalog_page)?.takeIf { it.isShown }?.requestEntryFocus()
        } else if (host != null) {
            val recycler = host.findViewById<View>(R.id.home_master_recycler)
            if (recycler?.isShown == true) {
                val banner = recycler.findViewById<View>(R.id.home_preview_info_btt)
                val artwork = recycler.findViewById<View>(R.id.home_preview_viewpager)
                if (artwork?.isShown == true && HomeContentFocus.request(banner)) return true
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
        val available = BrowseCategory.available(sourceTypes)
        categoryPills.forEach { (category, view) -> view.isVisible = browse && category in available }
        recommendations.isVisible = home && trackingAvailable
        browseSources.isVisible = home
        recommendations.isSelected = personalHome
        browseSources.isSelected = !personalHome
        categoryScroll.isVisible = home
        source.isVisible = browse
        actions.isVisible = browse
        source.text = if (selected == R.id.navigation_search) context.getString(R.string.next_search_sources) + " \u2304"
            else (sourceName ?: context.getString(R.string.next_select_source)) + " \u2304"
        source.contentDescription = if (selected == R.id.navigation_search) context.getString(R.string.next_search_sources)
            else context.getString(R.string.next_source_label) + ": " + (sourceName ?: context.getString(R.string.none))
        notice.isVisible = browse && homeEmpty && filter.category != BrowseCategory.ALL
        audioRow.isVisible = browse && filter.category == BrowseCategory.ANIME && BrowseCategory.ANIME in available
        tabs[R.id.next_nav_tv]?.isVisible = liveTvAvailable
        tabs[R.id.next_nav_discover]?.isVisible = discoverAvailable
        navigation.forEach { (id, dest, _) -> tabs[id]?.isSelected = dest == selected }
        categoryPills.forEach { (c, v) -> v.isSelected = c == filter.category }
        audioPills.forEach { (a, v) -> v.isSelected = a == filter.audio }
        // Explicit left/right order, including the scrolling strip. Vertical navigation uses spatial focus.
        val visibleTabs = tabs.values.filter { it.isVisible }
        val upper = visibleTabs + listOf(source, actions, profile).filter { it.isVisible }
        linkHorizontal(if (wide == true) upper else visibleTabs)
        if (wide != true) linkHorizontal(listOf(source, actions, profile).filter { it.isVisible })
        val lower = listOf(recommendations, browseSources).filter { it.isVisible } + categoryPills.values.filter { it.isVisible } + if (audioRow.isVisible) audioPills.values.toList() else emptyList()
        linkHorizontal(lower)
        tabs.values.forEach { it.nextFocusDownId = if (home) (if (personalHome) recommendations.id else browseSources.id) else View.NO_ID }
        lower.forEach { it.nextFocusUpId = tabId(selected); it.nextFocusDownId = View.NO_ID }
        listOf(source, actions, profile).forEach { it.nextFocusDownId = if (home) (if (personalHome) recommendations.id else browseSources.id) else View.NO_ID }
    }
    private fun linkHorizontal(items: List<View>) {
        items.forEachIndexed { index, v ->
            v.nextFocusLeftId = items.getOrNull(index - 1)?.id ?: View.NO_ID
            v.nextFocusRightId = items.getOrNull(index + 1)?.id ?: View.NO_ID
        }
    }
}
