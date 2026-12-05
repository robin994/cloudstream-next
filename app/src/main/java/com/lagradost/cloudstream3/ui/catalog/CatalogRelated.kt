package com.lagradost.cloudstream3.ui.catalog

import com.lagradost.cloudstream3.tracking.CatalogEntry
import com.lagradost.cloudstream3.tracking.CatalogFranchiseProvider
import com.lagradost.cloudstream3.tracking.CatalogRelatedProvider
import com.lagradost.cloudstream3.tracking.CatalogRelatedSections
import com.lagradost.cloudstream3.tracking.TrackingTitle
import java.util.Calendar
import java.util.Locale
import java.util.TimeZone

internal object CatalogRelated {
    const val LIMIT = 18
    private data class Key(val identity: String, val provider: CatalogRelatedProvider, val media: TrackingTitle)
    private data class Value(val entries: CatalogRelatedSections, val expires: Long)
    private val cache = object : LinkedHashMap<Key,Value>(32,.75f,true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Key,Value>?) = size > 32
    }

    private fun releaseOrder(entry: CatalogEntry): Long = entry.releaseAtMs ?: entry.media.year?.takeIf { it in 1..9999 }?.let { year ->
        // A year-only date sorts after precise dates within that year.
        Calendar.getInstance(TimeZone.getTimeZone("UTC")).apply { clear(); set(year,Calendar.DECEMBER,31,23,59,59) }.timeInMillis
    } ?: Long.MAX_VALUE

    fun separate(media: TrackingTitle, entries: CatalogRelatedSections): CatalogRelatedSections {
        val ordered = entries.franchise.sortedWith(compareBy<CatalogEntry> { releaseOrder(it) }
            .thenBy { it.media.title.lowercase(Locale.ROOT) })
        val franchise = filter(media,ordered)
        val recommendations = filter(media,entries.recommendations.filterNot { row ->
            franchise.any { CatalogIdentity.same(it.media,row.media) }
        })
        return CatalogRelatedSections(franchise,recommendations)
    }

    fun filter(media: TrackingTitle, entries: List<CatalogEntry>): List<CatalogEntry> {
        val result = mutableListOf<CatalogEntry>()
        for (entry in entries) {
            val other = entry.media
            if (other.title.isBlank() || CatalogIdentity.normalizedTitle(other.title).isBlank() || other.ids.values.none { it.isNotBlank() }) continue
            if (CatalogIdentity.same(media,other) || result.any { CatalogIdentity.same(it.media,other) }) continue
            result += entry
            if (result.size >= LIMIT) break
        }
        return result
    }

    /** A failed request is never cached as an empty result. */
    fun fetch(identity: String, provider: CatalogRelatedProvider, media: TrackingTitle): CatalogRelatedSections {
        val key = Key(identity,provider,media.copy(posterUrl=null))
        val now = System.currentTimeMillis()
        synchronized(cache) { cache[key]?.takeIf { it.expires > now }?.let { return it.entries } }
        val entries = if (provider is CatalogFranchiseProvider) provider.relatedSections(identity,media,LIMIT)
            else CatalogRelatedSections(emptyList(),provider.related(identity,media,LIMIT))
        val result = separate(media,entries)
        synchronized(cache) { cache[key] = Value(result,now + if (result.franchise.isEmpty() && result.recommendations.isEmpty()) 60_000L else 30*60_000L) }
        return result
    }
}
