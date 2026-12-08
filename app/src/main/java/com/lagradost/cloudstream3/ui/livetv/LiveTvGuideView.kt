package com.lagradost.cloudstream3.ui.livetv

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.StateListDrawable
import android.text.TextPaint
import android.text.TextUtils
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.view.ViewTreeObserver
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.view.isVisible
import androidx.core.view.doOnNextLayout
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import com.lagradost.cloudstream3.R
import com.lagradost.cloudstream3.ui.next.NextTvStyle
import com.lagradost.cloudstream3.ui.settings.Globals.TV
import com.lagradost.cloudstream3.ui.settings.Globals.EMULATOR
import com.lagradost.cloudstream3.ui.settings.Globals.isLayout
import com.lagradost.cloudstream3.utils.ImageLoader.loadImage
import com.lagradost.cloudstream3.utils.UIHelper.getResourceColor
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Fixed channel column, time-proportional EPG, and one recycled native focus target per channel. */
internal class LiveTvGuideView(
    context: Context,
    private val search: () -> Unit,
    private val refresh: () -> Unit,
    private val play: (LiveChannel) -> Unit,
) : LinearLayout(context) {
    private val fg = context.getResourceColor(R.attr.textColor)
    private val bg = context.getResourceColor(R.attr.primaryBlackBackground)
    private val surface = context.getResourceColor(R.attr.boxItemBackground)
    private val muted = context.getResourceColor(R.attr.grayTextColor)
    private val accent = Color.rgb(66, 133, 216)
    private val wide = resources.configuration.screenWidthDp >= 720
    private val channelWidth = dp(if (wide) 218 else 126)
    private var now = System.currentTimeMillis()
    private var window = GuideWindow.around(now)
    private var state = LiveTvState()
    private var focusedChannel: LiveChannel? = null
    private val timeFormat = SimpleDateFormat("HH:mm", Locale.getDefault())
    private val dateFormat = SimpleDateFormat("EEE d MMM", Locale.getDefault())
    private val heading = label(23f, fg, true)
    private val details = label(14f, muted).apply { maxLines = 2; ellipsize = TextUtils.TruncateAt.END }
    private val guideStatus = label(12f, muted)
    private val date = label(14f, fg, true).apply { gravity = Gravity.CENTER_VERTICAL }
    private val times = LinearLayout(context).apply { orientation = HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
    private val notice = label(15f, muted).apply { gravity = Gravity.CENTER; setPadding(dp(20),dp(16),dp(20),dp(16)) }
    private val adapter = ChannelAdapter()
    private var pendingFocus = RecyclerView.NO_POSITION
    private var focusGeneration = 0
    private var submittedChannels: List<LiveChannel> = emptyList()
    private val list = RecyclerView(context).apply {
        layoutManager = object : LinearLayoutManager(context) {
            // Focus is followed by keepRowVisible; avoid a competing animated scroll.
            override fun onRequestChildFocus(parent: RecyclerView, state: RecyclerView.State, child: View, focused: View?): Boolean = true
        }
        adapter = this@LiveTvGuideView.adapter
        itemAnimator = null
        setHasFixedSize(true)
        isFocusable = false
        descendantFocusability = FOCUS_AFTER_DESCENDANTS
        clipToPadding = true
        setPadding(0, 0, 0, dp(12))
    }
    private val ensureFocusedRowOnDraw = ViewTreeObserver.OnPreDrawListener {
        // Header text and RecyclerView focus recovery can trigger a later layout.
        // Recheck the final viewport before drawing, not only on key events.
        if (!list.isInTouchMode && list.scrollState == RecyclerView.SCROLL_STATE_IDLE && pendingFocus == RecyclerView.NO_POSITION) {
            list.focusedChild?.let(::keepRowVisible)
        }
        true
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        viewTreeObserver.addOnPreDrawListener(ensureFocusedRowOnDraw)
    }

    override fun onDetachedFromWindow() {
        if (viewTreeObserver.isAlive) viewTreeObserver.removeOnPreDrawListener(ensureFocusedRowOnDraw)
        super.onDetachedFromWindow()
    }

    init {
        orientation = VERTICAL
        setBackgroundColor(bg)
        setPadding(dp(16), dp(12), dp(16), 0)
        descendantFocusability = FOCUS_AFTER_DESCENDANTS
        heading.setText(R.string.next_tv_guide)
        details.setText(R.string.next_tv_choose_channel)
        addView(heading, LayoutParams(-1,-2))
        addView(details, LayoutParams(-1, dp(if (wide) 42 else 38)))
        val tools = horizontal().apply {
            addView(control(R.string.next_tv_search, search))
            addView(control(R.string.next_tv_refresh, refresh))
        }
        addView(scroll(tools), LayoutParams(-1,-2))
        guideStatus.setPadding(dp(4),dp(4),dp(4),dp(6))
        addView(guideStatus, LayoutParams(-1,-2))
        val timelineControls = horizontal().apply {
            addView(date, LayoutParams(0,-2,1f))
            addView(control(R.string.next_tv_previous) { shift(-1) })
            addView(control(R.string.next_tv_now) { setWindow(GuideWindow.around(System.currentTimeMillis())) })
            addView(control(R.string.next_tv_next) { shift(1) })
        }
        addView(timelineControls, LayoutParams(-1,-2))
        addView(horizontal().apply {
            addView(label(13f,muted,true).apply { setText(R.string.next_tv_channel); gravity = Gravity.CENTER_VERTICAL; setPadding(dp(8),0,0,0) }, LayoutParams(channelWidth,dp(34)))
            addView(times, LayoutParams(0,dp(34),1f))
        }, LayoutParams(-1,-2))
        addView(notice, LayoutParams(-1,-2))
        addView(list, LayoutParams(-1,0,1f))
        updateTimes()
        render(state)
    }

    private fun dp(value: Int) = (value * resources.displayMetrics.density + .5f).toInt()
    private fun label(size: Float, color: Int, bold: Boolean = false) = TextView(context).apply {
        textSize = size; setTextColor(color)
        if (bold) typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
    }
    private fun horizontal() = LinearLayout(context).apply { orientation = HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; clipChildren = false }
    private fun scroll(child: View) = HorizontalScrollView(context).apply {
        isHorizontalScrollBarEnabled = false; isFocusable = false; descendantFocusability = FOCUS_AFTER_DESCENDANTS
        addView(child, ViewGroup.LayoutParams(-2,-2))
    }
    private fun shape(color: Int, stroke: Int? = null) = GradientDrawable().apply {
        cornerRadius = dp(6).toFloat(); setColor(color); stroke?.let { setStroke(dp(2),it) }
    }
    private fun control(title: Int, action: () -> Unit) = label(13f, fg, true).apply {
        setText(title); isFocusable = true; isClickable = true; maxLines = 1; ellipsize = TextUtils.TruncateAt.END
        minHeight = dp(40); gravity = Gravity.CENTER; setPadding(dp(11),dp(6),dp(11),dp(6))
        layoutParams = LayoutParams(-2,-2).apply { marginEnd = dp(5) }
        background = StateListDrawable().apply {
            addState(intArrayOf(android.R.attr.state_focused),shape(Color.WHITE))
            addState(intArrayOf(),shape(surface))
        }
        setTextColor(ColorStateList(arrayOf(intArrayOf(android.R.attr.state_focused),intArrayOf()),intArrayOf(Color.BLACK,fg)))
        if (wide && isLayout(TV or EMULATOR)) NextTvStyle.applyPill(this)
        setOnClickListener { action() }
    }

    fun render(newState: LiveTvState) {
        val changedGuide = state.guide !== newState.guide
        state = newState
        guideStatus.setText(when (state.guideStatus) {
            GuideStatus.NONE -> R.string.next_tv_epg_none
            GuideStatus.LOADING -> R.string.next_tv_epg_loading
            GuideStatus.READY -> R.string.next_tv_epg_ready
            GuideStatus.UNMATCHED -> R.string.next_tv_epg_unmatched
            GuideStatus.ERROR -> R.string.next_tv_epg_error
        })
        notice.isVisible = state.channels.isEmpty() || state.loading
        notice.setText(when {
            state.safeMode -> R.string.next_tv_safe_mode
            state.sources.isEmpty() -> R.string.next_tv_no_sources
            state.loading -> R.string.next_tv_loading
            else -> R.string.next_tv_no_channels
        })
        if (submittedChannels != state.channels) {
            submittedChannels = state.channels
            focusGeneration++
            pendingFocus = RecyclerView.NO_POSITION
            adapter.submitList(state.channels)
        }
        if (changedGuide) adapter.updateGuide()
        focusedChannel = focusedChannel?.let { old -> state.channels.firstOrNull { it.key == old.key } }
        showDetails(focusedChannel)
    }

    fun opening(channel: LiveChannel?) {
        if (channel != null) details.text = context.getString(R.string.next_tv_opening,channel.name) else showDetails(focusedChannel)
    }

    private fun keepRowVisible(row: View) {
        if (row.parent !== list || !row.hasFocus()) return
        if (list.isComputingLayout) {
            list.post { if (row.hasFocus()) keepRowVisible(row) }
            return
        }
        val top = list.paddingTop
        val bottom = list.height - list.paddingBottom
        if (bottom <= top) return
        val delta = when {
            row.height > bottom - top || row.top < top -> row.top - top
            row.bottom > bottom -> row.bottom - bottom
            else -> 0
        }
        if (delta != 0) {
            list.scrollBy(0, delta)
            if (row.parent === list && row.hasFocus() && row.height <= bottom - top &&
                (row.top < top || row.bottom > bottom)) {
                val manager = list.layoutManager as LinearLayoutManager
                val position = list.getChildAdapterPosition(row)
                if (position != RecyclerView.NO_POSITION) {
                    val offset = if (row.top < top) 0 else (bottom - top - row.height - dp(3)).coerceAtLeast(0)
                    manager.scrollToPositionWithOffset(position,offset)
                }
            }
        }
    }

    /** Move by adapter position so D-pad navigation cannot stop at the last attached row. */
    private fun focusChannel(position: Int): Boolean {
        if (position !in 0 until adapter.itemCount) return false
        list.stopScroll()
        val generation = ++focusGeneration
        pendingFocus = position
        fun request(): Boolean {
            if (generation != focusGeneration) return false
            val row = list.findViewHolderForAdapterPosition(position)?.itemView ?: return false
            val focused = row.requestFocus()
            if (focused) {
                pendingFocus = RecyclerView.NO_POSITION
                keepRowVisible(row)
            }
            return focused
        }
        if (!request()) {
            // Let the layout manager fill the viewport at either end of the list.
            // Request focus only after RecyclerView has finished restoring its old focus.
            list.scrollToPosition(position)
            list.doOnNextLayout { list.post { request() } }
        }
        return true
    }

    fun findNumber(number: Int): Boolean {
        val matches = adapter.currentList.withIndex().filter { it.value.metadata?.number == number }
        val country = LiveTvPreferences.load(com.lagradost.cloudstream3.utils.DataStoreHelper.currentAccount).country
        val match = matches.firstOrNull { it.value.metadata?.country == country } ?: matches.firstOrNull()
        if (match == null) return false
        post { focusChannel(match.index) }
        return true
    }

    fun tick() {
        val time = System.currentTimeMillis()
        if (GuideWindow.around(now) == window && GuideWindow.around(time) != window) setWindow(GuideWindow.around(time))
        now = time
        adapter.updateGuide(); showDetails(focusedChannel)
    }
    private fun shift(direction: Int) {
        val next = window.start + direction * 2 * GuideWindow.HALF_HOUR
        val nearest = GuideWindow.around(now).start
        if (next in (nearest - 24 * 60 * 60_000L)..(nearest + 6 * 24 * 60 * 60_000L)) setWindow(GuideWindow(next,next + GuideWindow.DURATION))
    }
    private fun setWindow(value: GuideWindow) {
        if (window == value) return
        window = value; updateTimes(); adapter.updateGuide(); showDetails(focusedChannel)
    }
    private fun updateTimes() {
        date.text = dateFormat.format(Date(window.start))
        times.removeAllViews()
        repeat(4) { i ->
            times.addView(label(12f, muted, true).apply {
                text = timeFormat.format(Date(window.start + i * GuideWindow.HALF_HOUR)); gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(5),0,0,0)
            }, LayoutParams(0,-1,1f))
        }
    }
    private fun showDetails(channel: LiveChannel?) {
        if (channel == null) {
            heading.setText(R.string.next_tv_guide); details.setText(R.string.next_tv_choose_channel); return
        }
        heading.text = channel.displayName
        val programmes = state.guide.programmes(channel)
        val programme = programmes.firstOrNull { it.start <= now && it.end > now && window.overlaps(it) }
            ?: programmes.firstOrNull(window::overlaps)
        details.text = if (programme == null) context.getString(R.string.next_tv_play_live)
            else "${timeFormat.format(Date(programme.start))} - ${timeFormat.format(Date(programme.end))}  \u00b7  ${programme.title}" +
                programme.description.takeIf { it.isNotBlank() }?.let { "  \u00b7  $it" }.orEmpty()
    }

    private inner class ChannelAdapter : ListAdapter<LiveChannel, ChannelHolder>(object : DiffUtil.ItemCallback<LiveChannel>() {
        override fun areItemsTheSame(old: LiveChannel, new: LiveChannel) = old.key == new.key
        override fun areContentsTheSame(old: LiveChannel, new: LiveChannel) = old == new
    }) {
        fun updateGuide() { if (itemCount > 0) notifyItemRangeChanged(0,itemCount, GUIDE_PAYLOAD) }
        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int) = ChannelHolder()
        override fun onBindViewHolder(holder: ChannelHolder, position: Int) = holder.bind(getItem(position))
        override fun onBindViewHolder(holder: ChannelHolder, position: Int, payloads: MutableList<Any>) {
            if (payloads.isNotEmpty() && payloads.all { it == GUIDE_PAYLOAD }) holder.updateTimeline(getItem(position)) else holder.bind(getItem(position))
        }
        override fun onViewRecycled(holder: ChannelHolder) { holder.clear(); super.onViewRecycled(holder) }
    }
    private inner class ChannelHolder : RecyclerView.ViewHolder(horizontal()) {
        private val row = itemView as LinearLayout
        private val image = ImageView(context).apply { scaleType = ImageView.ScaleType.FIT_CENTER; importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO }
        private val name = label(if (wide) 15f else 13f,fg,true).apply { maxLines = 2; ellipsize = TextUtils.TruncateAt.END }
        private val timeline = TimelineView(context)
        private var bound: LiveChannel? = null
        init {
            row.layoutParams = RecyclerView.LayoutParams(-1,dp(if (wide) 64 else 58)).apply { bottomMargin = dp(3) }
            row.isFocusable = true; row.isClickable = true
            row.background = StateListDrawable().apply {
                addState(intArrayOf(android.R.attr.state_focused),shape(surface,Color.WHITE))
                addState(intArrayOf(),shape(surface))
            }
            val text = LinearLayout(context).apply { orientation = VERTICAL; addView(name) }
            val channel = horizontal().apply {
                setPadding(dp(8),dp(4),dp(8),dp(4))
                addView(image,LayoutParams(dp(if (wide) 44 else 30),dp(38)).apply { marginEnd = dp(7) })
                addView(text,LayoutParams(0,-2,1f))
            }
            row.addView(channel,LayoutParams(channelWidth,-1))
            row.addView(timeline,LayoutParams(0,-1,1f))
            row.setOnClickListener { bound?.let(play) }
            row.setOnFocusChangeListener { _, hasFocus -> if (hasFocus) {
                focusedChannel = bound; showDetails(bound)
                row.post { keepRowVisible(row) }
            } }
            row.setOnKeyListener { _, code, event ->
                if (event.action != KeyEvent.ACTION_DOWN) false
                else when (code) {
                    KeyEvent.KEYCODE_DPAD_LEFT -> { shift(-1); true }
                    KeyEvent.KEYCODE_DPAD_RIGHT -> { shift(1); true }
                    KeyEvent.KEYCODE_DPAD_DOWN, KeyEvent.KEYCODE_DPAD_UP -> {
                        val from = pendingFocus.takeIf { it != RecyclerView.NO_POSITION } ?: bindingAdapterPosition
                        if (from == RecyclerView.NO_POSITION) false
                        else if (code == KeyEvent.KEYCODE_DPAD_DOWN) {
                            focusChannel(from + 1); true
                        } else focusChannel(from - 1)
                    }
                    else -> false
                }
            }
        }
        fun bind(channel: LiveChannel) {
            val previous = bound
            bound = channel; name.text = channel.displayName
            if (previous?.key != channel.key || previous?.result?.posterUrl != channel.result.posterUrl || previous?.result?.posterHeaders != channel.result.posterHeaders) {
                image.setImageDrawable(null)
                image.isVisible = channel.result.posterUrl != null
                image.loadImage(channel.result.posterUrl,channel.result.posterHeaders)
            }
            updateTimeline(channel)
            if (row.hasFocus()) { focusedChannel = channel; showDetails(channel) }
        }
        fun updateTimeline(channel: LiveChannel) {
            val programmes = state.guide.programmes(channel)
            val current = programmes.firstOrNull { it.start <= now && it.end > now }
            row.contentDescription = listOfNotNull(channel.displayName,current?.title,context.getString(R.string.next_tv_play_live)).joinToString(", ")
            timeline.bind(programmes.filter(window::overlaps))
        }
        fun clear() { bound = null; image.loadImage(null as String?); image.setImageDrawable(null); timeline.bind(emptyList()) }
    }

    private inner class TimelineView(context: Context) : View(context) {
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val text = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { textSize = dp(if (wide) 14 else 12).toFloat(); color = fg }
        private var programmes = emptyList<TvProgramme>()
        init { importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO }
        fun bind(value: List<TvProgramme>) { programmes = value; invalidate() }
        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            val w = width.toFloat(); val h = height.toFloat(); val gap = dp(2).toFloat(); val radius = dp(5).toFloat()
            if (w <= 0f || h <= 0f) return
            paint.color = Color.argb(45,0,0,0)
            canvas.drawRoundRect(gap,gap,w-gap,h-gap,radius,radius,paint)
            for (i in 1..3) {
                paint.color = Color.argb(45,255,255,255); paint.strokeWidth = 1f
                canvas.drawLine(w*i/4,0f,w*i/4,h,paint)
            }
            if (programmes.isEmpty()) {
                text.color = muted
                val value = TextUtils.ellipsize(context.getString(R.string.next_tv_no_programme),text,(w-dp(18)).coerceAtLeast(0f),TextUtils.TruncateAt.END)
                canvas.drawText(value.toString(),dp(9).toFloat(),h/2-(text.ascent()+text.descent())/2,text)
            } else {
                programmes.forEach { programme ->
                    val left = window.position(programme.start)*w + gap; val right = window.position(programme.end)*w-gap
                    if (right <= left) return@forEach
                    val live = programme.start <= now && programme.end > now
                    paint.color = if (live) accent else Color.argb(34,255,255,255)
                    canvas.drawRoundRect(left,gap,right,h-gap,radius,radius,paint)
                    text.color = if (live) Color.WHITE else fg
                    val space = right-left-dp(12)
                    if (space > 0) {
                        val title = TextUtils.ellipsize(programme.title,text,space,TextUtils.TruncateAt.END)
                        canvas.drawText(title.toString(),left+dp(6),h/2-(text.ascent()+text.descent())/2,text)
                    }
                }
            }
            if (window.contains(now)) {
                paint.color = Color.rgb(245,87,87); paint.strokeWidth = dp(2).toFloat()
                val x = window.position(now)*w; canvas.drawLine(x,0f,x,h,paint)
            }
        }
    }
    private companion object { const val GUIDE_PAYLOAD = "guide" }
}
