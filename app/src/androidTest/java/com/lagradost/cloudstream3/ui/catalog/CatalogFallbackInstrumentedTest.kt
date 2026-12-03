package com.lagradost.cloudstream3.ui.catalog

import androidx.preference.PreferenceManager
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.lagradost.cloudstream3.APIHolder
import com.lagradost.cloudstream3.AllLanguagesName
import com.lagradost.cloudstream3.MainAPI
import com.lagradost.cloudstream3.R
import com.lagradost.cloudstream3.SearchResponse
import com.lagradost.cloudstream3.SubtitleFile
import com.lagradost.cloudstream3.TvType
import com.lagradost.cloudstream3.newMovieLoadResponse
import com.lagradost.cloudstream3.newMovieSearchResponse
import com.lagradost.cloudstream3.tracking.TrackingKind
import com.lagradost.cloudstream3.tracking.TrackingTitle
import com.lagradost.cloudstream3.ui.player.LOADTYPE_INAPP
import com.lagradost.cloudstream3.ui.player.VideoLink
import com.lagradost.cloudstream3.utils.Coroutines.atomicListOf
import com.lagradost.cloudstream3.utils.DataStoreHelper
import com.lagradost.cloudstream3.utils.ExtractorLink
import com.lagradost.cloudstream3.utils.ExtractorLinkType
import com.lagradost.cloudstream3.utils.newExtractorLink
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.util.UUID

/** Synthetic providers only, no remote media or real provider requests. */
@RunWith(AndroidJUnit4::class)
class CatalogFallbackInstrumentedTest {
    @Test fun noLinksAndExhaustedMirrorsMoveToNextProvider() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val prefs = PreferenceManager.getDefaultSharedPreferences(context)
        val langKey = context.getString(R.string.provider_lang_key)
        val mediaKey = context.getString(R.string.prefer_media_type_key)
        val oldLanguages = prefs.getStringSet(langKey, null)?.toSet()
        val oldMedia = prefs.getStringSet(mediaKey, null)?.toSet()
        val profile = DataStoreHelper.currentAccount
        val oldPrimary = CatalogPlaybackPreferences.primary(profile)
        val oldApis = APIHolder.apis
        val title = "Catalog fixture ${UUID.randomUUID()}"
        val attempts = java.util.Collections.synchronizedList(mutableListOf<String>())
        fun fixture(label: String, hasLinks: Boolean) = object : MainAPI() {
            override var name = label
            override var mainUrl = "https://${label.lowercase()}.invalid"
            override val supportedTypes = setOf(TvType.Movie)
            override suspend fun search(query: String): List<SearchResponse> = if (query == title) listOf(newMovieSearchResponse(title, "$mainUrl/movie", fix = false) { year = 2024 }) else emptyList()
            override suspend fun load(url: String) = newMovieLoadResponse(title, url, TvType.Movie, "$mainUrl/media") { year = 2024 }
            override suspend fun loadLinks(data: String, isCasting: Boolean, subtitleCallback: (SubtitleFile) -> Unit, callback: (ExtractorLink) -> Unit): Boolean {
                attempts.add(name)
                if (hasLinks) callback(newExtractorLink(name, name, "$mainUrl/test.mp4", ExtractorLinkType.VIDEO))
                return hasLinks
            }
        }
        val a = fixture("FixtureA", false)
        val b = fixture("FixtureB", true)
        val c = fixture("FixtureC", true)
        try {
            prefs.edit().putStringSet(langKey, setOf(AllLanguagesName)).putStringSet(mediaKey, setOf(TvType.Anime.ordinal.toString())).commit()
            APIHolder.apis = atomicListOf<MainAPI>(a, b, c)
            APIHolder.apiMap = null
            CatalogPlaybackPreferences.setPrimary(profile, a.name)
            val resolver = CatalogResolver(context, TrackingTitle(title, TrackingKind.MOVIE, 2024, emptyMap()))
            assertEquals(listOf(a.name, b.name, c.name), resolver.names)
            val (index, resolved) = requireNotNull(resolver.first(CatalogCoordinates()) {})
            assertEquals(0, index)
            assertTrue(attempts.isEmpty()) // no link loading while resolving metadata
            val generator = CatalogPlaybackGenerator(resolver, index, resolved)
            val links = mutableListOf<VideoLink>()
            assertTrue(generator.generateLinks(true, LOADTYPE_INAPP, { links.add(it) }, {}, 0, false))
            assertEquals(listOf(a.name,b.name), attempts.toList())
            assertEquals(b.name, links.single().first?.source)
            val stableId = generator.getId(0)
            // Same action the real player takes after all mirrors from B fail.
            assertTrue(generator.nextProvider(0))
            links.clear()
            assertTrue(generator.generateLinks(true, LOADTYPE_INAPP, { links.add(it) }, {}, 0, false))
            assertEquals(c.name, links.single().first?.source)
            assertEquals(stableId, generator.getId(0))
            assertFalse(generator.nextProvider(0))
        } finally {
            APIHolder.apis = oldApis; APIHolder.apiMap = null
            CatalogPlaybackPreferences.setPrimary(profile, oldPrimary)
            val editor = prefs.edit()
            if (oldLanguages == null) editor.remove(langKey) else editor.putStringSet(langKey, oldLanguages)
            if (oldMedia == null) editor.remove(mediaKey) else editor.putStringSet(mediaKey, oldMedia)
            editor.commit()
        }
    }
    @Test fun exactSourcePageKeepsNativeEpisodeIdWithoutAnotherSearch() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val profile = DataStoreHelper.currentAccount
        val oldApis = APIHolder.apis
        val name = "Fixture source page"
        var searches = 0
        val fixture = object : MainAPI() {
            override var name = "FixtureExact"
            override var mainUrl = "https://exact.invalid"
            override val supportedTypes = setOf(TvType.Movie)
            override suspend fun search(query: String): List<SearchResponse> { searches++; return emptyList() }
        }
        try {
            APIHolder.apis = atomicListOf<MainAPI>(fixture); APIHolder.apiMap = null
            val page = fixture.newMovieLoadResponse(name, "https://exact.invalid/title", TvType.Movie, "fixture") { year = 2025 }
            val target = TrackingTitle(name, TrackingKind.MOVIE, 2025, emptyMap())
            val resolver = CatalogResolver(context, target, knownPage = page)
            val result = requireNotNull(resolver.first(CatalogCoordinates()) {})
            assertEquals(0, searches); assertEquals(page.url, result.second.page.url)
            assertEquals(result.second.episodes.single().id, CatalogPlaybackGenerator(resolver, result.first, result.second).getId(0))
        } finally { APIHolder.apis = oldApis; APIHolder.apiMap = null }
    }

}
