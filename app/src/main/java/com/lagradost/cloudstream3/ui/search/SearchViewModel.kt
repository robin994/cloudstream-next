package com.lagradost.cloudstream3.ui.search

import androidx.lifecycle.LiveData
import androidx.lifecycle.MutableLiveData
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.lagradost.cloudstream3.APIHolder.apis
import com.lagradost.cloudstream3.CloudStreamApp.Companion.getKey
import com.lagradost.cloudstream3.CloudStreamApp.Companion.getKeys
import com.lagradost.cloudstream3.CloudStreamApp.Companion.setKey
import com.lagradost.cloudstream3.HomePageList
import com.lagradost.cloudstream3.SearchResponse
import com.lagradost.cloudstream3.TvType
import com.lagradost.cloudstream3.tracking.CatalogEntry
import com.lagradost.cloudstream3.tracking.CatalogMetadataProvider
import com.lagradost.cloudstream3.tracking.TrackingRegistry
import com.lagradost.cloudstream3.ui.catalog.CatalogIdentity
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import com.lagradost.cloudstream3.amap
import com.lagradost.cloudstream3.mvvm.Resource
import com.lagradost.cloudstream3.mvvm.debugAssert
import com.lagradost.cloudstream3.mvvm.debugWarning
import com.lagradost.cloudstream3.mvvm.launchSafe
import com.lagradost.cloudstream3.ui.APIRepository
import com.lagradost.cloudstream3.ui.home.HomeViewModel
import com.lagradost.cloudstream3.ui.next.BrowseFilter
import com.lagradost.cloudstream3.utils.Coroutines.ioSafe
import com.lagradost.cloudstream3.utils.DataStoreHelper.currentAccount
import com.lagradost.cloudstream3.utils.DataStoreHelper.pinnedProviders
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.currentCoroutineContext
import java.util.concurrent.ConcurrentHashMap


data class ExpandableSearchList(
    var list: List<SearchResponse>, var currentPage: Int, var hasNext: Boolean,
)

data class CatalogSearchState(val query: String = "", val provider: String? = null, val items: List<CatalogEntry> = emptyList(), val loading: Boolean = false, val failed: Boolean = false)
data class SourceSearchState(val query: String = "", val total: Int = 0, val finished: Int = 0, val failures: Int = 0)

const val SEARCH_HISTORY_KEY = "search_history"

/** Limit source fan-out, including pagination and overlapping cancelled queries. */
internal class SourceSearchGate(maxConcurrent: Int = 4) {
    private val permits = Semaphore(maxConcurrent)
    suspend fun <T> run(block: suspend () -> T): T = permits.withPermit {
        currentCoroutineContext().ensureActive()
        block()
    }
}

class SearchViewModel : ViewModel() {
    private val _searchResponse: MutableLiveData<Resource<ExpandableSearchList>> =
        MutableLiveData()
    val searchResponse: LiveData<Resource<ExpandableSearchList>> get() = _searchResponse

    private val _currentSearch: MutableLiveData<Map<String, ExpandableSearchList>> =
        MutableLiveData()
    val currentSearch: LiveData<Map<String, ExpandableSearchList>> get() = _currentSearch

    private val _currentHistory: MutableLiveData<List<SearchHistoryItem>> = MutableLiveData()
    val currentHistory: LiveData<List<SearchHistoryItem>> get() = _currentHistory

    private val _searchSuggestions: MutableLiveData<List<String>> = MutableLiveData()
    val searchSuggestions: LiveData<List<String>> get() = _searchSuggestions

    private var suggestionJob: Job? = null

    private val _catalogSearch = MutableLiveData(CatalogSearchState())
    val catalogSearch: LiveData<CatalogSearchState> = _catalogSearch
    private val _sourceSearch = MutableLiveData(SourceSearchState())
    val sourceSearch: LiveData<SourceSearchState> = _sourceSearch
    private var catalogJob: Job? = null
    private val metadataCache = LinkedHashMap<String, Pair<Long, List<CatalogEntry>>>(16, .75f, true)
    private var activeTypes: Set<TvType> = emptySet()
    private var currentProviders: Set<String> = emptySet()
    private var activeCatalog = false
    private var searchProfile: String? = null
    @Volatile private var repos = apis.withLock { apis.map { APIRepository(it) } }

    fun clearSearch() {
        onGoingSearch?.cancel()
        catalogJob?.cancel()
        synchronized(searchStateLock) {
            currentSearchIndex++
            lastQuery = null
            _catalogSearch.postValue(CatalogSearchState())
            _sourceSearch.postValue(SourceSearchState())
            expandableSearches.clear()
            _searchResponse.postValue(Resource.Success(ExpandableSearchList(emptyList(), 0, false)))
            _currentSearch.postValue(emptyMap())
        }
    }

    @Volatile var lastQuery: String? = null

    /** Save which providers can searched again and which search result page they are on.
     * Maps provider name to search list.
     * @see [HomeViewModel.expandable] */
    private val expandableSearches: MutableMap<String, ExpandableSearchList> = mutableMapOf()

    private val searchStateLock = Any()
    @Volatile private var currentSearchIndex = 0

    // LiveData must receive immutable snapshots; provider queries complete on different IO threads.
    private fun snapshotSearches() = expandableSearches.mapValues { (_, data) -> data.copy(list = data.list.toList()) }

    private var onGoingSearch: Job? = null
    private val sourceRequests = SourceSearchGate()

    fun reloadRepos() {
        repos = apis.withLock { apis.map { APIRepository(it) } }
    }

    fun searchAndCancel(
        query: String,
        providersActive: Set<String> = setOf(),
        ignoreSettings: Boolean = false,
        isQuickSearch: Boolean = false,
        browseFilter: BrowseFilter = BrowseFilter(),
        strictProviders: Boolean = false,
        includeCatalog: Boolean = false,
        types: Set<TvType> = emptySet(),
        saveHistory: Boolean = true,
    ) {
        // Refresh the registry at submission: extension loading may finish after this ViewModel is created.
        reloadRepos()
        if (saveHistory && query.length >= 2 && !isQuickSearch) rememberQuery(query)
        onGoingSearch?.cancel()
        catalogJob?.cancel()
        val index = synchronized(searchStateLock) {
            currentSearchIndex++
            lastQuery = query
            searchProfile = currentAccount
            activeBrowseFilter = browseFilter
            activeTypes = types.toSet()
            currentProviders = providersActive.toSet()
            activeCatalog = includeCatalog
            _catalogSearch.postValue(CatalogSearchState(query = query))
            _sourceSearch.postValue(SourceSearchState(query = query))
            expandableSearches.clear()
            _currentSearch.postValue(emptyMap())
            _searchResponse.postValue(Resource.Loading())
            currentSearchIndex
        }
        onGoingSearch = search(query, providersActive, ignoreSettings, isQuickSearch, browseFilter, strictProviders, index, types)
        if (includeCatalog && !isQuickSearch && query.length >= 2) searchCatalog(query, index)
    }

    fun sameRequest(query: String, providers: Set<String>, includeCatalog: Boolean, types: Set<TvType>): Boolean = synchronized(searchStateLock) {
        lastQuery == query && searchProfile == currentAccount && currentProviders == providers && activeCatalog == includeCatalog && activeTypes == types &&
            (onGoingSearch?.isActive == true || catalogJob?.isActive == true || expandableSearches.values.any { it.list.isNotEmpty() } || _catalogSearch.value?.let { it.query == query && it.items.isNotEmpty() } == true)
    }

    fun resultsFor(query: String?): Map<String, ExpandableSearchList> = synchronized(searchStateLock) {
        if (query != null && query == lastQuery && searchProfile == currentAccount) snapshotSearches() else emptyMap()
    }

    fun rememberQuery(query: String) {
        if (query.length < 2) return
        val key = query.hashCode().toString()
        setKey("$currentAccount/$SEARCH_HISTORY_KEY", key, SearchHistoryItem(System.currentTimeMillis(), query, emptyList(), key))
        updateHistory()
    }

    private fun searchCatalog(query: String, index: Int) {
        val profile = currentAccount
        val provider = TrackingRegistry.active(profile) as? CatalogMetadataProvider ?: return
        val identity = TrackingRegistry.identity(profile)
        val key = "$identity|${provider.id}|${SearchIdentity.title(query)}"
        val cached = metadataCache[key]?.takeIf { System.currentTimeMillis() - it.first < 300_000 }?.second
        _catalogSearch.postValue(CatalogSearchState(query, provider.name, cached.orEmpty(), loading = cached == null))
        if (cached != null) return
        catalogJob = viewModelScope.launch {
            try {
                val result = withContext(Dispatchers.IO) { provider.search(identity, query, 32).take(32) }
                ensureActive()
                if (index != currentSearchIndex || profile != currentAccount || TrackingRegistry.active(profile) !== provider) return@launch
                val normalized = CatalogIdentity.normalizedTitle(query)
                val items = result.distinctBy { entry -> entry.media.ids["trakt"]?.let { "${entry.media.kind}:$it" } ?: "${entry.media.kind}:${entry.media.year}:${SearchIdentity.title(entry.media.title)}" }
                    .sortedBy { entry -> val name = CatalogIdentity.normalizedTitle(entry.media.title); when { name == normalized -> 0; name.startsWith(normalized) -> 1; else -> 2 } }
                metadataCache[key] = System.currentTimeMillis() to items
                while (metadataCache.size > 24) metadataCache.remove(metadataCache.keys.first())
                _catalogSearch.value = CatalogSearchState(query, provider.name, items)
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) {
                if (index == currentSearchIndex && profile == currentAccount) _catalogSearch.value = CatalogSearchState(query, provider.name, failed = true)
            }
        }
    }

    fun updateHistory() = ioSafe {
        val items = getKeys("$currentAccount/$SEARCH_HISTORY_KEY")?.mapNotNull {
            getKey<SearchHistoryItem>(it)
        }?.sortedByDescending { it.searchedAt } ?: emptyList()
        _currentHistory.postValue(items)
    }

    /**
     * Fetches search suggestions with debouncing.
     * Waits 300ms before making the API call to avoid too many requests.
     * 
     * @param query The search query to get suggestions for
     */
    fun fetchSuggestions(query: String) {
        suggestionJob?.cancel()
        
        if (query.isBlank() || query.length < 2) {
            _searchSuggestions.postValue(emptyList())
            return
        }
        
        suggestionJob = ioSafe {
            delay(300) // Debounce
            val suggestions = SearchSuggestionApi.getSuggestions(query)
            _searchSuggestions.postValue(suggestions)
        }
    }

    /**
     * Clears the current search suggestions.
     */
    fun clearSuggestions() {
        suggestionJob?.cancel()
        _searchSuggestions.postValue(emptyList())
    }

    private val lock = ConcurrentHashMap.newKeySet<Pair<Int, String>>()
    @Volatile private var activeBrowseFilter = BrowseFilter()

    // Pagination always belongs to a particular submitted query and provider.
    suspend fun expandAndReturn(name: String): HomeViewModel.ExpandableHomepageList? {
        val index: Int
        val query: String
        val page: Int
        val filter: BrowseFilter
        synchronized(searchStateLock) {
            index = currentSearchIndex
            query = lastQuery ?: return null
            val current = expandableSearches[name] ?: return null
            if (!current.hasNext) return null
            page = current.currentPage + 1
            filter = activeBrowseFilter
        }
        val repo = repos.find { it.name == name } ?: return null
        val key = index to name
        if (!lock.add(key)) return null
        try {
            val next = sourceRequests.run { repo.search(query, page) }
            if (next !is Resource.Success) return null // retain the retryable pagination row
            synchronized(searchStateLock) {
                if (index != currentSearchIndex) return null
                val current = expandableSearches[name] ?: return null
                val value = next.value
                val items = (current.list + filter.apply(value.items).filter { activeTypes.isEmpty() || it.type in activeTypes }).distinctBy { it.url }
                expandableSearches[name] = ExpandableSearchList(items, page, value.hasNext)
                _currentSearch.postValue(snapshotSearches())
                _searchResponse.postValue(Resource.Success(bundleSearch(expandableSearches)))
                return HomeViewModel.ExpandableHomepageList(HomePageList(name, items), page, value.hasNext)
            }
        } finally { lock.remove(key) }
    }

    private fun bundleSearch(lists: MutableMap<String, ExpandableSearchList>): ExpandableSearchList {
        if (lists.size == 1) {
            return lists.values.first().let { it.copy(list = it.list.toList()) }
        }

        val list = ArrayList<SearchResponse>()
        val nestedList =
            lists.map { it.value.list }

        // I do it this way to move the relevant search results to the top
        var index = 0
        while (true) {
            var added = 0
            for (sublist in nestedList) {
                if (sublist.size > index) {
                    list.add(sublist[index])
                    added++
                }
            }
            if (added == 0) break
            index++
        }

        return ExpandableSearchList(list, 1, false)
    }

    private fun search(
        query: String,
        providersActive: Set<String>,
        ignoreSettings: Boolean = false,
        isQuickSearch: Boolean = false,
        browseFilter: BrowseFilter = BrowseFilter(),
        strictProviders: Boolean = false,
        currentIndex: Int,
        types: Set<TvType>,
    ) =
        viewModelScope.launchSafe {
            if (query.length <= 1) {
                clearSearch()
                return@launchSafe
            }

            withContext(Dispatchers.IO) { // This interrupts UI otherwise
                val priority = pinnedProviders.reversedArray().withIndex().associate { it.value to it.index }
                val selected = repos.filter { a ->
                    (ignoreSettings || ((!strictProviders && providersActive.isEmpty()) || providersActive.contains(a.name))) && (!isQuickSearch || a.hasQuickSearch)
                }.sortedBy { priority[it.name] ?: Int.MAX_VALUE }
                var finished = 0
                var failures = 0
                synchronized(searchStateLock) {
                    if (currentSearchIndex != currentIndex) return@withContext
                    _sourceSearch.postValue(SourceSearchState(query, selected.size))
                }
                selected.amap { a ->
                    val search = sourceRequests.run { if (isQuickSearch) a.quickSearch(query) else a.search(query, 1) }
                    val result = (search as? Resource.Success)?.value?.let { value ->
                        ExpandableSearchList(browseFilter.apply(value.items).filter { types.isEmpty() || it.type in types }, 1, value.hasNext)
                    }
                    synchronized(searchStateLock) {
                        if (currentSearchIndex != currentIndex || searchProfile != currentAccount) return@amap
                        if (result != null) expandableSearches[a.name] = result else failures++
                        finished++
                        _sourceSearch.postValue(SourceSearchState(query, selected.size, finished, failures))
                        _currentSearch.postValue(snapshotSearches())
                    }
                }
                synchronized(searchStateLock) {
                    if (currentSearchIndex != currentIndex) return@withContext
                    _currentSearch.postValue(snapshotSearches())
                    _searchResponse.postValue(Resource.Success(bundleSearch(expandableSearches)))
                }
            }
        }
}
