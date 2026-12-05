package com.lagradost.cloudstream3.ui.catalog

import com.lagradost.cloudstream3.tracking.TrackingKind
import com.lagradost.cloudstream3.tracking.TrackingTitle
import com.lagradost.cloudstream3.ui.search.SearchIdentity

/** Index only possible matches; conflicting IDs still have to pass the original identity rule. */
internal class CatalogIdentityIndex<T> {
    private data class Key(val movie: Boolean, val field: String, val value: String, val year: Int? = null)
    private data class Item<T>(val media: TrackingTitle, val value: T)
    private val items = ArrayList<Item<T>>()
    private val buckets = HashMap<Key, MutableList<Int>>()

    private fun keys(media: TrackingTitle): List<Key> {
        val movie = media.kind == TrackingKind.MOVIE
        return media.ids.filterValues { it.isNotBlank() }.map { (name, value) -> Key(movie, "id:$name", value) } +
            Key(movie, "title", SearchIdentity.title(media.title), media.year)
    }

    fun add(media: TrackingTitle, value: T) {
        val position = items.size
        items.add(Item(media, value))
        keys(media).forEach { buckets.getOrPut(it) { ArrayList() }.add(position) }
    }

    fun find(media: TrackingTitle): T? {
        var first = Int.MAX_VALUE
        for (key in keys(media)) {
            for (position in buckets[key].orEmpty()) {
                if (position >= first) break
                if (CatalogIdentity.same(items[position].media, media)) {
                    first = position
                    break
                }
            }
        }
        return items.getOrNull(first)?.value
    }

    fun findAll(media: TrackingTitle): List<T> = keys(media).flatMap { buckets[it].orEmpty() }.distinct().sorted()
        .mapNotNull { position -> items[position].takeIf { CatalogIdentity.same(it.media,media) }?.value }
}
