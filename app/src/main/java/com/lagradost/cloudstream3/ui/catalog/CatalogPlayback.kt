package com.lagradost.cloudstream3.ui.catalog

import android.content.Context
import com.lagradost.cloudstream3.APIHolder
import com.lagradost.cloudstream3.AnimeLoadResponse
import com.lagradost.cloudstream3.CloudStreamApp.Companion.getKey
import com.lagradost.cloudstream3.CloudStreamApp.Companion.setKey
import com.lagradost.cloudstream3.DubStatus
import com.lagradost.cloudstream3.Episode
import com.lagradost.cloudstream3.LoadResponse
import com.lagradost.cloudstream3.LoadResponse.Companion.getImdbId
import com.lagradost.cloudstream3.LoadResponse.Companion.getTMDbId
import com.lagradost.cloudstream3.LoadResponse.Companion.getMalId
import com.lagradost.cloudstream3.LoadResponse.Companion.getAniListId
import com.lagradost.cloudstream3.MainAPI
import com.lagradost.cloudstream3.syncproviders.SyncIdName
import kotlinx.coroutines.withTimeoutOrNull
import com.lagradost.cloudstream3.MovieLoadResponse
import com.lagradost.cloudstream3.ProviderType
import com.lagradost.cloudstream3.TvSeriesLoadResponse
import com.lagradost.cloudstream3.mvvm.Resource
import com.lagradost.cloudstream3.tracking.TrackingKind
import com.lagradost.cloudstream3.tracking.TrackingTitle
import com.lagradost.cloudstream3.tracking.TrackingRegistry
import com.lagradost.cloudstream3.ui.APIRepository
import com.lagradost.cloudstream3.ui.player.RepoLinkGenerator
import com.lagradost.cloudstream3.ui.player.SubtitleData
import com.lagradost.cloudstream3.ui.player.VideoLink
import com.lagradost.cloudstream3.ui.result.ResultEpisode
import com.lagradost.cloudstream3.ui.result.buildResultEpisode
import com.lagradost.cloudstream3.ui.result.getId
import com.lagradost.cloudstream3.ui.search.SearchIdentity
import com.lagradost.cloudstream3.utils.AppContextUtils.getApiSettings
import com.lagradost.cloudstream3.utils.AppContextUtils.getApiDubstatusSettings
import com.lagradost.cloudstream3.utils.DataStoreHelper
import com.lagradost.cloudstream3.utils.ExtractorLinkType
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.concurrent.ConcurrentHashMap

/** Per-profile source preference; independent of the catalog/tracking service. */
object CatalogPlaybackPreferences {
    private fun key(profile: String) = "$profile/next_catalog_primary_source"
    fun primary(profile: String = DataStoreHelper.currentAccount): String? = getKey<String>(key(profile))?.takeIf { it.isNotBlank() }
    fun setPrimary(profile: String, name: String?) { setKey(key(profile), name.orEmpty()) }
    fun eligible(context: Context): List<MainAPI> {
        val allowed = context.getApiSettings()
        return APIHolder.apis.withLock { APIHolder.apis.toList() }
            .filter { it.providerType == ProviderType.DirectProvider && it.name in allowed && it.supportedTypes.any { type -> CatalogIdentity.kind(type) != null } }
            .distinctBy { it.name }
    }
    fun order(names: List<String>, primary: String?, pinned: List<String>): List<String> {
        val available = names.toSet()
        return (listOfNotNull(primary) + pinned + names.sortedWith(String.CASE_INSENSITIVE_ORDER)).distinct().filter { it in available }
    }
}

data class CatalogCoordinates(val season: Int = 1, val episode: Int = 1, val audio: DubStatus? = null)
data class CatalogEpisodeHint(val titles: List<String> = emptyList(), val aired: Long? = null)
/** A provider-native saved episode identity, valid only for the original loaded page. */
data class CatalogNativeResume(val parentId: Int, val episodeId: Int, val season: Int?, val episode: Int?) {
    fun agreesWith(item: ResultEpisode): Boolean = (season == null || season == (item.season ?: 1)) &&
        (episode == null || episode == item.episode)
}

data class CatalogResolved(val page: LoadResponse, val episodes: List<ResultEpisode>, val selectedIndex: Int, val audio: DubStatus)

/** Resolve title identity before using provider-specific episode data. */
object CatalogPlaybackMatch {
    fun title(target: TrackingTitle, page: LoadResponse, searchYear: Int?, aliases: List<String> = emptyList(), fromIdLookup: Boolean = false): Boolean {
        if (page.comingSoon || !CatalogIdentity.compatible(target.kind, CatalogIdentity.kind(page.type))) return false
        val actualIds = buildMap {
            page.getImdbId()?.let { put("imdb", it) }
            page.getTMDbId()?.let { put("tmdb", it) }
            page.getMalId()?.takeIf { it.isNotBlank() }?.let { put("mal", it) }
            page.getAniListId()?.takeIf { it.isNotBlank() }?.let { put("anilist", it) }
            for (id in listOf("imdb", "tmdb", "tvdb", "trakt")) page.syncData[id]?.takeIf { it.isNotBlank() && it != "null" }?.let { putIfAbsent(id, it) }
        }
        val shared = target.ids.keys.intersect(actualIds.keys).filter { !target.ids[it].isNullOrBlank() }
        if (shared.any { target.ids[it] != actualIds[it] }) return false
        if (shared.isNotEmpty()) return true
        val year = page.year?.takeIf { it > 0 } ?: searchYear
        if (year != null && target.year != null && year != target.year) return false
        // The extension explicitly supports a typed external-ID lookup; still reject known contradictions.
        if (fromIdLookup) return true
        if (!CatalogIdentity.matchesTitle(page.name, listOf(target.title) + aliases)) return false
        return target.year == null || year == target.year
    }

    fun coordinate(expected: CatalogCoordinates, season: Int?, episode: Int, audio: DubStatus): Boolean =
        expected.season == (season ?: 1) && expected.episode == episode && (expected.audio == null || expected.audio == audio)

    /** The native display and player use the same ordering as the legacy result page. */
    internal fun nativeNumbered(page: LoadResponse, raw: List<Episode>): List<Pair<Episode,Int>> {
        val ordered = if (page is TvSeriesLoadResponse) raw.sortedBy { (it.season?.times(10_000) ?: 0) + (it.episode ?: 0) } else raw
        return ordered.mapIndexed { index, episode -> episode to (episode.episode ?: index+1) }
    }

    fun episodes(page: LoadResponse, target: TrackingTitle, coordinates: CatalogCoordinates, preferredAudio: Set<DubStatus>,
                 fillerCoordinates: Set<Pair<Int,Int>> = emptySet(), nativeNumbering: Boolean = false, nativeResume: CatalogNativeResume? = null): CatalogResolved? {
        val mainId = page.getId()
        if (nativeResume != null && nativeResume.parentId != mainId) return null
        if (target.kind == TrackingKind.MOVIE) {
            val movie = page as? MovieLoadResponse ?: return null
            if (movie.dataUrl.isBlank()) return null
            return CatalogResolved(page, listOf(buildResultEpisode(page.name, page.name, page.posterUrl, 0,
                data = movie.dataUrl, apiName = page.apiName, id = mainId, index = 0, tvType = page.type, parentId = mainId)), 0, DubStatus.None)
        }
        fun build(raw: List<Episode>, audio: DubStatus): List<ResultEpisode> {
            val series = page as? TvSeriesLoadResponse
            val anime = page as? AnimeLoadResponse
            val seasonNames = series?.seasonNames ?: anime?.seasonNames
            val noNumbering = raw.all { it.episode == null && it.season == null }
            // Positional IDs are safe only within the exact native page (legacy local history).
            // Never use inferred numbers to match two different regional catalogs.
            val native = nativeNumbering || nativeResume != null
            return nativeNumbered(page,raw).mapIndexedNotNull { index, (ep,number) ->
                if (ep.episode == null && !native && !noNumbering) return@mapIndexedNotNull null
                if (ep.data.isBlank() || number < 0 || (!native && number == 0)) return@mapIndexedNotNull null
                val season = seasonNames?.firstOrNull { it.season == ep.season }
                val id = if (anime != null) mainId + number + audio.id * 1_000_000 + (ep.season?.times(10_000) ?: 0)
                    else mainId + (ep.season?.times(100_000) ?: 0) + number + 1
                val total = ep.season?.let { s -> (page as? com.lagradost.cloudstream3.EpisodeResponse)?.getTotalEpisodeIndex(number, s) }
                val filler = AnimeEpisodeIdentity.sourceFiller(ep.name) || (ep.episode != null && ((ep.season ?: 1) to number) in fillerCoordinates)
                buildResultEpisode(page.name, AnimeEpisodeIdentity.displayName(ep.name), ep.posterUrl, number, ep.season, season?.displaySeason ?: ep.season,
                    ep.data, page.apiName, id, index, ep.score, ep.description, filler.takeIf { anime != null }, page.type, mainId, total,
                    ep.date, ep.runTime, season)
            }.groupBy { (it.season ?: 1) to it.episode }.values.mapNotNull { it.singleOrNull() }
                .sortedWith(compareBy({ it.season ?: 1 }, { it.episode }))
        }
        val variants = when (page) {
            is AnimeLoadResponse -> page.episodes.entries.sortedWith(compareBy({ if (it.key in preferredAudio) 0 else 1 }, { if (it.key == DubStatus.Subbed) 0 else 1 }, { it.key.name })).map { it.key to it.value }
            is TvSeriesLoadResponse -> listOf(DubStatus.None to page.episodes)
            else -> emptyList()
        }
        // The saved ID includes the source's audio variant. A stale preference must not hide it.
        val lists = variants.map { (audio,raw) -> audio to build(raw,audio) }
        if (nativeResume != null) {
            val exact = lists.flatMap { (audio,list) -> list.mapIndexedNotNull { index,item ->
                if (item.id == nativeResume.episodeId) CatalogResolved(page,list,index,audio) else null
            } }
            if (exact.isNotEmpty()) return exact.singleOrNull()?.takeIf { nativeResume.agreesWith(it.episodes[it.selectedIndex]) }
            // Missing/renumbered IDs may use the saved explicit coordinate, but never default to E1.
            if (nativeResume.episode == null) return null
        }
        for ((audio, list) in lists) {
            if (coordinates.audio != null && coordinates.audio != audio) continue
            val index = list.indexOfFirst { coordinate(coordinates, it.season, it.episode, audio) }
            if (index >= 0) return CatalogResolved(page, list, index, audio)
        }
        return null
    }
}

/** Search/load happens only as part of Play. A successful response is retained for this playback session. */
class CatalogResolver(context: Context, val target: TrackingTitle, private val aliases: List<String> = emptyList(), private val knownPage: LoadResponse? = null, private val knownFillers: Set<Pair<Int,Int>> = emptySet(), private val trackerEpisodeHint: CatalogEpisodeHint = CatalogEpisodeHint()) {
    private val profile = DataStoreHelper.currentAccount
    private val identity = TrackingRegistry.identity(profile)
    private val context = context.applicationContext
    private val eligible = (CatalogPlaybackPreferences.eligible(context) + listOfNotNull(knownPage?.apiName?.let(APIHolder::getApiFromNameNull)))
        .distinctBy { it.name }.filter { api -> api.supportedTypes.any { CatalogIdentity.compatible(target.kind, CatalogIdentity.kind(it)) } || api.name == knownPage?.apiName }
    val names = CatalogPlaybackPreferences.order(eligible.map { it.name }, knownPage?.apiName ?: CatalogPlaybackPreferences.primary(profile), DataStoreHelper.pinnedProviders.reversedArray().toList())
    private val audio = context.getApiDubstatusSettings()
    private val pages = mutableMapOf<String, List<LoadResponse>>().apply { knownPage?.takeUnless { it.comingSoon }?.let { put(it.apiName, listOf(it)) } }
    private val episodeOrders = mutableMapOf<String, EpisodeTitleCatalog.AnimeResult>()
    private suspend fun order(page: AnimeLoadResponse): EpisodeTitleCatalog.AnimeResult {
        val key = "${page.apiName}:${page.uniqueUrl}"
        return episodeOrders[key] ?: EpisodeTitleCatalog.anime(page, EpisodeTitleCatalog.localMetadata(page)).also {
            if (it.records.isNotEmpty()) episodeOrders[key] = it
        }
    }
    private suspend fun verifiedTitle(page: LoadResponse, year: Int?, fromIdLookup: Boolean = false): Boolean {
        if (CatalogPlaybackMatch.title(target,page,year,aliases,fromIdLookup)) return true
        // The source may have a MAL ID while the tracker only has TVDB/IMDb IDs.
        // Verify a cross-catalog identity, not a fuzzy match or an arbitrary URL.
        if (page !is AnimeLoadResponse || page.comingSoon || !CatalogIdentity.compatible(target.kind,CatalogIdentity.kind(page.type))) return false
        if (!CatalogIdentity.matchesTitle(page.name,listOf(target.title)+aliases)) return false
        if (target.year != null && page.year != null && target.year != page.year) return false
        val ids = order(page).seriesIds
        val shared = target.ids.keys.intersect(ids.keys)
        return shared.isNotEmpty() && shared.all { target.ids[it] == ids[it] }
    }
    fun active(): Boolean = DataStoreHelper.currentAccount == profile && getKey<String>("$profile/next_tracking_identity") == identity
    private fun available(name: String): MainAPI? = APIHolder.getApiFromNameNull(name)?.takeIf { api ->
        active() && eligible.any { it === api } && (api.name == knownPage?.apiName || CatalogPlaybackPreferences.eligible(context).any { it === api })
    }
    suspend fun resolve(index: Int, coordinates: CatalogCoordinates, origin: LoadResponse? = knownPage, hint: CatalogEpisodeHint = trackerEpisodeHint, nativeResume: CatalogNativeResume? = null): CatalogResolved? {
        currentCoroutineContext().ensureActive()
        val name = names.getOrNull(index) ?: return null
        val api = available(name) ?: return null
        val candidatesForSource = pages[name] ?: run {
            val repo = APIRepository(api)
            // Prefer a source's advertised typed ID lookup. Never construct or guess provider URLs.
            val idLookups = listOf("imdb" to SyncIdName.Imdb, "trakt" to SyncIdName.Trakt,
                "anilist" to SyncIdName.Anilist, "mal" to SyncIdName.MyAnimeList, "kitsu" to SyncIdName.Kitsu)
            var direct: LoadResponse? = null
            for ((key, type) in idLookups) {
                val id = target.ids[key]?.takeIf { it.isNotBlank() && it != "null" } ?: continue
                if (type !in api.supportedSyncNames) continue
                val url = try { withTimeoutOrNull(8_000L) { api.getLoadUrl(type, id) } }
                    catch (e: CancellationException) { throw e } catch (_: Exception) { null }
                currentCoroutineContext().ensureActive()
                if (!active()) return null
                if (url.isNullOrBlank()) continue
                val loaded = repo.load(url)
                currentCoroutineContext().ensureActive()
                if (!active()) return null
                if (loaded is Resource.Success && loaded.value.apiName == name && verifiedTitle(loaded.value, null, fromIdLookup = true)) {
                    direct = loaded.value; break
                }
            }
            val matches = direct?.let(::listOf) ?: run {
                val seen = mutableSetOf<String>()
                var accepted = emptyList<LoadResponse>()
                // Try canonical and official translated titles, then punctuation-normalized spelling.
                for (query in CatalogIdentity.queryVariants(target.title, aliases)) {
                    if (!active()) return null
                    val found = mutableListOf<com.lagradost.cloudstream3.SearchResponse>()
                    for (pageNumber in 1..2) {
                        val search = repo.search(query, pageNumber)
                        currentCoroutineContext().ensureActive()
                        if (!active()) return null
                        if (search !is Resource.Success) break
                        found.addAll(search.value.items.filter { it.apiName == name && CatalogIdentity.candidate(target, it, aliases) })
                        if (found.isNotEmpty() || !search.value.hasNext) break
                    }
                    val candidates = found.distinctBy { it.url }
                    if (candidates.isEmpty() || candidates.size > 5) continue
                    val verified = mutableListOf<LoadResponse>()
                    for (candidate in candidates) {
                        if (!seen.add(candidate.url)) continue
                        val loaded = repo.load(candidate.url)
                        currentCoroutineContext().ensureActive()
                        if (!active()) return null
                        if (loaded is Resource.Success && loaded.value.apiName == name && verifiedTitle(loaded.value, SearchIdentity.year(candidate))) verified.add(loaded.value)
                    }
                    val matches = verified.distinctBy { it.uniqueUrl }
                    // A provider can expose separate audio catalogs for the same
                    // anime. Retain them until the episode and audio are checked.
                    if (matches.isNotEmpty()) { accepted = matches; break }
                }
                accepted.takeIf { it.isNotEmpty() } ?: return null
            }
            pages[name] = matches
            matches
        }
        currentCoroutineContext().ensureActive()
        if (available(name) == null) return null
        if (candidatesForSource.size > 1 && candidatesForSource.any { it !is AnimeLoadResponse }) return null
        val results = candidatesForSource.mapNotNull { page -> resolvePage(page,coordinates,origin,hint,nativeResume) }
        if (available(name) == null) return null
        if (results.size <= 1) return results.singleOrNull()
        // Prefer the actual originating page when the player advances. For a
        // tracker selection, distinct verified audio variants may share a series,
        // but two editions with the same audio remain ambiguous.
        results.singleOrNull { origin != null && it.page.apiName == origin.apiName && it.page.uniqueUrl == origin.uniqueUrl }?.let { return it }
        val preferred = results.filter { it.audio in audio }.ifEmpty { results }
        val subbed = preferred.filter { it.audio == DubStatus.Subbed }
        return (subbed.ifEmpty { preferred }).singleOrNull()
    }

    private suspend fun resolvePage(page: LoadResponse, coordinates: CatalogCoordinates, origin: LoadResponse?, hint: CatalogEpisodeHint, nativeResume: CatalogNativeResume?): CatalogResolved? {
        val samePage = origin != null && origin.apiName == page.apiName && origin.uniqueUrl == page.uniqueUrl
        val saved = nativeResume?.takeIf { samePage && it.parentId == page.getId() }
        if (target.kind == TrackingKind.MOVIE || page !is AnimeLoadResponse) {
            // A native anime episode must not be interpreted as a different series' season-relative episode.
            if (origin is AnimeLoadResponse && page !is AnimeLoadResponse && target.kind != TrackingKind.MOVIE) return null
            return CatalogPlaybackMatch.episodes(page,target,coordinates,audio,nativeNumbering=samePage,nativeResume=saved)
        }
        if (samePage) {
            val fillers = (if (page === knownPage) knownFillers else emptySet()) + AnimeEpisodeIdentity.fillers(page,allowNetwork=false)
            return CatalogPlaybackMatch.episodes(page,target,coordinates,audio,fillers,nativeNumbering=true,nativeResume=saved)
        }
        val destination = order(page)
        val canonical = if (origin is AnimeLoadResponse) {
            val source = order(origin)
            val shared = source.seriesIds.keys.intersect(destination.seriesIds.keys)
            if (shared.isEmpty() || shared.any { source.seriesIds[it] != destination.seriesIds[it] }) return null
            source.matches[coordinates.season to coordinates.episode]?.record
        } else if (origin == null) EpisodeTitleCatalog.trackerRecord(destination,target,coordinates,hint) else null
        val native = canonical?.let { EpisodeTitleCatalog.sourceCoordinate(destination,it,coordinates.audio) } ?: return null
        val fillers = AnimeEpisodeIdentity.fillers(page,allowNetwork=false,resolved=destination.identity)
        return CatalogPlaybackMatch.episodes(page,target,native,audio,fillers)
    }

    suspend fun first(coordinates: CatalogCoordinates, nativeResume: CatalogNativeResume? = null, checking: (String) -> Unit): Pair<Int, CatalogResolved>? {
        for (index in names.indices) {
            if (!active()) return null
            checking(names[index])
            val resolved = try { resolve(index, coordinates, nativeResume=nativeResume) } catch (e: CancellationException) { throw e } catch (_: Exception) { null }
            if (resolved != null) return index to resolved
            // Without a known episode number an opaque source ID cannot be mapped to another provider.
            if (nativeResume != null && nativeResume.episode == null) return null
        }
        return null
    }
}

/** One ordered cursor per canonical episode; monotonic fallback, never replays an exhausted source. */
class CatalogFallbackCursor(private val first: Int, private val count: Int, private val firstOffset: Int = 0) {
    private val offsets = ConcurrentHashMap<Int, Int>()
    fun index(offset: Int) = offsets[offset] ?: if (offset == firstOffset) first else 0
    fun hasNext(offset: Int) = index(offset) + 1 < count
    fun advance(offset: Int): Boolean = synchronized(this) {
        if (!hasNext(offset)) false else { offsets[offset] = index(offset) + 1; true }
    }
    fun exhaust(offset: Int) { offsets[offset] = count }
}

/** The original player still sees real ResultEpisode objects and the canonical provider metadata.
 * Sources are tried one at a time; links and subtitles from different providers are never mixed. */
class CatalogPlaybackGenerator(
    private val resolver: CatalogResolver,
    private val initialSource: Int,
    private val initial: CatalogResolved,
) : RepoLinkGenerator(initial.episodes, initial.page) {
    override val hasCache = false // prevent competing preload requests; RepoLinkGenerator still caches individual extractions
    override val canSkipLoading = false
    private val cursor = CatalogFallbackCursor(initialSource, resolver.names.size, initial.selectedIndex)
    private val lock = Mutex()
    fun hasNextProvider(offset: Int): Boolean = resolver.active() && cursor.hasNext(offset)
    fun nextProvider(offset: Int): Boolean = resolver.active() && cursor.advance(offset)

    override suspend fun generateLinks(clearCache: Boolean, sourceTypes: Set<ExtractorLinkType>, callback: (VideoLink) -> Unit,
        subtitleCallback: (SubtitleData) -> Unit, offset: Int, isCasting: Boolean): Boolean = lock.withLock {
        val canonical = videos.getOrNull(offset) ?: return@withLock false
        val coordinate = CatalogCoordinates(canonical.season ?: 1, canonical.episode, initial.audio)
        while (resolver.active() && cursor.index(offset) < resolver.names.size) {
            currentCoroutineContext().ensureActive()
            val index = cursor.index(offset)
            val result = try {
                resolver.resolve(index, coordinate, origin = initial.page)
            } catch (cancelled: CancellationException) { throw cancelled } catch (_: Exception) { null }
            val episode = result?.episodes?.getOrNull(result.selectedIndex)
            if (result != null && episode != null) {
                val links = ConcurrentHashMap.newKeySet<VideoLink>()
                val subtitles = ConcurrentHashMap.newKeySet<SubtitleData>()
                try {
                    RepoLinkGenerator(listOf(episode), result.page).generateLinks(clearCache, sourceTypes,
                        { link -> if (!link.first?.url.isNullOrBlank() || link.second != null) links.add(link) }, { subtitles.add(it) }, 0, isCasting)
                } catch (cancelled: CancellationException) { throw cancelled } catch (_: Exception) { /* try next source */ }
                currentCoroutineContext().ensureActive()
                if (!resolver.active()) return@withLock false
                if (links.isNotEmpty()) {
                    subtitles.forEach(subtitleCallback); links.forEach(callback)
                    return@withLock true
                }
            }
            if (!cursor.advance(offset)) { cursor.exhaust(offset); break }
        }
        false
    }
}
