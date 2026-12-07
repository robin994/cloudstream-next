package com.lagradost.cloudstream3.ui.catalog

import android.view.View
import androidx.lifecycle.findViewTreeLifecycleOwner
import androidx.lifecycle.lifecycleScope
import com.lagradost.cloudstream3.metaproviders.TmdbProvider
import com.lagradost.cloudstream3.tracking.CatalogTranslation
import com.lagradost.cloudstream3.tracking.CatalogTranslationProvider
import com.lagradost.cloudstream3.tracking.TrackingKind
import com.lagradost.cloudstream3.tracking.TrackingRegistry
import com.lagradost.cloudstream3.tracking.TrackingTitle
import com.lagradost.cloudstream3.utils.DataStoreHelper
import com.lagradost.cloudstream3.utils.FillerEpisodeCheck
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext

/** Localized display metadata is separate from the canonical playback/tracking identity. */
internal object CatalogLocalization {
    private data class Key(val profile: String, val provider: CatalogTranslationProvider?, val media: TrackingTitle, val language: String)
    private data class Cached(val text: CatalogTranslation, val expires: Long)
    private val cache = object : LinkedHashMap<Key, Cached>(256, .75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Key, Cached>?) = size > 384
    }
    private val locks = Array(24) { Mutex() }
    private val requests = Semaphore(3)
    private val tmdb = TmdbProvider()

    internal fun combine(primary: CatalogTranslation?, fallback: CatalogTranslation?): CatalogTranslation = CatalogTranslation(
        primary?.title?.takeIf { it.isNotBlank() } ?: fallback?.title?.takeIf { it.isNotBlank() },
        primary?.overview?.takeIf { it.isNotBlank() } ?: fallback?.overview?.takeIf { it.isNotBlank() },
    )

    internal fun tmdbId(media: TrackingTitle): Int? {
        media.ids["tmdb"]?.toIntOrNull()?.takeIf { it > 0 }?.let { return it }
        val known = FillerEpisodeCheck.canonicalMedia(media.ids)?.ids.orEmpty()
        if (media.ids.keys.intersect(known.keys).any { media.ids[it] != known[it] }) return null
        return known["tmdb"]?.toIntOrNull()?.takeIf { it > 0 }
    }

    suspend fun resolve(profile: String, media: TrackingTitle, language: String, preferred: CatalogTranslation? = null): CatalogTranslation = withContext(Dispatchers.IO) {
        if (media.ids.isEmpty() || DataStoreHelper.currentAccount != profile) return@withContext preferred ?: CatalogTranslation(null, null)
        val provider = TrackingRegistry.active(profile) as? CatalogTranslationProvider
        val key = Key(profile, provider, media.copy(posterUrl = null), language)
        fun cached() = synchronized(cache) { cache[key]?.takeIf { it.expires > System.currentTimeMillis() }?.text }
        cached()?.let { return@withContext combine(preferred, it) }
        locks[(key.hashCode() and Int.MAX_VALUE) % locks.size].withLock {
            cached()?.let { return@withLock combine(preferred, it) }
            requests.withPermit {
                if (DataStoreHelper.currentAccount != profile || TrackingRegistry.active(profile) !== provider && provider != null) return@withPermit preferred ?: CatalogTranslation(null, null)
                val primary = preferred ?: if (provider != null) attempt { provider.translation(TrackingRegistry.identity(profile), media, language) } else null
                val fallback = if (primary?.title.isNullOrBlank() || primary?.overview.isNullOrBlank()) attempt {
                    tmdbId(media)?.let { id -> tmdb.localizedMediaText(id, media.kind == TrackingKind.MOVIE, language).let { CatalogTranslation(it.first, it.second) } }
                } else null
                val result = combine(primary, fallback)
                val ttl = if (result.title == null || result.overview == null) 120_000L else 6 * 60 * 60_000L
                synchronized(cache) { cache[key] = Cached(result, System.currentTimeMillis() + ttl) }
                result
            }
        }
    }

    internal suspend fun <T> attempt(block: suspend () -> T): T? = try { block() }
        catch (e: CancellationException) { throw e } catch (_: Exception) { null }
}

/** Only attached views request translations. Recycled cards cannot receive stale text. */
internal class CatalogTextBinding(private val view: View) : View.OnAttachStateChangeListener {
    private data class Request(val profile: String, val media: TrackingTitle, val language: String)
    private var request: Request? = null
    private var result: CatalogTranslation? = null
    private var callback: ((CatalogTranslation) -> Unit)? = null
    private var job: Job? = null
    init { view.addOnAttachStateChangeListener(this) }

    fun bind(profile: String, media: TrackingTitle?, apply: (CatalogTranslation) -> Unit) {
        val next = media?.takeIf { it.ids.isNotEmpty() }?.let { Request(profile, it.copy(posterUrl = null), view.resources.configuration.locales[0].toLanguageTag()) }
        if (next != request) { clear(); request = next }
        callback = apply
        result?.let(apply) ?: start()
    }
    private fun start() {
        val bound = request ?: return
        if (!view.isAttachedToWindow || job?.isActive == true || result != null) return
        val scope = view.findViewTreeLifecycleOwner()?.lifecycleScope ?: return
        job = scope.launch {
            val text = CatalogLocalization.resolve(bound.profile, bound.media, bound.language)
            if (request == bound && view.isAttachedToWindow && DataStoreHelper.currentAccount == bound.profile) {
                result = text
                callback?.invoke(text)
            }
        }
    }
    fun clear() { job?.cancel(); job = null; request = null; result = null; callback = null }
    override fun onViewAttachedToWindow(v: View) { start() }
    override fun onViewDetachedFromWindow(v: View) { job?.cancel(); job = null }
}
