package com.lagradost.cloudstream3.ui.catalog

import androidx.lifecycle.LiveData
import androidx.lifecycle.MutableLiveData
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.lagradost.cloudstream3.SearchResponse
import com.lagradost.cloudstream3.tracking.CatalogEntry
import com.lagradost.cloudstream3.tracking.CatalogProvider
import com.lagradost.cloudstream3.tracking.CatalogSection
import com.lagradost.cloudstream3.tracking.TrackingRegistry
import com.lagradost.cloudstream3.tracking.TrackingTitle
import com.lagradost.cloudstream3.tracking.TrackingProvider
import com.lagradost.cloudstream3.ui.WatchType
import com.lagradost.cloudstream3.ui.home.HomeViewModel
import com.lagradost.cloudstream3.utils.DataStoreHelper
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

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
)

class CatalogViewModel : ViewModel() {
    private val _personal = MutableLiveData(true)
    val personal: LiveData<Boolean> = _personal
    fun selectPersonal(value: Boolean) { if (_personal.value != value) _personal.value = value }
    private val _state = MutableLiveData(CatalogState())
    val state: LiveData<CatalogState> = _state
    private var provider: TrackingProvider? = null
    private var sessionProfile: String? = null
    private var generation = 0
    private var job: Job? = null
    private var localJob: Job? = null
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
            provider = active
            sessionProfile = identity
            _state.value = CatalogState(profile = profile, providerName = active?.name, connected = active != null)
        }
        refreshLocal()
        if (active == null) return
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
        _state.value = existing.copy(providerName = active.name, connected = true, loading = requested.toSet(), failures = existing.failures - requested.toSet())
        job = viewModelScope.launch {
            for (section in requested) {
                val result = try {
                    Result.success(withContext(Dispatchers.IO) {
                        val limit = if (section == CatalogSection.TRENDING) 10 else 16
                        if (selected != null) selected.catalog(identity, section, limit).take(limit)
                        else active.recommendations(identity, limit).map { CatalogEntry(it, null, null, null, null) }
                    })
                } catch (cancelled: CancellationException) { throw cancelled }
                catch (e: Exception) { Result.failure(e) }
                if (epoch != generation || TrackingRegistry.active(profile) !== active || DataStoreHelper.currentAccount != profile) return@launch
                val state = _state.value ?: return@launch
                _state.value = result.fold({ entries ->
                    fresh[section] = android.os.SystemClock.elapsedRealtime()
                    state.copy(sections = state.sections + (section to entries), loading = state.loading - section, failures = state.failures - section)
                }, {
                    // Do not retry failed endpoints on every resume. Explicit refresh is available.
                    fresh[section] = android.os.SystemClock.elapsedRealtime()
                    state.copy(loading = state.loading - section, failures = state.failures + section)
                })
            }
        }
    }

    fun refreshLocal() {
        val profile = DataStoreHelper.currentAccount
        localJob?.cancel()
        localJob = viewModelScope.launch {
            val local = withContext(Dispatchers.IO) {
                val bookmarks = DataStoreHelper.getAllWatchStateIds().orEmpty().filter {
                    DataStoreHelper.getResultWatchState(it) == WatchType.PLANTOWATCH
                }.mapNotNull { DataStoreHelper.getBookmarkedData(it) }.sortedByDescending { it.latestUpdatedTime }
                Triple(CatalogStore.list(profile), bookmarks, HomeViewModel.getResumeWatching().orEmpty())
            }
            val state = _state.value ?: return@launch
            if (state.profile != profile || DataStoreHelper.currentAccount != profile) return@launch
            _state.value = state.copy(saved = local.first, bookmarks = local.second, resume = local.third)
        }
    }
}
