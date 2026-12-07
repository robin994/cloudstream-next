package com.lagradost.cloudstream3.ui.catalog

import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.text.TextUtils
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.content.res.AppCompatResources
import androidx.core.view.isVisible
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.lagradost.cloudstream3.R
import com.lagradost.cloudstream3.tracking.CatalogEntry
import com.lagradost.cloudstream3.utils.DataStoreHelper
import com.lagradost.cloudstream3.utils.ImageLoader.loadImage

/** The whole shelf, including its heading and spacing, is absent until there are results. */
internal class CatalogRelatedShelf(context: Context, private val wide: Boolean, private val open: (CatalogEntry) -> Unit) : LinearLayout(context) {
    private fun dp(value: Int) = (value * resources.displayMetrics.density + .5f).toInt()
    private val heading = TextView(context).apply {
        setText(R.string.next_catalog_related); textSize = 22f; setTextColor(Color.WHITE)
        typeface = Typeface.create("sans-serif-medium",Typeface.BOLD)
        setPadding(0,0,0,dp(8))
    }
    private val cards = Cards()
    private val list = RecyclerView(context).apply {
        layoutManager = LinearLayoutManager(context,RecyclerView.HORIZONTAL,false)
        adapter = cards; setHasFixedSize(true); isNestedScrollingEnabled = false
        clipToPadding = false; clipChildren = false; isFocusable = false
        descendantFocusability = ViewGroup.FOCUS_AFTER_DESCENDANTS
        overScrollMode = View.OVER_SCROLL_NEVER; itemAnimator = null
    }
    init {
        orientation = VERTICAL; setPadding(0,dp(22),0,0)
        clipChildren = false; clipToPadding = false
        addView(heading,LayoutParams(-1,-2))
        addView(list,LayoutParams(-1,dp(if (wide) 220 else 210)))
        visibility = View.GONE
    }
    fun submit(entries: List<CatalogEntry>) {
        if (cards.items != entries) {
            cards.items = entries.toList()
            cards.notifyDataSetChanged()
        }
        isVisible = entries.isNotEmpty()
    }
    fun setHeading(text: String) { heading.text = text }
    private class Holder(val root: LinearLayout,val poster: ImageView,val title: TextView,val year: TextView) : RecyclerView.ViewHolder(root) {
        val localization = CatalogTextBinding(root)
    }
    private inner class Cards : RecyclerView.Adapter<Holder>() {
        var items = emptyList<CatalogEntry>()
        override fun getItemCount() = items.size
        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder {
            val root = LinearLayout(context).apply {
                orientation = VERTICAL; isFocusable = true; isClickable = true
                setPadding(dp(3),dp(3),dp(3),dp(3))
                layoutParams = RecyclerView.LayoutParams(dp(if (wide) 127 else 116),-1).apply { marginEnd = dp(7) }
                foreground = AppCompatResources.getDrawable(context,R.drawable.outline_drawable_less)
            }
            val poster = ImageView(context).apply {
                scaleType = ImageView.ScaleType.CENTER_CROP
                background = GradientDrawable().apply { setColor(0xff282828.toInt()); cornerRadius = dp(8).toFloat() }
                clipToOutline = true; importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            }
            val title = TextView(context).apply {
                textSize = 13f; setTextColor(Color.WHITE); typeface = Typeface.create("sans-serif-medium",Typeface.BOLD)
                maxLines = 2; minLines = 2; ellipsize = TextUtils.TruncateAt.END; setPadding(0,dp(3),0,0)
            }
            val year = TextView(context).apply { textSize = 11f; setTextColor(0xffbdbdbd.toInt()); maxLines = 1 }
            root.addView(poster,LayoutParams(-1,dp(if (wide) 158 else 150)))
            root.addView(title); root.addView(year)
            return Holder(root,poster,title,year)
        }
        override fun onBindViewHolder(holder: Holder,position: Int) {
            val entry = items[position]
            holder.title.text = entry.media.title; holder.year.text = entry.media.year?.toString().orEmpty()
            holder.root.contentDescription = listOfNotNull(entry.media.title,entry.media.year?.toString()).joinToString(" · ")
            holder.localization.bind(DataStoreHelper.currentAccount, entry.media) { translation ->
                val title = translation.title ?: entry.media.title
                holder.title.text = title
                holder.root.contentDescription = listOfNotNull(title,entry.media.year?.toString()).joinToString(" · ")
            }
            holder.poster.loadImage(null as String?); holder.poster.setImageDrawable(null)
            holder.poster.loadImage(entry.media.posterUrl ?: entry.backdropUrl)
            holder.root.setOnClickListener { items.getOrNull(holder.bindingAdapterPosition)?.let(open) }
        }
        override fun onViewRecycled(holder: Holder) {
            holder.localization.clear()
            holder.poster.loadImage(null as String?); holder.poster.setImageDrawable(null)
            holder.root.setOnClickListener(null)
            super.onViewRecycled(holder)
        }
    }
}
