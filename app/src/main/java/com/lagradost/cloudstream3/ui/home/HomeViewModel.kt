package com.lagradost.cloudstream3.ui.home

import android.os.Build
import androidx.lifecycle.LiveData
import androidx.lifecycle.MutableLiveData
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.lagradost.cloudstream3.APIHolder.getApiFromNameNull
import com.lagradost.cloudstream3.CloudStreamApp.Companion.context
import com.lagradost.cloudstream3.CloudStreamApp.Companion.getKey
import com.lagradost.cloudstream3.CloudStreamApp.Companion.setKey
import com.lagradost.cloudstream3.CommonActivity.activity
import com.lagradost.cloudstream3.HomePageList
import com.lagradost.cloudstream3.LoadResponse
import com.lagradost.cloudstream3.MainAPI
import com.lagradost.cloudstream3.MainActivity
import com.lagradost.cloudstream3.SearchResponse
import com.lagradost.cloudstream3.mvvm.Resource
import com.lagradost.cloudstream3.mvvm.launchSafe
import com.lagradost.cloudstream3.mvvm.logError
import com.lagradost.cloudstream3.plugins.PluginManager
import com.lagradost.cloudstream3.ui.APIRepository
import com.lagradost.cloudstream3.ui.next.BrowseFilter
import com.lagradost.cloudstream3.ui.next.BrowseCategory
import com.lagradost.cloudstream3.ui.APIRepository.Companion.noneApi
import com.lagradost.cloudstream3.ui.APIRepository.Companion.randomApi
import com.lagradost.cloudstream3.ui.WatchType
import com.lagradost.cloudstream3.ui.quicksearch.QuickSearchFragment
import com.lagradost.cloudstream3.ui.search.SEARCH_ACTION_FOCUSED
import com.lagradost.cloudstream3.ui.search.SearchClickCallback
import com.lagradost.cloudstream3.ui.search.SearchHelper
import com.lagradost.cloudstream3.ui.settings.Globals.TV
import com.lagradost.cloudstream3.ui.settings.Globals.isLayout
import com.lagradost.cloudstream3.utils.AppContextUtils.addProgramsToContinueWatching
import com.lagradost.cloudstream3.utils.AppContextUtils.filterHomePageListByFilmQuality
import com.lagradost.cloudstream3.utils.AppContextUtils.filterProviderByPreferredMedia
import com.lagradost.cloudstream3.utils.AppContextUtils.filterSearchResultByFilmQuality
import com.lagradost.cloudstream3.utils.AppContextUtils.loadResult
import com.lagradost.cloudstream3.utils.Coroutines.ioSafe
import com.lagradost.cloudstream3.utils.DOWNLOAD_HEADER_CACHE
import com.lagradost.cloudstream3.utils.DOWNLOAD_HEADER_CACHE_BACKUP
import com.lagradost.cloudstream3.utils.DataStoreHelper
import com.lagradost.cloudstream3.utils.DataStoreHelper.deleteAllResumeStateIds
import com.lagradost.cloudstream3.utils.DataStoreHelper.getAllResumeStateIds
import com.lagradost.cloudstream3.utils.DataStoreHelper.getAllWatchStateIds
import com.lagradost.cloudstream3.utils.DataStoreHelper.getBookmarkedData
import com.lagradost.cloudstream3.utils.DataStoreHelper.getCurrentAccount
import com.lagradost.cloudstream3.utils.DataStoreHelper.getLastWatched
import com.lagradost.cloudstream3.utils.DataStoreHelper.getResultWatchState
import com.lagradost.cloudstream3.utils.DataStoreHelper.getViewPos
import com.lagradost.cloudstream3.utils.downloader.DownloadObjects
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.withContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.channels.Channel
import java.util.EnumSet

class HomeViewModel : ViewModel() {
    companion object {
        suspend fun getResumeWatching(): List<DataStoreHelper.ResumeWatchingResult>? {
            val resumeWatching = withContext(Dispatchers.IO) {
                getAllResumeStateIds()?.mapNotNull { id ->
                    getLastWatched(id)
                }?.sortedBy { -it.updateTime }
            }
            val resumeWatchingResult = withContext(Dispatchers.IO) {
                resumeWatching?.mapNotNull { resume ->
                    val headerCache = getKey<DownloadObjects.DownloadHeaderCached>(
                        DOWNLOAD_HEADER_CACHE,
                        resume.parentId.toString()
                    )

                    val data = if (headerCache == null) {
                        // We store resume watching data in download header cache
                        // Because downloads automatically pruned outdated download headers we
                        // removed resume watching data. We should restore the data for affected users.
                        val oldData = getKey<DownloadObjects.DownloadHeaderCached>(
                            DOWNLOAD_HEADER_CACHE_BACKUP,
                            resume.parentId.toString()
                        ) ?: return@mapNotNull null

                        // Restore data
                        setKey(DOWNLOAD_HEADER_CACHE, resume.parentId.toString(), oldData)
                        oldData
                    } else {
                        headerCache
                    }

                    val watchPos = getViewPos(resume.episodeId)

                    DataStoreHelper.ResumeWatchingResult(
                        data.name,
                        data.url,
                        data.apiName,
                        data.type,
                        data.poster,
                        watchPos,
                        resume.episodeId,
                        resume.parentId,
                        resume.episode,
                        resume.season,
                        resume.isFromDownload
                    )
                }
            }
            return resumeWatchingResult
        }
    }

    fun deleteResumeWatching() {
        deleteAllResumeStateIds()
        loadResumeWatching()
    }

    fun deleteBookmarks(list: List<SearchResponse>) {
        list.forEach { DataStoreHelper.deleteBookmarkedData(it.id) }
        loadStoredData()
    }

    var repo: APIRepository? = null

    private val _apiName = MutableLiveData<String>()
    val apiName: LiveData<String> = _apiName

    private val _browseFilter = MutableLiveData(BrowseFilter())
    val browseFilter: LiveData<BrowseFilter> = _browseFilter
    @Volatile private var catalogueFilter = BrowseFilter()

    fun setBrowseFilter(value: BrowseFilter) {
        val normalized = value.forSource(repo?.api?.supportedTypes.orEmpty())
        if (catalogueFilter == normalized) return
        _browseFilter.value = normalized
        catalogueFilter = normalized
        // Reload the selected provider rather than inventing a cross-provider catalogue.
        loadAndCancel(apiName.value ?: DataStoreHelper.currentHomePage, forceReload = true)
    }

    private val _currentAccount = MutableLiveData<DataStoreHelper.Account?>()
    val currentAccount: MutableLiveData<DataStoreHelper.Account?> = _currentAccount

    private val _randomItems = MutableLiveData<List<SearchResponse>?>(null)
    val randomItems: LiveData<List<SearchResponse>?> = _randomItems

    private val previewCandidates = linkedMapOf<String, SearchResponse>()
    private var generation = 0L
    private var selectedProfile: String? = null
    private val sectionIndices = mutableMapOf<String,Int>()
    private var previewRequests = Channel<Unit>(Channel.CONFLATED)
    private var previewLimit = 3
    private var sectionsFinished = false

    private val _availableWatchStatusTypes =
        MutableLiveData<Pair<Set<WatchType>, Set<WatchType>>>()
    val availableWatchStatusTypes: LiveData<Pair<Set<WatchType>, Set<WatchType>>> =
        _availableWatchStatusTypes
    private val _bookmarks = MutableLiveData<Pair<Boolean, List<SearchResponse>>>()
    val bookmarks: LiveData<Pair<Boolean, List<SearchResponse>>> = _bookmarks

    private val _resumeWatching = MutableLiveData<List<SearchResponse>>()
    private val _preview = MutableLiveData<Resource<Pair<Boolean, List<LoadResponse>>>>()
    private val previewResponses = mutableListOf<LoadResponse>()
    private val previewResponsesAdded = mutableSetOf<String>()

    val resumeWatching: LiveData<List<SearchResponse>> = _resumeWatching
    val preview: LiveData<Resource<Pair<Boolean, List<LoadResponse>>>> = _preview

    private fun loadResumeWatching() = viewModelScope.launchSafe {
        val resumeWatchingResult = getResumeWatching()
        if (isLayout(TV) && resumeWatchingResult != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            ioSafe {
                // this WILL crash on non tvs, so keep this inside a try catch
                activity?.addProgramsToContinueWatching(resumeWatchingResult)
            }
        }
        resumeWatchingResult?.let {
            _resumeWatching.postValue(it)
        }
    }

    fun loadStoredData(preferredWatchStatus: Set<WatchType>?) = viewModelScope.launchSafe {
        val watchStatusIds = withContext(Dispatchers.IO) {
            getAllWatchStateIds()?.map { id ->
                Pair(id, getResultWatchState(id))
            }
        }?.distinctBy { it.first } ?: return@launchSafe

        val length = WatchType.entries.size
        val currentWatchTypes = mutableSetOf<WatchType>()

        for (watch in watchStatusIds) {
            currentWatchTypes.add(watch.second)
            if (currentWatchTypes.size >= length) {
                break
            }
        }

        currentWatchTypes.remove(WatchType.NONE)

        if (currentWatchTypes.size <= 0) {
            DataStoreHelper.homeBookmarkedList = intArrayOf()
            _availableWatchStatusTypes.postValue(setOf<WatchType>() to setOf())
            _bookmarks.postValue(Pair(false, ArrayList()))
            return@launchSafe
        }

        val watchPrefNotNull = preferredWatchStatus ?: EnumSet.of(currentWatchTypes.first())
        //if (currentWatchTypes.any { watchPrefNotNull.contains(it) }) watchPrefNotNull else listOf(currentWatchTypes.first())

        DataStoreHelper.homeBookmarkedList = watchPrefNotNull.map { it.internalId }.toIntArray()
        _availableWatchStatusTypes.postValue(

            watchPrefNotNull to
                    currentWatchTypes,

            )

        val list = withContext(Dispatchers.IO) {
            watchStatusIds.filter { watchPrefNotNull.contains(it.second) }
                .mapNotNull { getBookmarkedData(it.first) }
                .sortedBy { -it.latestUpdatedTime }
        }
        _bookmarks.postValue(Pair(true, list))
    }

    private var onGoingLoad: Job? = null
    private var addJob: Job? = null
    private var isCurrentlyLoadingName: String? = null
    private var lookupGeneration = 0L
    private var lookupPending: Pair<String?,String>? = null
    private fun loadAndCancel(api: MainAPI) {
        onGoingLoad?.cancel()
        addJob?.cancel()
        previewRequests.close()
        previewRequests = Channel(Channel.CONFLATED)
        generation++
        val nextFilter = if (repo?.name != api.name) BrowseFilter(BrowseCategory.defaultFor(api.supportedTypes))
            else catalogueFilter.forSource(api.supportedTypes)
        catalogueFilter = nextFilter
        _browseFilter.value = nextFilter
        val repository = APIRepository(api)
        repo = repository
        selectedProfile = DataStoreHelper.currentAccount
        isCurrentlyLoadingName = api.name
        expandable.clear(); sectionIndices.clear(); lock.clear()
        previewResponses.clear(); previewResponsesAdded.clear(); previewCandidates.clear()
        previewLimit = 3; sectionsFinished = false
        _apiName.value = api.name
        _randomItems.value = emptyList()
        _page.value = Resource.Loading()
        _preview.value = Resource.Loading()
        val session = generation
        val profile = selectedProfile
        onGoingLoad = viewModelScope.launch { load(repository,nextFilter,session,profile) }
    }

    data class ExpandableHomepageList(var list: HomePageList, var currentPage: Int, var hasNext: Boolean)

    // All mutable state belongs to Main; every emitted map/list is an independent snapshot.
    private val expandable = linkedMapOf<String, ExpandableHomepageList>()
    private val _page = MutableLiveData<Resource<Map<String, ExpandableHomepageList>>>(Resource.Loading())
    val page: LiveData<Resource<Map<String, ExpandableHomepageList>>> = _page
    private val lock = mutableSetOf<String>()
    private fun current(session: Long, profile: String?) = generation == session && profile == DataStoreHelper.currentAccount
    private fun publishPage() {
        _page.value = Resource.Success(expandable.mapValues { (_, row) -> row.copy(list = row.list.copy(list = row.list.list.toList())) })
    }

    suspend fun expandAndReturn(name: String): ExpandableHomepageList? = withContext(Dispatchers.Main.immediate) {
        val repository = repo ?: return@withContext null
        val session = generation
        val profile = selectedProfile
        val existing = expandable[name] ?: return@withContext null
        if (!existing.hasNext || !lock.add(name)) return@withContext existing.copy(list=existing.list.copy(list=existing.list.list.toList()))
        val index = sectionIndices[name] ?: repository.mainPage.indexOfFirst { it.name == name }
        val filter = catalogueFilter
        val nextPage = existing.currentPage + 1
        try {
            // Avoid overlapping pagination with the first-page requests of a sequential provider.
            if (!sectionsFinished && repository.api.sequentialMainPage || index < 0) return@withContext existing.copy(list=existing.list.copy(list=existing.list.list.toList()))
            val result = withContext(Dispatchers.IO) {
                repository.waitForHomeDelay()
                repository.getMainPage(nextPage,index)
            }
            currentCoroutineContext().ensureActive()
            if (!current(session,profile)) return@withContext null
            when (result) {
                is Resource.Success -> {
                    val rows = withContext(Dispatchers.Default) { result.value.filterNotNull().flatMap { response ->
                        response.items.map { row -> row.copy(list=filter.apply(context?.filterSearchResultByFilmQuality(row.list) ?: row.list)) to response.hasNext }
                    } }
                    if (!current(session,profile)) return@withContext null
                    rows.forEach { (row,hasNext) -> expandable[row.name]?.let { previous ->
                        expandable[row.name] = ExpandableHomepageList(previous.list.copy(list=(previous.list.list+row.list).distinctBy { it.url }),nextPage,hasNext)
                    } }
                    if (rows.none { it.first.name == name }) expandable[name] = existing.copy(hasNext=false)
                }
                is Resource.Failure -> Unit // A transient failure must remain retryable.
                else -> Unit
            }
            publishPage()
            expandable[name]?.let { it.copy(list=it.list.copy(list=it.list.list.toList())) }
        } finally { if (current(session,profile)) lock.remove(name) }
    }

    fun expand(name: String) = viewModelScope.launchSafe { expandAndReturn(name) }

    private fun publishPreview() {
        if (previewResponses.isNotEmpty()) {
            val more = previewResponses.size < 10 && (!sectionsFinished || previewCandidates.keys.any { it !in previewResponsesAdded })
            val next = Resource.Success(more to previewResponses.toList())
            if (_preview.value != next) _preview.value = next
        } else if (sectionsFinished && previewCandidates.keys.all { it in previewResponsesAdded }) {
            val next = Resource.Failure(false,"No homepage responses")
            if (_preview.value != next) _preview.value = next
        }
    }

    fun loadMoreHomeScrollResponses() {
        if (previewResponses.size >= 10) return
        previewLimit = (maxOf(previewLimit,previewResponses.size+1)).coerceAtMost(10)
        previewRequests.trySend(Unit)
    }

    private suspend fun load(repository: APIRepository, filter: BrowseFilter, session: Long, profile: String?) {
        if (!repository.hasMainPage || repository.mainPage.isEmpty()) {
            sectionsFinished = true
            publishPage(); _preview.value = Resource.Failure(false,"No homepage")
            if (current(session,profile)) isCurrentlyLoadingName = null
            return
        }
        val signal = previewRequests
        // A single independent preview worker consumes candidates as soon as the first shelf arrives.
        // Details never gate publication of the shelves. Sequential providers keep all initial
        // homepage requests serialized and defer details until these complete.
        addJob = viewModelScope.launch {
            for (ignored in signal) {
                while (current(session,profile) && previewResponses.size < previewLimit &&
                    (!repository.api.sequentialMainPage || sectionsFinished)) {
                    val candidate = previewCandidates.entries.firstOrNull { it.key !in previewResponsesAdded } ?: break
                    previewResponsesAdded.add(candidate.key)
                    val response = withContext(Dispatchers.IO) { repository.load(candidate.value.url) }
                    currentCoroutineContext().ensureActive()
                    if (!current(session,profile)) return@launch
                    if (response is Resource.Success) previewResponses.add(response.value)
                    publishPreview()
                }
                if (current(session,profile)) publishPreview()
            }
        }
        var failure: Resource.Failure? = null
        var successful = false
        try {
            progressiveHomeRequests(repository.mainPage.size,repository.api.sequentialMainPage,repository.api.sequentialMainPageDelay) { index ->
                // The selected repository and filter are captured; no mutable global repo lookup.
                val result = repository.getMainPage(1,index)
                val rows = if (result is Resource.Success) result.value.filterNotNull().flatMap { response ->
                    response.items.map { row ->
                        val quality = context?.filterHomePageListByFilmQuality(row) ?: row
                        ExpandableHomepageList(quality.copy(list=filter.apply(quality.list).toList()),1,response.hasNext)
                    }
                } else emptyList()
                result to rows
            }.collect { (index, pair) ->
                if (!current(session,profile)) return@collect
                val (result,rows) = pair
                when (result) {
                    is Resource.Success -> {
                        successful = true
                        rows.forEach { row ->
                            if (row.list.list.isEmpty()) return@forEach
                            val previous=expandable[row.list.name]
                            sectionIndices.putIfAbsent(row.list.name,index)
                            expandable[row.list.name] = if (previous == null) row else previous.copy(list=previous.list.copy(list=(previous.list.list+row.list.list).distinctBy { it.url }),hasNext=previous.hasNext || row.hasNext)
                            row.list.list.forEach { item -> previewCandidates.putIfAbsent(item.url,item) }
                        }
                        if (expandable.isNotEmpty()) {
                            publishPage()
                            _randomItems.value = previewCandidates.values.toList()
                            signal.trySend(Unit)
                        }
                    }
                    is Resource.Failure -> failure = result
                    else -> Unit
                }
            }
            if (!current(session,profile)) return
            sectionsFinished = true
            if (expandable.isEmpty()) {
                _page.value = if (!successful && failure != null) failure!! else Resource.Success(emptyMap())
            }
            signal.trySend(Unit)
            publishPreview()
        } catch (e: CancellationException) { throw e }
        catch (e: Exception) {
            logError(e)
            if (current(session,profile)) {
                sectionsFinished = true
                if (expandable.isEmpty()) _page.value = Resource.Failure(false,"Unable to load source")
                signal.trySend(Unit); publishPreview()
            }
        } finally { if (current(session,profile)) isCurrentlyLoadingName = null }
    }

    fun click(callback: SearchClickCallback) {
        if (callback.action != SEARCH_ACTION_FOCUSED) {
            SearchHelper.handleSearchClickCallback(callback)
        }
    }

    private val _popup = MutableLiveData<Pair<ExpandableHomepageList, (() -> Unit)?>?>(null)
    val popup: LiveData<Pair<ExpandableHomepageList, (() -> Unit)?>?> = _popup

    fun popup(list: ExpandableHomepageList?, deleteCallback: (() -> Unit)? = null) {
        if (list == null)
            _popup.postValue(null)
        else
            _popup.postValue(list to deleteCallback)
    }

    private fun bookmarksUpdated(unused: Boolean) {
        reloadStored()
    }

    private fun afterPluginsLoaded(forceReload: Boolean) {
        loadAndCancel(DataStoreHelper.currentHomePage, forceReload)
    }

    private fun afterMainPluginsLoaded(unused: Boolean = false) {
        loadAndCancel(DataStoreHelper.currentHomePage, false)
    }

    private fun reloadHome(unused: Boolean = false) {
        loadAndCancel(DataStoreHelper.currentHomePage, true)
    }

    private fun reloadAccount(unused: Boolean = false) {
        _currentAccount.postValue(
            getCurrentAccount()
        )
    }

    init {
        MainActivity.bookmarksUpdatedEvent += ::bookmarksUpdated
        MainActivity.afterPluginsLoadedEvent += ::afterPluginsLoaded
        MainActivity.mainPluginsLoadedEvent += ::afterMainPluginsLoaded
        MainActivity.reloadHomeEvent += ::reloadHome
        MainActivity.reloadAccountEvent += ::reloadAccount
    }

    override fun onCleared() {
        MainActivity.bookmarksUpdatedEvent -= ::bookmarksUpdated
        MainActivity.afterPluginsLoadedEvent -= ::afterPluginsLoaded
        MainActivity.mainPluginsLoadedEvent -= ::afterMainPluginsLoaded
        MainActivity.reloadHomeEvent -= ::reloadHome
        MainActivity.reloadAccountEvent -= ::reloadAccount
        super.onCleared()
    }

    fun queryTextSubmit(query: String) {
        QuickSearchFragment.pushSearch(
            query,
            repo?.name?.let { arrayOf(it) })
    }

    fun queryTextChange(newText: String) {
        // do nothing
    }

    fun loadStoredData() {
        val list = EnumSet.noneOf(WatchType::class.java)
        DataStoreHelper.homeBookmarkedList.map { WatchType.fromInternalId(it) }.let {
            list.addAll(it)
        }
        loadStoredData(list)
    }

    fun reloadStored() {
        loadResumeWatching()
        loadStoredData()
    }

    fun click(load: LoadClickCallback) {
        loadResult(load.response.url, load.response.apiName, load.response.name, load.action)
    }

    // only save the key if it is from UI, as we don't want internal functions changing the setting
    fun loadAndCancel(preferredApiName: String?, forceReload: Boolean = true, fromUI: Boolean = false) =
        viewModelScope.launch {
            val profile = DataStoreHelper.currentAccount
            val pending = preferredApiName to profile
            if (!forceReload && (lookupPending == pending || (selectedProfile == profile && repo?.name == preferredApiName && (page.value is Resource.Success || isCurrentlyLoadingName == preferredApiName)))) return@launch
            val request = ++lookupGeneration
            lookupPending = pending
            try {
                val api = withContext(Dispatchers.IO) {
                    when (preferredApiName) {
                        noneApi.name -> noneApi
                        randomApi.name -> context?.filterProviderByPreferredMedia()?.randomOrNull() ?: noneApi
                        else -> getApiFromNameNull(preferredApiName) ?: if (PluginManager.loadedOnlinePlugins || PluginManager.isSafeMode()) noneApi else null
                    }
                }
                if (request != lookupGeneration || profile != DataStoreHelper.currentAccount) return@launch
                if (api == null) {
                    onGoingLoad?.cancel(); addJob?.cancel(); generation++; previewRequests.close()
                    repo = null; isCurrentlyLoadingName = null
                    _page.value = Resource.Loading(); _preview.value = Resource.Loading()
                    if (preferredApiName != null) _apiName.value = preferredApiName
                    return@launch
                }
                if (fromUI && (api !== noneApi || preferredApiName == noneApi.name)) {
                    withContext(Dispatchers.IO) { if (profile == DataStoreHelper.currentAccount) DataStoreHelper.currentHomePage = api.name }
                    if (request != lookupGeneration || profile != DataStoreHelper.currentAccount) return@launch
                }
                if (!forceReload && selectedProfile == profile && repo?.api === api && (page.value is Resource.Success || isCurrentlyLoadingName == api.name)) return@launch
                loadAndCancel(api)
                reloadAccount()
            } finally { if (request == lookupGeneration) lookupPending = null }
        }
}
