package com.lagradost.cloudstream3.ui.catalog

import com.lagradost.cloudstream3.tracking.CatalogInfo
import com.lagradost.cloudstream3.tracking.CatalogMetadataProvider
import com.lagradost.cloudstream3.tracking.CatalogTranslation
import com.lagradost.cloudstream3.tracking.TrackingRegistry
import com.lagradost.cloudstream3.tracking.TrackingTitle
import com.lagradost.cloudstream3.utils.DataStoreHelper
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** Enrich only the displayed hero, never every poster or carousel item. */
internal object CatalogHeroPresentation {
    data class Data(val info: CatalogInfo?, val text: CatalogTranslation)
    private data class Key(val profile: String, val media: TrackingTitle, val language: String, val provider: CatalogMetadataProvider?)
    private data class Cached(val data: Data, val expires: Long)
    private val worker = Mutex()
    private val cache = object : LinkedHashMap<Key, Cached>(16,.75f,true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Key,Cached>?) = size > 16
    }

    suspend fun load(profile: String,media: TrackingTitle,language: String): Data? = withContext(Dispatchers.IO) {
        if (DataStoreHelper.currentAccount != profile || media.ids.isEmpty()) return@withContext null
        val provider = TrackingRegistry.active(profile) as? CatalogMetadataProvider
        val key = Key(profile,media.copy(posterUrl=null),language,provider)
        worker.withLock {
            cache[key]?.takeIf { it.expires > System.currentTimeMillis() }?.let { return@withLock it.data }
            if (DataStoreHelper.currentAccount != profile || (TrackingRegistry.active(profile) as? CatalogMetadataProvider) !== provider) return@withLock null
            val info = provider?.let {
                CatalogLocalization.attempt { it.details(TrackingRegistry.identity(profile),media,language) }
                    ?.takeIf { result -> CatalogIdentity.same(media,result.entry.media) }
            }
            val text = CatalogLocalization.resolve(profile,media,language,info?.let { CatalogTranslation(it.localizedTitle,it.localizedOverview) })
            val result = Data(info,text)
            cache[key] = Cached(result,System.currentTimeMillis() + if (info == null) 120_000L else 30*60_000L)
            result
        }
    }
}
