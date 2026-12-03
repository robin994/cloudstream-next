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
import com.lagradost.cloudstream3.amap
import com.lagradost.cloudstream3.mvvm.Resource
import com.lagradost.cloudstream3.mvvm.debugAssert
import com.lagradost.cloudstream3.mvvm.debugWarning
import com.lagradost.cloudstream3.mvvm.launchSafe
import com.lagradost.cloudstream3.ui.APIRepository
import com.lagradost.cloudstream3.ui.home.HomeViewModel
import com.lagradost.cloudstream3.ui.next.BrowseFilter
import com.lagradost.cloudstream3.ui.next.SearchScope
import com.lagradost.cloudstream3.utils.Coroutines.ioSafe
import com.lagradost.cloudstream3.utils.DataStoreHelper.currentAccount
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.concurrent.ConcurrentHashMap


data class ExpandableSearchList(
    var list: List<SearchResponse>, var currentPage: Int, var hasNext: Boolean,
)

const val SEARCH_HISTORY_KEY = "search_history"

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

    private var repos = apis.withLock { apis.map { APIRepository(it) } }

    fun clearSearch() {
        onGoingSearch?.cancel()
        synchronized(searchStateLock) {
            currentSearchIndex++
            lastQuery = null
            expandableSearches.clear()
            _searchResponse.postValue(Resource.Success(ExpandableSearchList(emptyList(), 0, false)))
            _currentSearch.postValue(emptyMap())
        }
    }

    @Volatile var lastQuery: String? = null
    var searchScope = SearchScope.ALL

    /** Save which providers can searched again and which search result page they are on.
     * Maps provider name to search list.
     * @see [HomeViewModel.expandable] */
    private val expandableSearches: MutableMap<String, ExpandableSearchList> = mutableMapOf()

    private val searchStateLock = Any()
    @Volatile private var currentSearchIndex = 0

    // LiveData must receive immutable snapshots; provider queries complete on different IO threads.
    private fun snapshotSearches() = expandableSearches.mapValues { (_, data) -> data.copy(list = data.list.toList()) }

    private var onGoingSearch: Job? = null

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
    ) {
        onGoingSearch?.cancel()
        val index = synchronized(searchStateLock) {
            currentSearchIndex++
            lastQuery = query
            activeBrowseFilter = browseFilter
            expandableSearches.clear()
            _currentSearch.postValue(emptyMap())
            _searchResponse.postValue(Resource.Loading())
            currentSearchIndex
        }
        onGoingSearch = search(query, providersActive, ignoreSettings, isQuickSearch, browseFilter, strictProviders, index)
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
            val next = repo.search(query, page)
            if (next !is Resource.Success) return null // retain the retryable pagination row
            synchronized(searchStateLock) {
                if (index != currentSearchIndex) return null
                val current = expandableSearches[name] ?: return null
                val value = next.value
                val items = (current.list + filter.apply(value.items)).distinctBy { it.url }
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
    ) =
        viewModelScope.launchSafe {
            if (query.length <= 1) {
                clearSearch()
                return@launchSafe
            }

            if (!isQuickSearch) {
                val key = query.hashCode().toString()
                setKey(
                    "$currentAccount/$SEARCH_HISTORY_KEY",
                    key,
                    SearchHistoryItem(
                        searchedAt = System.currentTimeMillis(),
                        searchText = query,
                        type = emptyList(), // TODO implement tv type
                        key = key,
                    )
                )
                updateHistory()
            }

            withContext(Dispatchers.IO) { // This interrupts UI otherwise
                repos.filter { a ->
                    (ignoreSettings || ((!strictProviders && providersActive.isEmpty()) || providersActive.contains(a.name))) && (!isQuickSearch || a.hasQuickSearch)
                }.amap { a -> // Parallel
                    val search = if (isQuickSearch) a.quickSearch(query) else a.search(query, 1)
                    synchronized(searchStateLock) {
                        if (currentSearchIndex != currentIndex) return@amap
                        if (search is Resource.Success) {
                            val searchValue = search.value
                            expandableSearches[a.name] = ExpandableSearchList(browseFilter.apply(searchValue.items), 1, searchValue.hasNext)
                        }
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
