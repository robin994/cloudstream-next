package com.lagradost.cloudstream3.ui.search

import android.app.Activity
import android.content.Intent
import android.content.DialogInterface
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.AbsListView
import android.widget.ArrayAdapter
import android.widget.ImageView
import android.widget.ListView
import android.widget.TextView
import android.widget.PopupMenu
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.widget.SearchView
import androidx.core.view.isVisible
import androidx.fragment.app.activityViewModels
import androidx.preference.PreferenceManager
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.RecyclerView
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.view.doOnLayout
import com.google.android.material.bottomsheet.BottomSheetBehavior
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.google.android.material.button.MaterialButton
import com.lagradost.cloudstream3.APIHolder.getApiFromNameNull
import com.lagradost.cloudstream3.AllLanguagesName
import com.lagradost.cloudstream3.AnimeSearchResponse
import com.lagradost.cloudstream3.CloudStreamApp.Companion.removeKey
import com.lagradost.cloudstream3.CloudStreamApp.Companion.removeKeys
import com.lagradost.cloudstream3.CommonActivity.showToast
import com.lagradost.cloudstream3.MainAPI
import com.lagradost.cloudstream3.MainActivity
import com.lagradost.cloudstream3.tracking.CatalogMetadataProvider
import com.lagradost.cloudstream3.tracking.TrackingRegistry
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import com.lagradost.cloudstream3.MainActivity.Companion.afterPluginsLoadedEvent
import com.lagradost.cloudstream3.R
import com.lagradost.cloudstream3.SearchResponse
import com.lagradost.cloudstream3.TvType
import com.lagradost.cloudstream3.databinding.FragmentSearchBinding
import com.lagradost.cloudstream3.databinding.HomeSelectMainpageBinding
import com.lagradost.cloudstream3.mvvm.Resource
import com.lagradost.cloudstream3.mvvm.logError
import com.lagradost.cloudstream3.mvvm.observe
import com.lagradost.cloudstream3.ui.APIRepository
import com.lagradost.cloudstream3.ui.BaseFragment
import com.lagradost.cloudstream3.ui.home.HomeFragment
import com.lagradost.cloudstream3.ui.home.HomeFragment.Companion.bindChips
import com.lagradost.cloudstream3.ui.home.HomeFragment.Companion.currentSpan
import com.lagradost.cloudstream3.ui.home.HomeFragment.Companion.updateChips
import com.lagradost.cloudstream3.ui.home.HomeViewModel
import com.lagradost.cloudstream3.ui.next.BrowseFilter
import com.lagradost.cloudstream3.ui.next.SearchScope
import com.lagradost.cloudstream3.ui.result.ResultFragment
import com.lagradost.cloudstream3.utils.UIHelper.navigate
import com.lagradost.cloudstream3.ui.result.setLinearListLayout
import com.lagradost.cloudstream3.ui.settings.Globals.EMULATOR
import com.lagradost.cloudstream3.ui.settings.Globals.PHONE
import com.lagradost.cloudstream3.ui.settings.Globals.TV
import com.lagradost.cloudstream3.ui.settings.Globals.isLandscape
import com.lagradost.cloudstream3.ui.settings.Globals.isLayout
import com.lagradost.cloudstream3.utils.AppContextUtils.filterProviderByPreferredMedia
import com.lagradost.cloudstream3.utils.AppContextUtils.filterSearchResultByFilmQuality
import com.lagradost.cloudstream3.utils.AppContextUtils.getApiProviderLangSettings
import com.lagradost.cloudstream3.utils.AppContextUtils.getApiSettings
import com.lagradost.cloudstream3.utils.AppContextUtils.ownHide
import com.lagradost.cloudstream3.utils.AppContextUtils.ownShow
import com.lagradost.cloudstream3.utils.AppContextUtils.setDefaultFocus
import com.lagradost.cloudstream3.utils.Coroutines.ioSafe
import com.lagradost.cloudstream3.utils.Coroutines.main
import com.lagradost.cloudstream3.utils.DataStoreHelper
import com.lagradost.cloudstream3.utils.DataStoreHelper.currentAccount
import com.lagradost.cloudstream3.utils.SubtitleHelper
import com.lagradost.cloudstream3.utils.BackPressedCallbackHelper.attachBackPressedCallback
import com.lagradost.cloudstream3.utils.BackPressedCallbackHelper.detachBackPressedCallback
import com.lagradost.cloudstream3.utils.UIHelper.dismissSafe
import com.lagradost.cloudstream3.utils.UIHelper.fixSystemBarsPadding
import com.lagradost.cloudstream3.utils.UIHelper.getSpanCount
import com.lagradost.cloudstream3.utils.UIHelper.hideKeyboard
import java.util.Locale

class SearchFragment : BaseFragment<FragmentSearchBinding>(
    BaseFragment.BindingCreator.Bind(FragmentSearchBinding::bind)
) {
    companion object {
        fun List<SearchResponse>.filterSearchResponse(): List<SearchResponse> {
            return this.filter { response ->
                if (response is AnimeSearchResponse) {
                    val status = response.dubStatus
                    (status.isNullOrEmpty()) || (status.any {
                        APIRepository.dubStatusActive.contains(it)
                    })
                } else {
                    true
                }
            }
        }

        const val SEARCH_QUERY = "search_query"
        fun newInstance(query: String): Bundle {
            return Bundle().apply {
                if (query.isNotBlank()) putString(SEARCH_QUERY, query)
            }
        }
    }

    private val searchViewModel: SearchViewModel by activityViewModels()
    private val homeViewModel: HomeViewModel by activityViewModels()
    private var bottomSheetDialog: BottomSheetDialog? = null

    private val speechRecognizerLauncher =
        registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
            if (result.resultCode == Activity.RESULT_OK) {
                val data: Intent? = result.data
                val matches = data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)
                if (!matches.isNullOrEmpty()) {
                    val recognizedText = matches[0]
                    binding?.mainSearch?.setQuery(recognizedText, true)
                }
            }
        }

    override fun pickLayout(): Int? =
        if (isLayout(TV or EMULATOR)) R.layout.fragment_search_tv else R.layout.fragment_search

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?,
    ): View? {
        activity?.window?.setSoftInputMode(
            WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE
        )
        bottomSheetDialog?.ownShow()
        return super.onCreateView(inflater, container, savedInstanceState)
    }

    override fun onDestroyView() {
        typingJob?.cancel(); typingJob = null
        hideKeyboard()
        bottomSheetDialog?.ownHide()
        activity?.detachBackPressedCallback("SearchFragment")
        super.onDestroyView()
    }

    override fun onResume() {
        super.onResume()
        searchViewModel.clearSuggestions()
        afterPluginsLoadedEvent += ::reloadRepos
    }

    override fun onStop() {
        super.onStop()
        afterPluginsLoadedEvent -= ::reloadRepos
    }

    var selectedSearchTypes = mutableListOf<TvType>()
    var selectedApis = mutableSetOf<String>()
    private var searchScope = SearchScope.ALL
    private var submittedQuery: String? = null
    private var typingJob: Job? = null
    private var restoringQuery = false

    /**
     * Will filter all providers by preferred media and selectedSearchTypes.
     * If that results in no available providers then only filter
     * providers by preferred media
     **/
    fun search(query: String?, saveHistory: Boolean = true, force: Boolean = false) {
        val text = query?.trim().orEmpty()
        if (text.length < 2) return
        typingJob?.cancel()
        context?.let { ctx ->
            // All sources means all currently loaded, language-enabled sources, independent of Home categories.
            val eligible = ctx.getApiSettings().toSet()
            val current = homeViewModel.apiName.value ?: DataStoreHelper.currentHomePage
            val candidates = searchScope.providers(eligible, current, selectedApis)
            val types = if (searchScope == SearchScope.CUSTOM) selectedSearchTypes.toSet() else emptySet()
            val includeCatalog = searchScope == SearchScope.ALL
            submittedQuery = text
            if (!force && searchViewModel.sameRequest(text, candidates, includeCatalog, types)) {
                if (saveHistory) searchViewModel.rememberQuery(text)
                return
            }
            searchViewModel.clearSuggestions()
            (binding?.searchMasterRecycler?.adapter as? SearchGridAdapter)?.let { it.clearLoading(); it.submitList(emptyList()) }
            binding?.searchMasterRecycler?.scrollToPosition(0)
            searchViewModel.searchAndCancel(text, providersActive = candidates,
                browseFilter = BrowseFilter(), strictProviders = true, includeCatalog = includeCatalog,
                types = types, saveHistory = saveHistory)
        }
    }

    // Null if defined as a variable
    // This needs to be run after view created

    private fun reloadRepos(success: Boolean = false) = main {
        searchViewModel.reloadRepos()
        if (success) submittedQuery?.let { search(it, saveHistory = false) }
        context?.filterProviderByPreferredMedia(hasHomePageIsRequired = false)?.let { validAPIs ->
            bindChips(
                binding?.tvtypesChipsScroll?.tvtypesChips,
                selectedSearchTypes,
                validAPIs.flatMap { api -> api.supportedTypes }.distinct()
            ) { list ->
                if (selectedSearchTypes.toSet() != list.toSet()) {
                    DataStoreHelper.searchPreferenceTags = list
                    selectedSearchTypes.clear()
                    selectedSearchTypes.addAll(list)
                    search(binding?.mainSearch?.query?.toString())
                }
            }
        }
    }

    override fun fixLayout(view: View) {
        fixSystemBarsPadding(
            view,
            padBottom = isLandscape(),
            padLeft = isLayout(TV or EMULATOR)
        )

        // Fix grid
        currentSpan = view.context.getSpanCount()
        binding?.searchAutofitResults?.spanCount = if (isLayout(TV or EMULATOR)) 4 else currentSpan
        HomeFragment.configEvent.invoke()
    }

    override fun onBindingCreated(
        binding: FragmentSearchBinding,
        savedInstanceState: Bundle?
    ) {
        reloadRepos()
        // Categories are exposed by the global navigation bar. Keep the legacy
        // chips bound for saved preferences and the advanced source selector.
        binding.tvtypesChipsScroll.root.visibility = View.GONE
        binding.apply {
            searchRoot.findViewById<TextView>(androidx.appcompat.R.id.search_src_text)?.tag = "tv_no_focus_tag"
            searchAutofitResults.isVisible = false // legacy binding, kept for upstream compatibility
            searchLoadingBar.alpha = 0f
        }

        binding.voiceSearch.setOnClickListener { searchView ->
            searchView?.context?.let { ctx ->
                try {
                    if (!SpeechRecognizer.isRecognitionAvailable(ctx)) {
                        showToast(R.string.speech_recognition_unavailable)
                    } else {
                        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                            putExtra(
                                RecognizerIntent.EXTRA_LANGUAGE_MODEL,
                                RecognizerIntent.LANGUAGE_MODEL_FREE_FORM
                            )
                            putExtra(RecognizerIntent.EXTRA_LANGUAGE, Locale.getDefault())
                            putExtra(
                                RecognizerIntent.EXTRA_PROMPT,
                                ctx.getString(R.string.begin_speaking)
                            )
                        }
                        speechRecognizerLauncher.launch(intent)
                    }
                } catch (_: Throwable) {
                    // launch may throw
                    showToast(R.string.speech_recognition_unavailable)
                }
            }
        }

        val searchExitIcon =
            binding.mainSearch.findViewById<ImageView>(androidx.appcompat.R.id.search_close_btn)

        selectedApis = DataStoreHelper.searchPreferenceProviders.toMutableSet()

        searchScope = searchViewModel.searchScope
        fun updateScopeLabel() {
            val current = homeViewModel.apiName.value ?: DataStoreHelper.currentHomePage
            val currentAvailable = getApiFromNameNull(current) != null
            binding.nextSearchScope.setText(when (searchScope) {
                SearchScope.ALL -> R.string.next_search_scope_all_short
                SearchScope.CURRENT -> R.string.next_search_scope_current_short
                SearchScope.CUSTOM -> R.string.next_search_scope_custom_short
            })
            binding.nextSearchScope.contentDescription = when (searchScope) {
                SearchScope.ALL -> getString(R.string.next_search_scope_all)
                SearchScope.CUSTOM -> getString(R.string.next_search_scope_custom)
                SearchScope.CURRENT -> if (currentAvailable) getString(R.string.next_search_current_named, current) else getString(R.string.next_search_no_source)
            }
        }
        fun changeScope(scope: SearchScope) {
            searchScope = scope
            searchViewModel.searchScope = scope
            updateScopeLabel()
            submittedQuery?.let { search(it, saveHistory = false, force = true) }
        }
        binding.nextSearchScope.setOnClickListener { anchor ->
            PopupMenu(requireContext(), anchor).apply {
                val current = homeViewModel.apiName.value ?: DataStoreHelper.currentHomePage
                val available = getApiFromNameNull(current) != null
                menu.add(0, 1, 0, R.string.next_search_scope_all).isCheckable = true
                menu.add(0, 2, 1, if (available) getString(R.string.next_search_current_named, current) else getString(R.string.next_search_no_source)).apply { isCheckable = true; isEnabled = available }
                menu.add(0, 3, 2, R.string.next_search_scope_custom).isCheckable = true
                menu.setGroupCheckable(0, true, true)
                menu.findItem(searchScope.ordinal + 1).isChecked = true
                setOnMenuItemClickListener { item ->
                    if (item.itemId == 3) binding.searchFilter.performClick()
                    else changeScope(if (item.itemId == 1) SearchScope.ALL else SearchScope.CURRENT)
                    true
                }
                show()
            }
        }
        updateScopeLabel()

        binding.searchFilter.setOnClickListener { searchView ->
            searchView?.context?.let { ctx ->
                val validAPIs = com.lagradost.cloudstream3.APIHolder.apis.withLock { com.lagradost.cloudstream3.APIHolder.apis.filter { it.name in ctx.getApiSettings() } }
                var currentValidApis = listOf<MainAPI>()
                val currentSelectedApis = if (selectedApis.isEmpty() && searchScope != SearchScope.CUSTOM) validAPIs.map { it.name }
                    .toMutableSet() else selectedApis.toMutableSet()

                val builder =
                    BottomSheetDialog(ctx)

                builder.behavior.state = BottomSheetBehavior.STATE_EXPANDED

                val selectMainpageBinding: HomeSelectMainpageBinding =
                    HomeSelectMainpageBinding.inflate(
                        builder.layoutInflater,
                        null,
                        false
                    )
                builder.setContentView(selectMainpageBinding.root)
                builder.show()
                builder.let { dialog ->
                    var applied = false
                    val previousSelectedApis = selectedApis.toSet()
                    val previousSelectedSearchTypes = selectedSearchTypes.toSet()

                    val isMultiLang = ctx.getApiProviderLangSettings().let { set ->
                        set.size > 1 || set.contains(AllLanguagesName)
                    }

                    val cancelBtt = dialog.findViewById<MaterialButton>(R.id.cancel_btt)
                    val applyBtt = dialog.findViewById<MaterialButton>(R.id.apply_btt)

                    val listView = dialog.findViewById<ListView>(R.id.listview1)
                    val arrayAdapter = ArrayAdapter<String>(ctx, R.layout.sort_bottom_single_choice)
                    listView?.adapter = arrayAdapter
                    listView?.choiceMode = AbsListView.CHOICE_MODE_MULTIPLE

                    listView?.setOnItemClickListener { _, _, i, _ ->
                        if (currentValidApis.isNotEmpty()) {
                            val api = currentValidApis[i].name
                            if (currentSelectedApis.contains(api)) {
                                listView.setItemChecked(i, false)
                                currentSelectedApis -= api
                            } else {
                                listView.setItemChecked(i, true)
                                currentSelectedApis += api
                            }
                        }
                    }

                    fun updateList(types: List<TvType>) {
                        arrayAdapter.clear()
                        currentValidApis = validAPIs.filter { api ->
                            api.supportedTypes.any {
                                types.contains(it)
                            }
                        }.sortedBy { it.name.lowercase() }

                        val names = currentValidApis.map {
                            if (isMultiLang) "${
                                SubtitleHelper.getFlagFromIso(
                                    it.lang
                                )?.plus(" ") ?: ""
                            }${it.name}" else it.name
                        }
                        for ((index, api) in currentValidApis.map { it.name }.withIndex()) {
                            listView?.setItemChecked(index, currentSelectedApis.contains(api))
                        }

                        //arrayAdapter.notifyDataSetChanged()
                        arrayAdapter.addAll(names)
                        arrayAdapter.notifyDataSetChanged()
                    }

                    bindChips(
                        selectMainpageBinding.tvtypesChipsScroll.tvtypesChips,
                        selectedSearchTypes,
                        validAPIs.flatMap { api -> api.supportedTypes }.distinct()
                    ) { list ->
                        updateList(list)

                        // refresh selected chips in main chips
                        if (selectedSearchTypes.toSet() != list.toSet()) {
                            selectedSearchTypes.clear()
                            selectedSearchTypes.addAll(list)
                            updateChips(
                                binding.tvtypesChipsScroll.tvtypesChips,
                                selectedSearchTypes
                            )

                        }
                    }


                    cancelBtt?.setOnClickListener {
                        dialog.dismissSafe()
                    }

                    cancelBtt?.setOnClickListener {
                        dialog.dismissSafe()
                    }

                    applyBtt?.setOnClickListener {
                        applied = true
                        dialog.dismissSafe()
                    }

                    dialog.setOnDismissListener {
                        if (applied) {
                            DataStoreHelper.searchPreferenceProviders = currentSelectedApis.toList()
                            DataStoreHelper.searchPreferenceTags = selectedSearchTypes.toList()
                            selectedApis = currentSelectedApis
                            changeScope(SearchScope.CUSTOM)
                        } else {
                            selectedApis = previousSelectedApis.toMutableSet()
                            selectedSearchTypes = previousSelectedSearchTypes.toMutableList()
                        }
                    }
                    updateList(selectedSearchTypes.toList())
                }
            }
        }

        val settingsManager = context?.let { PreferenceManager.getDefaultSharedPreferences(it) }
        val groupDuplicates = settingsManager?.getBoolean("advanced_search", true) ?: true
        // The live result grid replaces the separate suggestions overlay during typing.

        selectedSearchTypes = DataStoreHelper.searchPreferenceTags.toMutableList()

        if (!isLayout(PHONE)) {
            binding.searchFilter.isFocusable = true
            binding.searchFilter.isFocusableInTouchMode = true
        }

        // A visible focus ring is needed on TV because the internal edit field
        // opts out of the global animated outline.
        binding.mainSearch.setOnQueryTextFocusChangeListener { _, hasFocus ->
            binding.mainSearch.isActivated = hasFocus
            if (isLayout(PHONE) && !hasFocus) {
                searchViewModel.clearSuggestions()
            }
        }

        val isTv = isLayout(TV or EMULATOR)
        fun updateResultsFocus() {
            if (!isTv) return
            val history = if (binding.searchSuggestionsRecycler.isVisible) R.id.search_suggestions_recycler else R.id.search_history_recycler
            val result = when {
                binding.searchMasterRecycler.isVisible && (binding.searchMasterRecycler.adapter?.itemCount ?: 0) > 0 -> R.id.search_master_recycler
                else -> View.NO_ID
            }
            val down = if ((binding.searchHistoryRecycler.adapter?.itemCount ?: 0) > 1 || binding.searchSuggestionsRecycler.isVisible) history else result
            binding.mainSearch.nextFocusDownId = down
            binding.mainSearch.findViewById<View>(androidx.appcompat.R.id.search_src_text)?.apply {
                nextFocusDownId = down
                nextFocusUpId = R.id.next_nav_search
            }
            binding.nextSearchScope.nextFocusDownId = down
            binding.searchFilter.nextFocusDownId = down
            binding.searchFilter.nextFocusRightId = result
            binding.searchHistoryRecycler.nextFocusRightId = result
            binding.searchSuggestionsRecycler.nextFocusRightId = result
            binding.searchHistoryRecycler.setLinearListLayout(isHorizontal = false, nextRight = result, nextUp = R.id.main_search)
            binding.searchMasterRecycler.nextFocusLeftId = history
        }
        updateResultsFocus()


        binding.mainSearch.setOnQueryTextListener(object : SearchView.OnQueryTextListener {
            override fun onQueryTextSubmit(query: String): Boolean {
                search(query, saveHistory = true)
                searchViewModel.clearSuggestions()
                if (isTv) binding.searchHistoryRecycler.isVisible = true

                binding.mainSearch.let {
                    hideKeyboard(it)
                }

                return true
            }

            override fun onQueryTextChange(newText: String): Boolean {
                typingJob?.cancel()
                val text = newText.trim()
                val showHistory = text.isBlank()
                if (!restoringQuery) {
                    if (text != submittedQuery) {
                        submittedQuery = null
                        searchViewModel.clearSearch()
                    }
                    if (text.length >= 2 && text != submittedQuery) {
                        typingJob = viewLifecycleOwner.lifecycleScope.launch {
                            delay(750)
                            if (binding.mainSearch.query.toString().trim() == text) search(text, saveHistory = false)
                        }
                    }
                }
                if (showHistory) searchViewModel.updateHistory()
                searchViewModel.clearSuggestions()
                binding.apply {
                    searchHistoryRecycler.isVisible = isTv || showHistory
                    nextSearchStatus.isVisible = !restoringQuery && (text.length < 2 || text != submittedQuery)
                    nextSearchStatus.setText(if (text.length >= 2) R.string.next_search_loading else R.string.next_search_idle)
                    searchMasterRecycler.isVisible = !showHistory
                    searchAutofitResults.isVisible = false
                    searchSuggestionsRecycler.isVisible = false
                }
                updateResultsFocus()
                return true
            }
        })

        observe(homeViewModel.apiName) {
            updateScopeLabel()
            if (searchScope == SearchScope.CURRENT) submittedQuery?.let { search(it, saveHistory = false) }
        }

        val manager = SearchGridLayoutManager(binding.searchMasterRecycler, isTv)
        manager.leftTarget = {
            val pane = if (binding.searchSuggestionsRecycler.isVisible) binding.searchSuggestionsRecycler else binding.searchHistoryRecycler
            // Prefer a real focusable history row; otherwise use the source/filter controls.
            val focusables = arrayListOf<View>()
            if (pane.isShown) pane.addFocusables(focusables, View.FOCUS_LEFT)
            focusables.firstOrNull { it.isShown && it.isFocusable && it !== pane } ?: binding.searchFilter
        }
        val masterAdapter = SearchGridAdapter(binding.searchMasterRecycler, { group, callback ->
            submittedQuery?.let(searchViewModel::rememberQuery)
            if (callback.action == SEARCH_ACTION_LOAD && group.items.size > 1) {
                if ((activity as? MainActivity)?.openSourceDetails(group.primary, alternatives = group.items) != true) {
                    activity?.navigate(if (isTv) R.id.global_to_navigation_results_tv else R.id.global_to_navigation_results_phone, ResultFragment.groupedInstance(group))
                }
            } else SearchHelper.handleSearchClickCallback(callback)
        }, { provider ->
            val adapter = binding.searchMasterRecycler.adapter as? SearchGridAdapter
            adapter?.setLoading(provider, true)
            viewLifecycleOwner.lifecycleScope.launch {
                try {
                    val page = withContext(Dispatchers.IO) { searchViewModel.expandAndReturn(provider) }
                    if (page == null) showToast(R.string.next_search_more_failed)
                } finally { adapter?.setLoading(provider, false) }
            }
        }, { entry ->
            submittedQuery?.let(searchViewModel::rememberQuery)
            (activity as? MainActivity)?.openCatalogDetails(entry)
        })
        manager.spanSizeLookup = object : GridLayoutManager.SpanSizeLookup() {
            override fun getSpanSize(position: Int): Int = if (masterAdapter.fullSpan(position)) manager.spanCount else 1
        }
        binding.searchMasterRecycler.apply {
            layoutManager = manager
            adapter = masterAdapter
            itemAnimator = null // avoid focus loss/flicker when a provider joins an existing group
            fun fitGrid() {
                val available = width - paddingLeft - paddingRight
                if (available <= 0) return
                val minCell = ((if (isTv) 116 else 108) * resources.displayMetrics.density + 0.5f).toInt()
                val count = SearchGroups.columns(available, minCell)
                if (manager.spanCount != count) manager.spanCount = count
                masterAdapter.fit(available / count, count)
            }
            addOnLayoutChangeListener { _, left, _, right, _, oldLeft, _, oldRight, _ ->
                if (right - left != oldRight - oldLeft) post { fitGrid() }
            }
            doOnLayout { fitGrid() }
        }

        fun renderResults() {
            val query = submittedQuery
            val list = searchViewModel.resultsFor(query)
            val catalog = searchViewModel.catalogSearch.value?.takeIf { it.query == query && searchScope == SearchScope.ALL }
            val report = searchViewModel.sourceSearch.value?.takeIf { it.query == query }
            val sourceLoading = searchViewModel.searchResponse.value is Resource.Loading
            val loading = query != null && (sourceLoading || catalog?.loading == true || (report?.let { it.finished < it.total } == true))
            val pinned = DataStoreHelper.pinnedProviders.reversedArray()
            val providers = list.entries.sortedWith(compareBy({ entry -> pinned.indexOf(entry.key).let { if (it < 0) Int.MAX_VALUE else it } }, { it.key }))
            val filtered = providers.map { (name, data) ->
                Triple(name, context?.filterSearchResultByFilmQuality(data.list) ?: data.list, data.hasNext)
            }
            val rows = if (query == null) emptyList() else buildList<SearchGridRow> {
                if (!catalog?.items.isNullOrEmpty()) {
                    add(SearchGridRow.Header(getString(R.string.next_search_catalog_header, catalog?.provider.orEmpty())))
                    catalog?.items.orEmpty().forEach { add(SearchGridRow.CatalogTitle(it, catalog?.provider.orEmpty())) }
                }
                if (filtered.any { it.second.isNotEmpty() || it.third } && !catalog?.items.isNullOrEmpty()) add(SearchGridRow.Header(getString(R.string.next_search_source_results)))
                if (groupDuplicates) {
                    if (filtered.size == 1 && filtered.first().second.isNotEmpty() && catalog?.items.isNullOrEmpty()) add(SearchGridRow.Header(filtered.first().first))
                    val items = buildList<SearchResponse> {
                        val longest = filtered.maxOfOrNull { it.second.size } ?: 0
                        for (i in 0 until longest) filtered.forEach { (_, titles, _) -> titles.getOrNull(i)?.let(::add) }
                    }
                    SearchGroups.build(items).forEach { add(SearchGridRow.Title(it)) }
                    filtered.filter { it.third }.forEach { add(SearchGridRow.More(it.first)) }
                } else for ((provider, titles, more) in filtered) {
                    if (titles.isEmpty() && !more) continue
                    add(SearchGridRow.Header(provider))
                    SearchGroups.build(titles, merge = false).forEach { add(SearchGridRow.Title(it)) }
                    if (more) add(SearchGridRow.More(provider))
                }
            }
            masterAdapter.submitList(rows) { updateResultsFocus() }
            searchExitIcon?.alpha = if (loading) 0f else 1f
            binding.searchLoadingBar.alpha = if (loading) 1f else 0f
            val pendingText = binding.mainSearch.query.toString().trim().length >= 2 && query == null
            binding.nextSearchStatus.apply {
                isVisible = rows.isEmpty() && (query != null || isTv || pendingText)
                setText(when {
                    loading || pendingText -> R.string.next_search_loading
                    query == null -> R.string.next_search_idle
                    catalog?.failed == true || (report?.failures ?: 0) > 0 -> R.string.next_search_failed_partial
                    report?.total == 0 && catalog?.provider == null -> R.string.next_search_no_source
                    else -> R.string.next_search_empty
                })
            }
        }
        observe(searchViewModel.currentSearch) { renderResults() }
        observe(searchViewModel.searchResponse) { renderResults() }
        observe(searchViewModel.catalogSearch) { renderResults() }
        observe(searchViewModel.sourceSearch) { renderResults() }

        val historyAdapter = SearchHistoryAdaptor { click ->
            val searchItem = click.item
            when (click.clickAction) {
                SEARCH_HISTORY_OPEN -> {
                    if (searchItem == null) return@SearchHistoryAdaptor
                    searchViewModel.clearSearch()
                    if (searchItem.type.isNotEmpty())
                        updateChips(
                            binding.tvtypesChipsScroll.tvtypesChips,
                            searchItem.type.toMutableList()
                        )
                    binding.mainSearch.setQuery(searchItem.searchText, true)
                }

                SEARCH_HISTORY_REMOVE -> {
                    if (searchItem == null) return@SearchHistoryAdaptor
                    removeKey("$currentAccount/$SEARCH_HISTORY_KEY", searchItem.key)
                    searchViewModel.updateHistory()
                }

                SEARCH_HISTORY_CLEAR -> {
                    // Show confirmation dialog (from footer button)
                    activity?.let { ctx ->
                        val builder: AlertDialog.Builder = AlertDialog.Builder(ctx)
                        val dialogClickListener =
                            DialogInterface.OnClickListener { _, which ->
                                when (which) {
                                    DialogInterface.BUTTON_POSITIVE -> {
                                        removeKeys("$currentAccount/$SEARCH_HISTORY_KEY")
                                        searchViewModel.updateHistory()
                                    }

                                    DialogInterface.BUTTON_NEGATIVE -> {
                                    }
                                }
                            }

                        try {
                            builder.setTitle(R.string.clear_history).setMessage(
                                ctx.getString(R.string.delete_message).format(
                                    ctx.getString(R.string.history)
                                )
                            )
                                .setPositiveButton(R.string.sort_clear, dialogClickListener)
                                .setNegativeButton(R.string.cancel, dialogClickListener)
                                .show().setDefaultFocus()
                        } catch (e: Exception) {
                            logError(e)
                        }
                    }
                }

                else -> {
                    // wth are you doing???
                }
            }
        }

        val suggestionAdapter = SearchSuggestionAdapter { callback ->
            when (callback.clickAction) {
                SEARCH_SUGGESTION_CLICK -> {
                    // Search directly
                    binding.mainSearch.setQuery(callback.suggestion, true)
                    searchViewModel.clearSuggestions()
                }
                SEARCH_SUGGESTION_FILL -> {
                    // Fill the search box without searching
                    binding.mainSearch.setQuery(callback.suggestion, false)
                }
                SEARCH_SUGGESTION_CLEAR -> {
                    // Clear suggestions (from footer button)
                    searchViewModel.clearSuggestions()
                }
            }
        }

        binding.apply {
            searchHistoryRecycler.adapter = historyAdapter
            searchHistoryRecycler.setLinearListLayout(isHorizontal = false, nextUp = R.id.main_search)
            //searchHistoryRecycler.layoutManager = GridLayoutManager(context, 1)

            // Setup suggestions RecyclerView
            searchSuggestionsRecycler.adapter = suggestionAdapter
            searchSuggestionsRecycler.layoutManager = LinearLayoutManager(context)

            // Automatically search the specified query, this allows the app search to launch from intent
            var sq =
                arguments?.getString(SEARCH_QUERY) ?: savedInstanceState?.getString(SEARCH_QUERY)
            if (sq.isNullOrBlank()) {
                sq = MainActivity.nextSearchQuery
            }

            sq?.let { query ->
                if (query.isBlank()) return@let

                // Queries are dropped if you are submitted before layout finishes
                mainSearch.doOnLayout {
                    mainSearch.setQuery(query, true)
                }
                // Clear the query as to not make it request the same query every time the page is opened
                arguments?.remove(SEARCH_QUERY)
                savedInstanceState?.remove(SEARCH_QUERY)
                MainActivity.nextSearchQuery = null
            }
        }

        observe(searchViewModel.currentHistory) { list ->
            (binding.searchHistoryRecycler.adapter as? SearchHistoryAdaptor?)?.submitList(list) { updateResultsFocus() }
             // Scroll to top to show newest items (list is sorted by newest first)
            if (list.isNotEmpty()) {
                binding.searchHistoryRecycler.scrollToPosition(0)
            }
        }

        // Observe search suggestions
        observe(searchViewModel.searchSuggestions) { suggestions ->
            val hasSuggestions = suggestions.isNotEmpty()
            binding.searchSuggestionsRecycler.isVisible = hasSuggestions
            (binding.searchSuggestionsRecycler.adapter as? SearchSuggestionAdapter?)?.submitList(suggestions) { updateResultsFocus() }
            updateResultsFocus()

            // On non-phone layouts, redirect focus and handle back button
            if (!isLayout(PHONE)) {
                if (hasSuggestions) {
                    // Attach back button callback to clear suggestions
                    activity?.attachBackPressedCallback("SearchFragment") {
                        searchViewModel.clearSuggestions()
                    }
                } else {
                    // Detach back button callback when no suggestions
                    activity?.detachBackPressedCallback("SearchFragment")
                }
            }
        }

        if (binding.mainSearch.query.isBlank() && MainActivity.nextSearchQuery.isNullOrBlank() && arguments?.getString(SEARCH_QUERY).isNullOrBlank()) {
            searchViewModel.lastQuery?.takeIf { it.isNotBlank() }?.let { query ->
                submittedQuery = query
                restoringQuery = true
                binding.mainSearch.setQuery(query, false)
                restoringQuery = false
                searchViewModel.clearSuggestions()
                renderResults()
            }
        }
        searchViewModel.updateHistory()
        viewLifecycleOwner.lifecycleScope.launch {
            TrackingRegistry.providers.revision.collect {
                val query = submittedQuery ?: return@collect
                if (searchScope == SearchScope.ALL && searchViewModel.catalogSearch.value?.provider == null && TrackingRegistry.active(currentAccount) is CatalogMetadataProvider) search(query, saveHistory = false, force = true)
            }
        }
        if (isTv) {
            binding.mainSearch.findViewById<View>(androidx.appcompat.R.id.search_src_text)?.requestFocus()
            updateResultsFocus()
        }
    }
}
