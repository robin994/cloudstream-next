package com.lagradost.cloudstream3.ui.catalog

import com.lagradost.cloudstream3.CloudStreamApp.Companion.getKey
import com.lagradost.cloudstream3.CloudStreamApp.Companion.setKey
import com.lagradost.cloudstream3.LoadResponse
import com.lagradost.cloudstream3.APIHolder
import com.lagradost.cloudstream3.AnimeLoadResponse
import com.lagradost.cloudstream3.TvSeriesLoadResponse
import com.lagradost.cloudstream3.mvvm.Resource
import com.lagradost.cloudstream3.ui.APIRepository
import com.lagradost.cloudstream3.ui.result.getId
import com.lagradost.cloudstream3.tracking.CatalogMetadataProvider
import com.lagradost.cloudstream3.tracking.CatalogEpisodeMetadataProvider
import com.lagradost.cloudstream3.tracking.TrackingRegistry
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withTimeoutOrNull
import java.util.Locale
import com.lagradost.cloudstream3.tracking.CatalogEntry
import com.lagradost.cloudstream3.tracking.TrackingKind
import com.lagradost.cloudstream3.tracking.TrackingJournal
import com.lagradost.cloudstream3.ui.result.ResultEpisode
import com.lagradost.cloudstream3.utils.DataStoreHelper

/** Keep image request headers tied to the exact source URL, never to a tracker CDN. */
internal data class ResumeImage(val url: String, val landscape: Boolean, val headers: Map<String,String>? = null)
internal data class SavedResumeArtwork(val source: List<ResumeImage> = emptyList(), val catalog: List<ResumeImage> = emptyList(), val episodes: Map<String,ResumeImage> = emptyMap())

internal object ResumeArtwork {
    private fun path(profile: String) = "$profile/next_resume_artwork"
    fun image(url: String?, landscape: Boolean, headers: Map<String,String>? = null): ResumeImage? =
        url?.trim()?.takeIf { it.startsWith("https://",true) || it.startsWith("http://",true) }?.let { ResumeImage(it,landscape,headers) }
    fun candidates(images: List<ResumeImage?>): List<ResumeImage> = images.filterNotNull().distinctBy { it.url to it.headers }
    fun get(profile: String, parent: Int?): SavedResumeArtwork = parent?.let { getKey<SavedResumeArtwork>(path(profile),it.toString()) } ?: SavedResumeArtwork()
    private fun save(profile: String, parent: Int, old: SavedResumeArtwork, updated: SavedResumeArtwork) {
        if (old != updated) setKey(path(profile),parent.toString(),updated)
    }
    @Synchronized fun rememberSource(profile: String, parent: Int, response: LoadResponse) {
        val images = candidates(listOf(image(response.backgroundPosterUrl,true,response.posterHeaders),image(response.posterUrl,false,response.posterHeaders)))
        if (images.isEmpty()) return
        val old = get(profile,parent)
        save(profile,parent,old,old.copy(source=candidates(images+old.source).take(4)))
    }
    @Synchronized fun rememberCatalog(profile: String, parent: Int, entry: CatalogEntry) {
        val images = candidates(listOf(image(entry.backdropUrl,true),image(entry.media.posterUrl,false)))
        if (images.isEmpty()) return
        val old = get(profile,parent)
        save(profile,parent,old,old.copy(catalog=candidates(images+old.catalog).take(4)))
    }
    private fun headersFor(url: String?, old: SavedResumeArtwork): Map<String,String>? {
        val host = runCatching { java.net.URI(url.orEmpty()).host }.getOrNull()
        return host?.let { name -> old.source.firstOrNull { runCatching { java.net.URI(it.url).host.equals(name,true) }.getOrDefault(false) }?.headers }
    }
    // Only active/next episodes are written, not the whole show. Keep at most eight recent images.
    @Synchronized private fun rememberEpisodeImage(profile: String, parent: Int, id: Int?, image: ResumeImage?, replace: Boolean = true) {
        if (id == null || image == null) return
        val old = get(profile,parent)
        val key = id.toString()
        if (old.episodes[key] == image || (!replace && old.episodes[key] != null)) return
        val recent = (linkedMapOf(key to image) + old.episodes.filterKeys { it != key }).entries.take(8).associate { it.toPair() }
        save(profile,parent,old,old.copy(episodes=recent))
    }
    @Synchronized fun rememberEpisode(profile: String, episode: ResultEpisode, known: ResumeImage? = null) {
        if (CatalogIdentity.kind(episode.tvType) == TrackingKind.MOVIE) return
        val original = image(episode.poster,true,headersFor(episode.poster,get(profile,episode.parentId)))
        rememberEpisodeImage(profile,episode.parentId,episode.id,known ?: original,replace=known != null)
    }
    /** Repair old history records using the exact saved title page and the optional metadata provider.
     * Never resolve video links and never search for an unrelated show on title alone. */
    suspend fun recover(profile: String, identity: String, card: DataStoreHelper.ResumeWatchingResult, provider: CatalogMetadataProvider?): Boolean {
        val parent = card.parentId ?: return false
        fun active() = DataStoreHelper.currentAccount == profile && TrackingRegistry.identity(profile) == identity
        if (!active()) return false
        val before = get(profile,parent)
        var known = TrackingJournal.media(profile,parent)
        var explicit = false
        // Older download headers dropped poster headers and background art. Reload only the saved source page.
        if (!card.isFromDownload && (before.source.isEmpty() || (before.episodes[card.id?.toString()] == null && (card.episode ?: 0) > 0) || known == null)) {
            val source = APIHolder.getApiFromNameNull(card.apiName)
            if (source != null) {
                val page = try { (withTimeoutOrNull(8_000L) { APIRepository(source).load(card.url) } as? Resource.Success)?.value }
                    catch (e: CancellationException) { throw e } catch (_: Exception) { null }
                if (!active()) return false
                if (page != null && page.getId() == parent && page.apiName == card.apiName && CatalogIdentity.kind(page.type) == CatalogIdentity.kind(card.type)) {
                    TrackingJournal.remember(profile,parent,page,known)
                    known = TrackingJournal.media(profile,parent) ?: known
                    val raw = when (page) {
                        is TvSeriesLoadResponse -> page.episodes
                        is AnimeLoadResponse -> page.episodes.values.flatten()
                        else -> emptyList()
                    }
                    val matches = raw.filter { it.season != null && it.season == card.season && it.episode == card.episode }
                    explicit = matches.isNotEmpty()
                    val posters = matches.mapNotNull { it.posterUrl }.distinct()
                    if (posters.size == 1) rememberEpisodeImage(profile,parent,card.id,image(posters.single(),true,headersFor(posters.single(),get(profile,parent))))
                }
            }
        }
        if (!active()) return false
        val target = known ?: CatalogIdentity.from(card)
        if (provider != null && target != null && (target.ids.isNotEmpty() || target.year != null) && TrackingRegistry.active(profile) === provider) {
            try {
                val lang = Locale.getDefault().language
                val metadata = withTimeoutOrNull(8_000L) {
                    if (target.ids.isNotEmpty()) provider.details(identity,target,lang)?.entry?.takeIf { CatalogIdentity.same(target,it.media) } else null
                } ?: withTimeoutOrNull(8_000L) {
                    provider.search(identity,target.title,20).filter { CatalogIdentity.same(target,it.media) }.distinctBy { it.media.ids.ifEmpty { mapOf("title" to CatalogIdentity.key(it.media)) } }.singleOrNull()
                }
                if (active() && TrackingRegistry.active(profile) === provider && metadata != null) {
                    rememberCatalog(profile,parent,metadata)
                    if (explicit && provider is CatalogEpisodeMetadataProvider && card.season != null && (card.episode ?: 0) > 0) {
                        val ep = withTimeoutOrNull(8_000L) { EpisodeMetadata.fetch(identity,provider,metadata.media,card.season,lang) }?.firstOrNull { it.episode == card.episode }
                        if (active() && TrackingRegistry.active(profile) === provider) rememberEpisodeImage(profile,parent,card.id,image(ep?.imageUrl,true))
                    }
                }
            } catch (e: CancellationException) { throw e } catch (_: Exception) { /* source and stored images remain available */ }
        }
        return active() && before != get(profile,parent)
    }
    fun images(profile: String, card: DataStoreHelper.ResumeWatchingResult, catalog: List<CatalogEntry>, cached: SavedResumeArtwork = get(profile,card.parentId)): List<ResumeImage> {
        val known = TrackingJournal.media(profile,card.parentId)
        val title = known ?: CatalogIdentity.from(card)
        val match = title?.let { media -> catalog.firstOrNull { CatalogIdentity.same(media,it.media) } }
        return candidates(listOf(card.id?.let { cached.episodes[it.toString()] }) +
            cached.catalog.filter { it.landscape } + listOf(image(match?.backdropUrl,true)) + cached.source.filter { it.landscape } +
            cached.catalog.filterNot { it.landscape } + listOf(image(match?.media?.posterUrl,false)) + cached.source.filterNot { it.landscape } +
            listOf(image(known?.posterUrl,false),image(card.posterUrl,false,card.posterHeaders)))
    }
}

/** Actual saved player progress; never fabricate a percentage for an unknown duration. */
internal data class ResumeProgress(val percent: Int, val remainingMinutes: Long) {
    companion object {
        fun from(position: Long?, duration: Long?): ResumeProgress? {
            if (position == null || duration == null || duration <= 0L) return null
            val watched = position.coerceIn(0L,duration)
            val percent = (watched.toDouble()/duration.toDouble()*100).toInt().coerceIn(0,100)
            val remaining = duration-watched
            return ResumeProgress(percent,remaining/60_000L + if (remaining%60_000L != 0L) 1L else 0L)
        }
    }
}
