package com.lagradost.cloudstream3.ui.search

import android.graphics.Typeface
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.view.isVisible
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import com.lagradost.cloudstream3.R
import com.lagradost.cloudstream3.tracking.CatalogEntry
import com.lagradost.cloudstream3.tracking.TrackingKind
import com.lagradost.cloudstream3.ui.catalog.CatalogTextBinding
import com.lagradost.cloudstream3.utils.DataStoreHelper
import com.lagradost.cloudstream3.utils.ImageLoader.loadImage
import com.lagradost.cloudstream3.ui.BaseAdapter
import com.lagradost.cloudstream3.utils.UIHelper.getResourceColor

sealed interface SearchGridRow {
    val key: String
    data class Title(val group: SearchGroup) : SearchGridRow { override val key = group.key }
    data class CatalogTitle(val entry: CatalogEntry, val provider: String) : SearchGridRow {
        override val key = "catalog:${entry.media.kind}:${entry.media.ids["trakt"] ?: "${entry.media.year}:${entry.media.title}"}"
    }
    data class Header(val provider: String) : SearchGridRow { override val key = "header:$provider" }
    data class More(val provider: String) : SearchGridRow { override val key = "more:$provider" }
}

/** A single vertical RecyclerView, including full-width headings/pagination rows. */
class SearchGridAdapter(
    private val recycler: RecyclerView,
    private val open: (SearchGroup, SearchClickCallback) -> Unit,
    private val more: (String) -> Unit,
    private val openCatalog: (CatalogEntry) -> Unit,
) : ListAdapter<SearchGridRow, RecyclerView.ViewHolder>(object : DiffUtil.ItemCallback<SearchGridRow>() {
    override fun areItemsTheSame(old: SearchGridRow, new: SearchGridRow) = old.key == new.key
    override fun areContentsTheSame(old: SearchGridRow, new: SearchGridRow) = old == new
}) {
    private val loading = mutableSetOf<String>()
    private fun dp(value: Int) = (value * recycler.resources.displayMetrics.density + 0.5f).toInt()
    private var cellWidth = dp(116)
    private var columns = 1
    fun fit(width: Int, count: Int) {
        if (width <= 0 || count <= 0) return
        if (cellWidth == width && columns == count) return
        cellWidth = width
        columns = count
        if (itemCount > 0) notifyItemRangeChanged(0, itemCount, "resize")
    }
    fun fullSpan(position: Int) = getItem(position) !is SearchGridRow.Title && getItem(position) !is SearchGridRow.CatalogTitle
    fun setLoading(provider: String, value: Boolean) {
        if (value) loading.add(provider) else loading.remove(provider)
        val index = currentList.indexOfFirst { it is SearchGridRow.More && it.provider == provider }
        if (index >= 0) notifyItemChanged(index)
    }
    fun clearLoading() { loading.clear() }
    override fun getItemViewType(position: Int) = when (getItem(position)) {
        is SearchGridRow.Title -> 0
        is SearchGridRow.CatalogTitle -> 3
        is SearchGridRow.Header -> 1
        is SearchGridRow.More -> 2
    }
    private data class Artwork(val url: String?, val headers: Map<String, String>?)
    private class Poster(view: LinearLayout, val image: ImageView, val label: TextView) : RecyclerView.ViewHolder(view) {
        val localization = CatalogTextBinding(view)
        private var artwork: Artwork? = null
        fun needsArtwork(url: String?, headers: Map<String, String>? = null): Boolean {
            val next = Artwork(url, headers?.toMap())
            if (artwork == next) return false
            artwork = next
            return true
        }
        fun clearArtwork() { artwork = null; BaseAdapter.clearImage(image) }
    }
    private class Label(val text: TextView) : RecyclerView.ViewHolder(text)
    override fun onCreateViewHolder(parent: ViewGroup, type: Int): RecyclerView.ViewHolder {
        val context = parent.context
        if (type == 0 || type == 3) {
            val root = LayoutInflater.from(context).inflate(R.layout.search_result_grid_expanded, parent, false) as LinearLayout
            val label = TextView(context).apply {
                textSize = 11f
                setTextColor(context.getResourceColor(R.attr.grayTextColor))
                setPadding(dp(8), 0, dp(8), dp(6))
                maxLines = 1
                ellipsize = android.text.TextUtils.TruncateAt.END
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            }
            root.addView(label, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
            return Poster(root, root.findViewById(R.id.imageView), label)
        }
        return Label(TextView(context).apply {
            layoutParams = RecyclerView.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            setTextColor(context.getResourceColor(R.attr.textColor))
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            textSize = if (type == 1) 19f else 15f
            setPadding(dp(8), dp(12), dp(8), dp(12))
            if (type == 2) {
                gravity = Gravity.CENTER
                minHeight = dp(48)
                isFocusable = true
                isClickable = true
                setBackgroundResource(R.drawable.next_card_surface)
                foreground = androidx.appcompat.content.res.AppCompatResources.getDrawable(context, R.drawable.outline_drawable_less)
            } else importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_YES
        })
    }
    private fun size(holder: Poster) {
        val height = ((cellWidth - dp(10)).coerceAtLeast(dp(32)) * 1.5f).toInt()
        if (holder.image.layoutParams.height != height) {
            holder.image.layoutParams = holder.image.layoutParams.apply { this.height = height }
        }
    }
    override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int, payloads: MutableList<Any>) {
        if (holder is Poster && payloads.isNotEmpty() && payloads.all { it == "resize" }) size(holder)
        else onBindViewHolder(holder, position)
    }
    override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
        when (val row = getItem(position)) {
            is SearchGridRow.Title -> {
                holder as Poster
                holder.localization.clear()
                size(holder)
                val primary = row.group.primary
                SearchResultBuilder.bind({ event -> open(row.group, event) }, primary, position, holder.itemView,
                    loadArtwork = holder.needsArtwork(primary.posterUrl, primary.posterHeaders))
                val count = row.group.items.size
                val label = if (count > 1) holder.itemView.resources.getQuantityString(R.plurals.next_search_source_count, count, count) else row.group.primary.apiName
                holder.label.text = label
                holder.itemView.contentDescription = "${row.group.primary.name} · $label"
            }
            is SearchGridRow.CatalogTitle -> {
                holder as Poster
                size(holder)
                val context = holder.itemView.context
                val entry = row.entry
                val type = context.getString(when (entry.media.kind) {
                    TrackingKind.MOVIE -> R.string.movies; TrackingKind.SHOW -> R.string.tv_series; TrackingKind.ANIME -> R.string.anime
                })
                if (holder.needsArtwork(entry.media.posterUrl)) {
                    BaseAdapter.clearImage(holder.image)
                    holder.image.loadImage(entry.media.posterUrl)
                }
                holder.itemView.findViewById<TextView>(R.id.imageText).apply { text = entry.media.title; isVisible = true }
                listOf(R.id.text_quality, R.id.text_is_dub, R.id.text_is_sub, R.id.text_rating, R.id.text_flag, R.id.episode_text, R.id.watchProgress).forEach { id ->
                    holder.itemView.findViewById<View>(id)?.isVisible = false
                }
                holder.label.text = listOfNotNull(entry.media.year?.toString(), type).joinToString(" · ")
                holder.itemView.contentDescription = "${entry.media.title} · ${holder.label.text}"
                holder.localization.bind(DataStoreHelper.currentAccount, entry.media) { translation ->
                    val title = translation.title ?: entry.media.title
                    holder.itemView.findViewById<TextView>(R.id.imageText).text = title
                    holder.itemView.contentDescription = "$title · ${holder.label.text}"
                }
                holder.itemView.setOnClickListener { openCatalog(entry) }
                holder.itemView.setOnLongClickListener(null)
            }
            is SearchGridRow.Header -> (holder as Label).text.text = row.provider
            is SearchGridRow.More -> (holder as Label).text.apply {
                val busy = row.provider in loading
                text = context.getString(if (busy) R.string.next_search_more_loading else R.string.next_search_more, row.provider)
                setOnClickListener { if (row.provider !in loading) more(row.provider) }
            }
        }
    }
    override fun onViewRecycled(holder: RecyclerView.ViewHolder) {
        if (holder is Poster) { holder.localization.clear(); holder.clearArtwork() }
        super.onViewRecycled(holder)
    }
}

/** Native vertical scrolling/focus, with an explicit exit from the first column to the history pane. */
class SearchGridLayoutManager(
    private val results: RecyclerView,
    private val tv: Boolean,
) : GridLayoutManager(results.context, 1, VERTICAL, false) {
    var leftTarget: () -> View? = { null }
    override fun onInterceptFocusSearch(focused: View, direction: Int): View? {
        if (!tv) return super.onInterceptFocusSearch(focused, direction)
        val item = results.findContainingItemView(focused) ?: return super.onInterceptFocusSearch(focused, direction)
        val params = item.layoutParams as? LayoutParams ?: return super.onInterceptFocusSearch(focused, direction)
        if (direction == View.FOCUS_LEFT && params.spanIndex == 0) {
            leftTarget()?.let { target ->
                if (target.isShown) return target
            }
        }
        // Don't wrap horizontally to an unrelated title on the next row.
        if (direction == View.FOCUS_RIGHT && params.spanIndex + params.spanSize >= spanCount) return focused
        return super.onInterceptFocusSearch(focused, direction)
    }
}
