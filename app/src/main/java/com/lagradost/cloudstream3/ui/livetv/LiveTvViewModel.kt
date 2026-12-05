package com.lagradost.cloudstream3.ui.livetv

import android.app.Application
import android.os.SystemClock
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.LiveData
import androidx.lifecycle.MutableLiveData
import androidx.lifecycle.viewModelScope
import com.lagradost.cloudstream3.MainAPI
import com.lagradost.cloudstream3.SearchResponse
import com.lagradost.cloudstream3.mvvm.Resource
import com.lagradost.cloudstream3.plugins.PluginManager
import com.lagradost.cloudstream3.ui.APIRepository
import com.lagradost.cloudstream3.utils.DataStoreHelper
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.BufferedInputStream
import java.util.concurrent.TimeUnit
import java.util.zip.GZIPInputStream

internal enum class GuideStatus { NONE, LOADING, READY, UNMATCHED, ERROR }
internal data class LiveTvState(
    val sources: List<String> = emptyList(),
    val selected: String? = null,
    val query: String = "",
    val channels: List<LiveChannel> = emptyList(),
    val loading: Boolean = false,
    val safeMode: Boolean = false,
    val guide: LiveGuide = LiveGuide.EMPTY,
    val guideStatus: GuideStatus = GuideStatus.NONE,
)

/** Load only when the TV screen is visited. No EPG or channel polling on Home. */
internal class LiveTvViewModel(application: Application) : AndroidViewModel(application) {
    private val _state = MutableLiveData(LiveTvState())
    val state: LiveData<LiveTvState> = _state
    private val value get() = requireNotNull(_state.value)
    private var profile = ""
    private data class Cache(val api: MainAPI, val query: String, val channels: List<LiveChannel>, val at: Long)
    private val cached = mutableMapOf<String, Cache>()
    private var channelJob: Job? = null
    private var channelRequest: Pair<List<MainAPI>, String>? = null
    private var guideJob: Job? = null
    private var guideUrl = ""
    private var guideCountry = ""
    private var guideAt = 0L
    private data class GuideRequest(val channels: List<LiveChannel>, val custom: String, val country: String)
    private data class GuideCache(val guide: LiveGuide?, val at: Long)
    private data class GuideResult(val guide: LiveGuide, val status: GuideStatus, val cache: Map<String, GuideCache>)
    private var guideRequest: GuideRequest? = null
    private val guideCache = linkedMapOf<String, GuideCache>()
    private val guideClient = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS).readTimeout(15, TimeUnit.SECONDS).callTimeout(20, TimeUnit.SECONDS)
        .followSslRedirects(false).build()

    fun refresh(force: Boolean = false) {
        val current = DataStoreHelper.currentAccount
        val preferences = LiveTvPreferences.load(current)
        if (current != profile) {
            channelJob?.cancel(); guideJob?.cancel(); channelRequest = null; cached.clear()
            profile = current; guideAt = 0
            guideRequest = null; guideCache.clear()
            _state.value = LiveTvState()
        }
        if (guideUrl != preferences.guideUrl || guideCountry != preferences.country) {
            guideJob?.cancel(); guideRequest = null; guideAt = 0
            guideUrl = preferences.guideUrl; guideCountry = preferences.country
            _state.value = value.copy(guide = LiveGuide.EMPTY, guideStatus = GuideStatus.NONE)
        }
        val safeMode = PluginManager.isSafeMode()
        val providers = LiveTvPreferences.providers(getApplication<Application>())
        val names = providers.map { it.name }
        val selected = preferences.selected(names)
        val query = ""
        val wanted = providers.filter { it.name == selected }
        val request = wanted to query
        if (value.selected != selected) {
            guideJob?.cancel(); guideRequest = null
            _state.value = value.copy(channels = emptyList(), guide = LiveGuide.EMPTY, guideStatus = GuideStatus.NONE)
        }
        _state.value = value.copy(sources = names, selected = selected, safeMode = safeMode, query = query)
        if (!force && channelJob?.isActive == true && channelRequest == request) return
        channelJob?.cancel(); channelRequest = request
        cached.keys.retainAll(names.toSet())
        val epoch = SystemClock.elapsedRealtime()
        val pending = wanted.filter { api -> force || cached[api.name]?.let { it.api === api && it.query == query && epoch - it.at < 10 * 60_000L } != true }
        fun visibleChannels() = wanted.flatMap { api -> cached[api.name]?.takeIf { it.api === api && it.query == query }?.channels.orEmpty() }
            .distinctBy { it.key }
        _state.value = value.copy(channels = visibleChannels(), loading = pending.isNotEmpty())
        if (pending.isEmpty()) { refreshGuide(force); return }
        channelJob = viewModelScope.launch {
            val semaphore = Semaphore(2)
            pending.map { api -> async {
                val channels = semaphore.withPermit { withContext(Dispatchers.IO) { fetch(api, query) } }
                currentCoroutineContext().ensureActive()
                if (profile == current && DataStoreHelper.currentAccount == current && channelRequest == request) {
                    cached[api.name] = Cache(api, query, channels, SystemClock.elapsedRealtime())
                    _state.value = value.copy(channels = visibleChannels())
                }
            } }.awaitAll()
            if (channelRequest == request && profile == current) {
                _state.value = value.copy(loading = false)
                refreshGuide(force)
            }
        }
    }

    private suspend fun fetch(api: MainAPI, query: String): List<LiveChannel> {
        val repository = APIRepository(api)
        val found = LinkedHashMap<Pair<String, String>, LiveChannel>()
        fun collect(items: Iterable<SearchResponse>) {
            liveChannels(items, api.name).forEach { if (found.size < 10_000) found.putIfAbsent(it.key, it) }
        }
        // Respect provider pagination/delays and cap requests. Search also supports extensions without a homepage.
        withTimeoutOrNull(60_000L) {
            if (query.isNotBlank()) {
                for (page in 1..3) {
                    val result = repository.search(query, page) as? Resource.Success ?: break
                    collect(result.value.items)
                    if (!result.value.hasNext || found.size >= 10_000) break
                }
            } else if (api.hasMainPage) {
                for (index in api.mainPage.indices) {
                    for (page in 1..30) {
                        currentCoroutineContext().ensureActive()
                        if (index > 0 || page > 1) {
                            repository.waitForHomeDelay()
                            if (api.sequentialMainPage) delay(api.sequentialMainPageDelay)
                        }
                        val result = repository.getMainPage(page, index) as? Resource.Success ?: break
                        val pages = result.value.filterNotNull()
                        val before = found.size
                        pages.forEach { response -> response.items.forEach { collect(it.list) } }
                        if (found.size >= 10_000 || found.size == before || pages.none { it.hasNext }) break
                    }
                    if (found.size >= 10_000) break
                }
            }
        }
        val channels = LiveTvMetadataBridge.attach(api, found.values.toList())
        return if (channels.any { it.metadata?.number != null }) channels.sortedWith(
            compareBy<LiveChannel>({ it.metadata?.country ?: "ZZ" }, { it.metadata?.number ?: Int.MAX_VALUE })
        ) else channels
    }

    private fun refreshGuide(force: Boolean) {
        val request = GuideRequest(value.channels, guideUrl, guideCountry)
        val owner = profile
        if (value.safeMode || request.channels.isEmpty()) {
            guideJob?.cancel(); guideRequest = null
            _state.value = value.copy(guide = LiveGuide.EMPTY, guideStatus = GuideStatus.NONE)
            return
        }
        if (!force && guideRequest == request && (guideJob?.isActive == true || guideAt > 0L && SystemClock.elapsedRealtime() - guideAt < 15 * 60_000L)) return
        guideJob?.cancel()
        guideRequest = request
        val previousCache = guideCache.toMap()
        _state.value = value.copy(guideStatus = GuideStatus.LOADING)
        guideJob = viewModelScope.launch {
            val result = withContext(Dispatchers.IO) { resolveGuides(request, previousCache, force) }
            if (profile != owner || DataStoreHelper.currentAccount != owner || guideRequest !== request) return@launch
            guideAt = SystemClock.elapsedRealtime()
            guideCache.clear(); guideCache.putAll(result.cache)
            _state.value = value.copy(guide = result.guide, guideStatus = result.status)
        }
    }

    private suspend fun resolveGuides(request: GuideRequest, previous: Map<String, GuideCache>, force: Boolean): GuideResult {
        val candidates = request.channels.associateWith { CountryGuides.candidates(it, request.country, request.custom) }
        val resolved = linkedMapOf<Pair<String,String>, List<TvProgramme>>()
        val retained = LinkedHashMap(previous)
        val attempted = HashSet<String>()
        val now = System.currentTimeMillis()
        val deadline = SystemClock.elapsedRealtime() + 60_000L
        var loaded = false
        val attempts = candidates.values.maxOfOrNull { it.size } ?: 0
        // Resolve one priority level at a time: only channels without a usable schedule need the next feed.
        for (priority in 0 until attempts) {
            val pending = candidates.entries.filter { it.key.key !in resolved && priority < it.value.size }
                .groupBy({ it.value[priority] }, { it.key })
            for ((url, channels) in pending) {
                currentCoroutineContext().ensureActive()
                if (url !in attempted && attempted.size >= 8) continue
                val old = retained.remove(url)
                if (old == null && (url in attempted || SystemClock.elapsedRealtime() >= deadline)) continue
                val fresh = old != null && SystemClock.elapsedRealtime() - old.at < (if (old.guide == null) 5 else 180) * 60_000L
                val cached = if (old != null && (url in attempted || !force && fresh || SystemClock.elapsedRealtime() >= deadline)) old else {
                    val guide = try { downloadGuide(url) } catch (e: CancellationException) { throw e } catch (_: Exception) { null }
                    GuideCache(guide ?: old?.guide, if (guide == null && old?.guide != null) old.at else SystemClock.elapsedRealtime())
                }
                attempted.add(url)
                retained[url] = cached
                while (retained.size > 3) retained.remove(retained.keys.first())
                val guide = cached.guide ?: continue
                loaded = true
                for (channel in channels) {
                    val programmes = guide.programmes(channel).filter { it.end > now - 24 * 60 * 60_000L }
                    if (programmes.any { it.end > now }) resolved[channel.key] = programmes
                }
            }
        }
        val status = when {
            resolved.isNotEmpty() -> GuideStatus.READY
            loaded -> GuideStatus.UNMATCHED
            attempted.isNotEmpty() -> GuideStatus.ERROR
            else -> GuideStatus.NONE
        }
        return GuideResult(LiveGuide.resolved(resolved), status, retained)
    }

    private fun downloadGuide(url: String): LiveGuide {
        val address = requireNotNull(CountryGuides.validUrl(url)?.toHttpUrlOrNull())
        return guideClient.newCall(Request.Builder().url(address).build()).execute().use { response ->
            check(response.isSuccessful)
            val body = requireNotNull(response.body)
            BufferedInputStream(body.byteStream()).use { input ->
                input.mark(2); val gzip = input.read() == 0x1f && input.read() == 0x8b; input.reset()
                if (gzip) GZIPInputStream(input).use { XmlTvGuide.parse(it, System.currentTimeMillis()) }
                else XmlTvGuide.parse(input, System.currentTimeMillis())
            }
        }
    }
}
