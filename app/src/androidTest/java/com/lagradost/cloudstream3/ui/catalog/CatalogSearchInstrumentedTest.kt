package com.lagradost.cloudstream3.ui.catalog

import android.content.Context
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.lagradost.cloudstream3.APIHolder
import com.lagradost.cloudstream3.utils.DataStore.getSharedPrefs
import androidx.test.platform.app.InstrumentationRegistry
import com.lagradost.cloudstream3.MainAPI
import com.lagradost.cloudstream3.SearchResponse
import com.lagradost.cloudstream3.TvType
import com.lagradost.cloudstream3.newMovieSearchResponse
import com.lagradost.cloudstream3.tracking.CatalogEntry
import com.lagradost.cloudstream3.tracking.CatalogInfo
import com.lagradost.cloudstream3.tracking.CatalogMetadataProvider
import com.lagradost.cloudstream3.tracking.CatalogSection
import com.lagradost.cloudstream3.tracking.TrackingEvent
import com.lagradost.cloudstream3.tracking.TrackingKind
import com.lagradost.cloudstream3.tracking.TrackingRegistry
import com.lagradost.cloudstream3.tracking.TrackingTitle
import com.lagradost.cloudstream3.ui.search.SearchViewModel
import com.lagradost.cloudstream3.utils.Coroutines.atomicListOf
import com.lagradost.cloudstream3.utils.DataStoreHelper
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

/** Local, deterministic search; no video-provider network requests. */
@RunWith(AndroidJUnit4::class)
class CatalogSearchInstrumentedTest {
    @Test fun catalogSearchDoesNotDependOnVideoSourceAndRegistryRefreshes() = runBlocking {
        val profile = DataStoreHelper.currentAccount
        val prefs = InstrumentationRegistry.getInstrumentation().targetContext.getSharedPrefs()
        val selectionKey = "$profile/next_tracking_provider"
        val oldSelection = prefs.getString(selectionKey, null)
        val oldApis = APIHolder.apis
        val owner = "test-catalog-search"
        val query = "Fixture collection"
        val vm = SearchViewModel() // created before the sources are installed
        val metadata = object : CatalogMetadataProvider {
            override val id = "fixture-catalog"
            override val name = "Fixture metadata"
            override fun isConnected(profileId: String) = true
            override fun configure(context: Context, profileId: String, onChanged: Runnable) = Unit
            override fun recommendations(profileId: String, limit: Int) = emptyList<TrackingTitle>()
            override fun history(profileId: String, limit: Int) = emptyList<TrackingEvent>()
            override fun record(profileId: String, event: TrackingEvent) = false
            override fun catalog(profileId: String, section: CatalogSection, limit: Int) = emptyList<CatalogEntry>()
            override fun search(profileId: String, query: String, limit: Int) = listOf(
                CatalogEntry(TrackingTitle("$query one", TrackingKind.MOVIE, 2021, mapOf("trakt" to "101")), null, null, null, null),
                CatalogEntry(TrackingTitle("$query two", TrackingKind.SHOW, 2022, mapOf("trakt" to "102")), null, null, null, null)
            )
            override fun details(profileId: String, media: TrackingTitle, language: String): CatalogInfo? = null
        }
        val source = object : MainAPI() {
            override var name = "Fixture source"
            override var mainUrl = "https://fixture.invalid"
            override val supportedTypes = setOf(TvType.Movie)
            override suspend fun search(query: String): List<SearchResponse> = listOf(newMovieSearchResponse("$query one", "$mainUrl/movie", fix = false) { year = 2021 })
        }
        try {
            TrackingRegistry.providers.register(owner, metadata)
            TrackingRegistry.select(profile, metadata.id)
            APIHolder.apis = atomicListOf<MainAPI>(source)
            APIHolder.apiMap = null
            withContext(Dispatchers.Main) { vm.searchAndCancel(query, providersActive = setOf(source.name), strictProviders = true, includeCatalog = true, saveHistory = false) }
            withTimeout(8000) {
                while (vm.catalogSearch.value?.items?.size != 2 || vm.resultsFor(query)[source.name]?.list?.size != 1) delay(50)
            }
            assertEquals(2, vm.catalogSearch.value?.items?.size)
            assertEquals(1, vm.resultsFor(query)[source.name]?.list?.size)
            withContext(Dispatchers.Main) { vm.searchAndCancel("Other fixture", providersActive = emptySet(), strictProviders = true, includeCatalog = true, saveHistory = false) }
            withTimeout(8000) { while (vm.catalogSearch.value?.query != "Other fixture" || vm.catalogSearch.value?.items?.size != 2) delay(50) }
            assertTrue(vm.resultsFor("Other fixture").isEmpty())
            assertTrue(vm.resultsFor(query).isEmpty())
            assertEquals(2, vm.catalogSearch.value?.items?.size)
        } finally {
            withContext(Dispatchers.Main) { vm.clearSearch() }
            APIHolder.apis = oldApis; APIHolder.apiMap = null
            TrackingRegistry.providers.unregister(owner)
            val editor = prefs.edit()
            if (oldSelection == null) editor.remove(selectionKey) else editor.putString(selectionKey, oldSelection)
            editor.commit() // instrumentation process may be killed immediately on completion
            TrackingRegistry.providers.changed()
        }
    }
}
