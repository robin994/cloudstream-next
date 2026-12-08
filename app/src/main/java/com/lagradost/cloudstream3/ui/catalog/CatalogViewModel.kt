package com.lagradost.cloudstream3.ui.catalog

import androidx.lifecycle.LiveData
import androidx.lifecycle.MutableLiveData
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.lagradost.cloudstream3.SearchResponse
import com.lagradost.cloudstream3.APIHolder
import com.lagradost.cloudstream3.mvvm.Resource
import com.lagradost.cloudstream3.ui.APIRepository
import com.lagradost.cloudstream3.ui.result.getId
import com.lagradost.cloudstream3.tracking.CatalogEntry
import com.lagradost.cloudstream3.tracking.CatalogProvider
import com.lagradost.cloudstream3.tracking.CatalogMetadataProvider
import com.lagradost.cloudstream3.tracking.CatalogSection
import com.lagradost.cloudstream3.tracking.CatalogLibraryProvider
import com.lagradost.cloudstream3.tracking.CatalogLibrarySnapshot
import com.lagradost.cloudstream3.tracking.TrackingRegistry
import com.lagradost.cloudstream3.tracking.TrackingTitle
import com.lagradost.cloudstream3.tracking.TrackingEvent
import com.lagradost.cloudstream3.tracking.PlaybackCheckpoint
import com.lagradost.cloudstream3.tracking.PlaybackSync
import com.lagradost.cloudstream3.tracking.TrackingTaste
import com.lagradost.cloudstream3.tracking.TrackingJournal
import com.lagradost.cloudstream3.tracking.TasteJournal
import com.lagradost.cloudstream3.tracking.TrackingProvider
import com.lagradost.cloudstream3.ui.WatchType
import com.lagradost.cloudstream3.ui.home.HomeViewModel
import com.lagradost.cloudstream3.utils.DataStoreHelper
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.util.Locale

data class CatalogState(
    val profile: String = "",
    val providerName: String? = null,
    val connected: Boolean = false,
    val sections: Map<CatalogSection, List<CatalogEntry>> = emptyMap(),
    val failures: Set<CatalogSection> = emptySet(),
    val loading: Set<CatalogSection> = emptySet(),
    val saved: List<TrackingTitle> = emptyList(),
    val bookmarks: List<SearchResponse> = emptyList(),
    val resume: List<SearchResponse> = emptyList(),
    val statuses: Map<WatchType, List<SearchResponse>> = emptyMap(),
    val favorites: List<SearchResponse> = emptyList(),
    val opinions: List<TrackingTaste> = emptyList(),
    val history: List<TrackingEvent> = emptyList(),
    val remoteLibrary: CatalogLibrarySnapshot = CatalogLibrarySnapshot(),
    val cloudResume: List<PlaybackCheckpoint> = emptyList(),
    val resumeTimes: Map<Int,Long> = emptyMap(),
) {
    // Prepared on the worker before observers render this immutable snapshot.
    internal var projection: PersonalLibrary? = null
    internal var heroActions: Map<CatalogEntry, CatalogActionState> = emptyMap()
    internal var heroResume: Map<CatalogEntry, CatalogCard> = emptyMap()
}

internal data class CatalogActionState(val saved: Boolean, val reminder: Boolean) {
    fun label(entry: CatalogEntry, now: Long = System.currentTimeMillis()): Int =
        if (entry.releaseAtMs?.let { it > now } == true) {
            if (reminder) com.lagradost.cloudstream3.R.string.next_catalog_cancel_reminder else com.lagradost.cloudstream3.R.string.next_catalog_reminder
        } else if (saved) com.lagradost.cloudstream3.R.string.next_catalog_remove else com.lagradost.cloudstream3.R.string.next_catalog_save

    companion object {
        fun read(profile: String, entries: List<CatalogEntry>): Map<CatalogEntry, CatalogActionState> {
            if (entries.isEmpty()) return emptyMap()
            val saved = CatalogStore.membership(profile, entries.map { it.media })
            val now = System.currentTimeMillis()
            return entries.associateWith { entry ->
                CatalogActionState(entry.media in saved, entry.releaseAtMs?.let { it > now } == true && ReleaseReminder.isSet(profile, entry))
            }
        }
    }
}

class CatalogViewModel : ViewModel() {
    private val _personal = MutableLiveData(false)
    val personal: LiveData<Boolean> = _personal
    private var personalProfile: String? = null
    private var personalAvailable = false
    fun selectPersonal(value: Boolean) {
        val next = value && TrackingRegistry.active(DataStoreHelper.currentAccount) != null
        if (_personal.value != next) _personal.value = next
    }
    fun updatePersonalAvailability(profile: String, available: Boolean) {
        val entering = personalProfile != profile || (!personalAvailable && available)
        personalProfile = profile
        personalAvailable = available
        if (entering || !available) selectPersonal(available)
    }
    private val _state = MutableLiveData(CatalogState())
    private val _renderState = MutableLiveData(CatalogState().apply {
        projection = PersonalLibrary(this, CatalogStore.Snapshot(emptyList(), emptyList(), emptyList()))
    })
    val state: LiveData<CatalogState> = _renderState
    // Blocking JSON/preferences reads are not cooperatively cancellable. Never launch a new
    // full library projection while an earlier one is still consuming CPU and I/O.
    private val projectionRequests = Channel<CatalogState>(Channel.CONFLATED)

    private fun publish(next: CatalogState) {
        _state.value = next
        if (_renderState.value?.profile != next.profile) {
            // Never display the preceding profile while its replacement is computed.
            val empty = CatalogState(profile = next.profile, providerName = next.providerName, connected = next.connected)
            empty.projection = PersonalLibrary(empty, CatalogStore.Snapshot(emptyList(), emptyList(), emptyList()))
            _renderState.value = empty
        }
        projectionRequests.trySend(next)
    }
    private var provider: TrackingProvider? = null
    private var sessionProfile: String? = null
    private var generation = 0
    private var job: Job? = null
    private var localJob: Job? = null
    private var artworkJob: Job? = null
    private val artworkAttempts = mutableMapOf<String,Long>()
    private var listArtworkJob: Job? = null
    private val listArtworkAttempts = LinkedHashMap<String,Long>()
    private var historyJob: Job? = null
    private var remoteHistory = emptyList<TrackingEvent>()
    private var historyFetchedAt = 0L
    init {
        viewModelScope.launch { PersonalLibraryChanges.revision.collect { refreshLocal() } }
        viewModelScope.launch {
            for (next in projectionRequests) {
                val (projection, actions, resume) = try {
                    withContext(Dispatchers.IO) {
                        val library = PersonalLibrary(next)
                        val featured = next.sections[CatalogSection.TRENDING].orEmpty().take(10)
                        val resumeIndex = CatalogIdentityIndex<CatalogCard>().apply {
                            library.resume.forEach { card -> card.media(next.profile)?.let { add(it, card) } }
                        }
                        val resume = featured.mapNotNull { item -> resumeIndex.find(item.media)?.let { item to it } }.toMap()
                        Triple(library, CatalogActionState.read(next.profile, featured), resume)
                    }
                } catch (e: CancellationException) { throw e }
                catch (e: Exception) {
                    android.util.Log.w("NextCatalog", "Library projection failed: ${e.javaClass.simpleName}")
                    continue
                }
                if (_state.value === next && DataStoreHelper.currentAccount == next.profile) {
                    next.projection = projection
                    next.heroActions = actions
                    next.heroResume = resume
                    _renderState.value = next
                    recoverListArtwork(next.profile, projection.mine)
                }
            }
        }
    }
    private val fresh = mutableMapOf<CatalogSection, Long>()
    private val homeSections = listOf(CatalogSection.TRENDING, CatalogSection.WATCHLIST, CatalogSection.RECOMMENDED, CatalogSection.UPCOMING, CatalogSection.POPULAR)
    private val discoverSections = listOf(CatalogSection.TRENDING, CatalogSection.POPULAR, CatalogSection.UPCOMING, CatalogSection.ANTICIPATED)

    fun refresh(discover: Boolean = false, force: Boolean = false) {
        val profile = DataStoreHelper.currentAccount
        val identity = TrackingRegistry.identity(profile)
        val active = TrackingRegistry.active(profile)
        val selected = active as? CatalogProvider
        val changed = sessionProfile != identity || provider !== active
        if (changed) {
            generation++
            job?.cancel(); job = null
            fresh.clear()
            artworkJob?.cancel(); artworkJob = null; artworkAttempts.clear()
            listArtworkJob?.cancel(); listArtworkJob = null; listArtworkAttempts.clear()
            historyJob?.cancel(); historyJob = null; remoteHistory = emptyList(); historyFetchedAt = 0L
            CatalogStore.setRemote(profile, emptyList())
            provider = active
            sessionProfile = identity
            publish(CatalogState(profile = profile, providerName = active?.name, connected = active != null))
        }
        if (force) { artworkAttempts.clear(); listArtworkAttempts.clear() }
        PlaybackSync.request(profile)
        refreshLocal()
        if (active == null) return
        val historyNow = android.os.SystemClock.elapsedRealtime()
        if (!discover && historyJob?.isActive != true && (force || historyFetchedAt == 0L || historyNow - historyFetchedAt > 15 * 60_000L)) {
            historyJob = viewModelScope.launch {
                try {
                    val history = withContext(Dispatchers.IO) { active.history(identity, 250) }
                    if (TrackingRegistry.active(profile) === active && DataStoreHelper.currentAccount == profile) { remoteHistory = history; refreshLocal() }
                } catch (e: CancellationException) { throw e } catch (_: Exception) { /* local history remains available */ }
                finally { if (sessionProfile == identity && provider === active) historyFetchedAt = android.os.SystemClock.elapsedRealtime() }
                if (active is CatalogLibraryProvider && sessionProfile == identity && provider === active) {
                    try {
                        val library = withContext(Dispatchers.IO) { active.librarySnapshot(identity,1000) }
                        if (DataStoreHelper.currentAccount == profile && sessionProfile == identity && provider === active && TrackingRegistry.active(profile) === active)
                            _state.value?.let { if (it.remoteLibrary != library) publish(it.copy(remoteLibrary=library)) }
                    } catch (e: CancellationException) { throw e } catch (_: Exception) { /* retain local collections */ }
                }
            }
        }
        // Older tracking-only plugins can still supply personalized recommendations, but not fabricated catalogs.
        val wanted = if (selected == null) listOf(CatalogSection.RECOMMENDED) else if (discover) discoverSections else homeSections
        val now = android.os.SystemClock.elapsedRealtime()
        val pending = wanted.filter { force || fresh[it]?.let { age -> now - age < 15 * 60_000L } != true }
        if (pending.isEmpty()) return
        if (job?.isActive == true && !changed && !force) {
            // Avoid restarting calls on each profile/view event. A subsequent visit can load additional sections.
            if (_state.value?.loading?.containsAll(pending) == true) return
        }
        val existing = _state.value ?: CatalogState(profile)
        val requested = (existing.loading + pending).toList()
        job?.cancel()
        val epoch = ++generation
        publish(existing.copy(providerName = active.name, connected = true, loading = requested.toSet(), failures = existing.failures - requested.toSet()))
        job = viewModelScope.launch {
            for (section in requested) {
                val result = try {
                    Result.success(withContext(Dispatchers.IO) {
                        val limit = when(section) { CatalogSection.TRENDING -> 10; CatalogSection.WATCHLIST -> 250; else -> 16 }
                        if (selected != null) selected.catalog(identity, section, limit).take(limit)
                        else active.recommendations(identity, limit).map { CatalogEntry(it, null, null, null, null) }
                    })
                } catch (cancelled: CancellationException) { throw cancelled }
                catch (e: Exception) { Result.failure(e) }
                if (epoch != generation || TrackingRegistry.active(profile) !== active || DataStoreHelper.currentAccount != profile) return@launch
                val state = _state.value ?: return@launch
                publish(result.fold({ entries ->
                    fresh[section] = android.os.SystemClock.elapsedRealtime()
                    if (section == CatalogSection.WATCHLIST) CatalogStore.setRemote(profile, entries.map { it.media })
                    state.copy(sections = state.sections + (section to entries), loading = state.loading - section, failures = state.failures - section)
                }, {
                    // Do not retry failed endpoints on every resume. Explicit refresh is available.
                    fresh[section] = android.os.SystemClock.elapsedRealtime()
                    state.copy(loading = state.loading - section, failures = state.failures + section)
                }))
            }
        }
    }

    fun refreshLocal() {
        val profile = DataStoreHelper.currentAccount
        localJob?.cancel()
        localJob = viewModelScope.launch {
            // Several profile, bookmark and resume observers fire together on entry.
            delay(60)
            val snapshot = withContext(Dispatchers.IO) {
                val statuses = DataStoreHelper.getAllBookmarkedData().sortedByDescending { it.latestUpdatedTime }
                    .groupBy { it.id?.let(DataStoreHelper::getResultWatchState) ?: WatchType.NONE }
                val resume = HomeViewModel.getResumeWatching().orEmpty()
                val times = resume.mapNotNull { card -> card.parentId?.let { parent -> DataStoreHelper.getLastWatched(parent)?.updateTime?.let { parent to it } } }.toMap()
                CatalogState(profile = profile, saved = CatalogStore.list(profile), bookmarks = statuses[WatchType.PLANTOWATCH].orEmpty(),
                    resume = resume, statuses = statuses, cloudResume = PlaybackSync.snapshot(profile), resumeTimes = times,
                    favorites = DataStoreHelper.getAllFavorites().sortedByDescending { it.latestUpdatedTime }, opinions = TasteJournal.opinions(profile),
                    history = TrackingJournal.events(profile))
            }
            if (DataStoreHelper.currentAccount != profile) return@launch
            val state = _state.value?.takeIf { it.profile == profile } ?: CatalogState(profile)
            publish(state.copy(saved = snapshot.saved, bookmarks = snapshot.bookmarks, resume = snapshot.resume,
                statuses = snapshot.statuses, favorites = snapshot.favorites, opinions = snapshot.opinions, cloudResume = snapshot.cloudResume, resumeTimes = snapshot.resumeTimes,
                history = (snapshot.history + remoteHistory.takeIf { sessionProfile == TrackingRegistry.identity(profile) }.orEmpty()).sortedByDescending { it.watchedAtMs }))
            recoverResumeArtwork(profile,snapshot.resume.filterIsInstance<DataStoreHelper.ResumeWatchingResult>())
        }
    }

    private fun recoverResumeArtwork(profile: String, cards: List<DataStoreHelper.ResumeWatchingResult>) {
        if (artworkJob?.isActive == true || cards.isEmpty()) return
        val identity = TrackingRegistry.identity(profile)
        val metadata = TrackingRegistry.active(profile) as? CatalogMetadataProvider
        val now = android.os.SystemClock.elapsedRealtime()
        fun key(card: DataStoreHelper.ResumeWatchingResult) = "$identity:${metadata?.id}:${card.parentId}:${card.id}"
        val pending = cards.take(12).filter { card ->
            val cached = ResumeArtwork.get(profile,card.parentId)
            val incomplete = cached.source.isEmpty() || (metadata != null && cached.catalog.isEmpty()) ||
                ((card.episode ?: 0) > 0 && cached.episodes[card.id?.toString()] == null)
            incomplete && artworkAttempts[key(card)]?.let { now-it < 15*60_000L } != true
        }
        if (pending.isEmpty()) return
        artworkJob = viewModelScope.launch {
            var changed = false
            for (card in pending) {
                if (DataStoreHelper.currentAccount != profile || TrackingRegistry.identity(profile) != identity) break
                artworkAttempts[key(card)] = android.os.SystemClock.elapsedRealtime()
                val repaired = withContext(Dispatchers.IO) { ResumeArtwork.recover(profile,identity,card,metadata) }
                changed = changed || repaired
            }
            // Publish any recovered images, but don't recurse while this job is still active.
            if (changed && DataStoreHelper.currentAccount == profile && TrackingRegistry.identity(profile) == identity) {
                publish(_state.value?.takeIf { it.profile == profile }?.copy() ?: return@launch)
            }
        }
    }

    /** Repair existing saved titles without art; a missing poster is not a reason to drop a title.
     * Look up only the exact saved source or a verified catalog identity. Never request media links. */
    private fun recoverListArtwork(profile: String, cards: List<CatalogCard>) {
        if (listArtworkJob?.isActive == true || cards.isEmpty()) return
        val identity = TrackingRegistry.identity(profile)
        val metadata = TrackingRegistry.active(profile) as? CatalogMetadataProvider
        val now = android.os.SystemClock.elapsedRealtime()
        fun active() = DataStoreHelper.currentAccount == profile && TrackingRegistry.identity(profile) == identity &&
            (TrackingRegistry.active(profile) as? CatalogMetadataProvider) === metadata
        fun key(card: CatalogCard) = "$identity:${metadata?.id}:${card.key}"
        val missing = cards.asSequence().filter { card ->
            card.posterImages.none { !it.landscape } && (card.poster.isNullOrBlank() || card.posterImages.isNotEmpty()) &&
                (metadata != null || card.local != null) && listArtworkAttempts[key(card)]?.let { now-it < 15*60_000L } != true
        }.take(6).toList()
        if (missing.isEmpty()) return
        listArtworkJob = viewModelScope.launch {
            var repaired = false
            for (card in missing) {
                if (!active()) break
                listArtworkAttempts[key(card)] = android.os.SystemClock.elapsedRealtime()
                while (listArtworkAttempts.size > 256) listArtworkAttempts.remove(listArtworkAttempts.keys.first())
                val changed = withContext(Dispatchers.IO) {
                    var target = card.media(profile)
                    var updated = false
                    val local = card.local
                    val source = local?.let { APIHolder.getApiFromNameNull(it.apiName) }
                    if (local != null && local.id != null && source != null) {
                        val page = try { (withTimeoutOrNull(8_000L) { APIRepository(source).load(local.url) } as? Resource.Success)?.value }
                            catch (e: CancellationException) { throw e } catch (_: Exception) { null }
                        if (page != null && active() && page.getId() == local.id && page.apiName == local.apiName && CatalogIdentity.kind(page.type) == CatalogIdentity.kind(local.type)) {
                            val before = ResumeArtwork.get(profile,local.id)
                            TrackingJournal.remember(profile,page.getId(),page,target)
                            target = TrackingJournal.media(profile,page.getId()) ?: target
                            updated = before != ResumeArtwork.get(profile,local.id)
                        }
                    }
                    val media = target
                    if (active() && metadata != null && media != null && (media.ids.isNotEmpty() || media.year != null)) {
                        try {
                            val found = withTimeoutOrNull(8_000L) { metadata.details(identity,media,Locale.getDefault().language)?.entry }
                                ?.takeIf { CatalogIdentity.same(media,it.media) }
                                ?: withTimeoutOrNull(8_000L) {
                                    metadata.search(identity,media.title,20).filter { CatalogIdentity.same(media,it.media) }
                                        .distinctBy { it.media.ids.ifEmpty { mapOf("title" to CatalogIdentity.key(it.media)) } }.singleOrNull()
                                }
                            if (found != null && active()) updated = CatalogStore.rememberArtwork(profile,media,found) || updated
                        } catch (e: CancellationException) { throw e } catch (_: Exception) { /* Keep existing saved metadata. */ }
                    }
                    updated
                }
                repaired = repaired || changed
            }
            if (repaired && active()) publish(_state.value?.takeIf { it.profile == profile }?.copy() ?: return@launch)
        }
    }
}
