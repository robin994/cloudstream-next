package com.lagradost.cloudstream3.ui.catalog

import com.lagradost.cloudstream3.newAnimeLoadResponse
import com.lagradost.cloudstream3.newTvSeriesLoadResponse
import com.lagradost.cloudstream3.newEpisode
import com.lagradost.cloudstream3.ui.result.getId
import androidx.preference.PreferenceManager
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.lagradost.cloudstream3.APIHolder
import com.lagradost.cloudstream3.AllLanguagesName
import com.lagradost.cloudstream3.MainAPI
import com.lagradost.cloudstream3.MainActivity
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
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeout
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.util.UUID

/** Synthetic providers only, no remote media or real provider requests. */
@RunWith(AndroidJUnit4::class)
class CatalogFallbackInstrumentedTest {
    /** Opt-in diagnostic; only title/episode metadata, never requests playback links. */
    @Test fun liveEpisodeMetadataMapping() = runBlocking {
        val args = InstrumentationRegistry.getArguments()
        assumeTrue(args.getString("liveMetadata") == "true")
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        ActivityScenario.launch(MainActivity::class.java).use {
            val providers = listOf("AnimeUnity","AnimeWorld")
            withTimeout(30_000L) {
                while (providers.any { APIHolder.getApiFromNameNull(it) == null }) delay(250)
            }
            val target = TrackingTitle("One Piece",TrackingKind.ANIME,1999,mapOf("tvdb" to "81797","imdb" to "tt0388629"))
            val coords = CatalogCoordinates(18,4)
            val resolver = CatalogResolver(context,target,trackerEpisodeHint=CatalogEpisodeHint(listOf("Situazione disperata - Scontro finale a Silver Mine"),1468713600000L))
            for (provider in providers) {
                val index = resolver.names.indexOf(provider)
                assertTrue("$provider is not eligible",index >= 0)
                val resolved = withTimeout(50_000L) { resolver.resolve(index,coords) }
                if (resolved == null) {
                    val api = requireNotNull(APIHolder.getApiFromNameNull(provider))
                    val repo = com.lagradost.cloudstream3.ui.APIRepository(api)
                    val result = repo.search(target.title,1)
                    val candidates = (result as? com.lagradost.cloudstream3.mvvm.Resource.Success)?.value?.items.orEmpty()
                        .filter { CatalogIdentity.matchesTitle(it.name,listOf(target.title)) }.take(5)
                    android.util.Log.i("NextEpisodeSmoke","$provider exact candidates: ${candidates.size}")
                    for (candidate in candidates) {
                        val page = (repo.load(candidate.url) as? com.lagradost.cloudstream3.mvvm.Resource.Success)?.value
                        if (page is com.lagradost.cloudstream3.AnimeLoadResponse) {
                            val local = EpisodeTitleCatalog.localMetadata(page)
                            val order = EpisodeTitleCatalog.anime(page,local)
                            val record = EpisodeTitleCatalog.trackerRecord(order,target,coords,CatalogEpisodeHint(listOf("Situazione disperata - Scontro finale a Silver Mine"),1468713600000L))
                            android.util.Log.i("NextEpisodeSmoke","$provider candidate year=${page.year}, type=${page.type}, episodes=${local.size}, max=${local.maxOfOrNull { it.episode }}, episode750=${local.any { it.episode == 750 }}, matched=${order.matches.size}, canonicalRecords=${order.records.size}, ids=${order.seriesIds.keys}, targetRecord=${record?.absolute}, native=${record?.let { EpisodeTitleCatalog.sourceCoordinate(order,it,null) }}, titleMatches=${CatalogPlaybackMatch.title(target,page,null)}")
                        } else android.util.Log.i("NextEpisodeSmoke","$provider candidate type=${page?.type}, loaded=${page != null}")
                    }
                }
                assertNotNull("$provider did not resolve canonical episode 750",resolved)
                val selected = requireNotNull(resolved).episodes[resolved.selectedIndex]
                assertEquals("$provider selected wrong episode",750,selected.episode)
                android.util.Log.i("NextEpisodeSmoke","$provider: ${coords.season}:${coords.episode} -> ${selected.season ?: 1}:${selected.episode}")
            }
        }
    }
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

    @Test fun localResumeKeepsSavedIdWithStaleAudioAndMixedEpisodeNumbers() = runBlocking {
        val context=InstrumentationRegistry.getInstrumentation().targetContext
        val oldApis=APIHolder.apis
        val fixture=object: MainAPI() {
            override var name="FixtureNativeResume"
            override var mainUrl="https://native.invalid"
            override val supportedTypes=setOf(TvType.Anime)
        }
        try {
            APIHolder.apis=atomicListOf<MainAPI>(fixture); APIHolder.apiMap=null
            val page=fixture.newAnimeLoadResponse("Native fixture","https://native.invalid/anime",TvType.Anime) {
                episodes[com.lagradost.cloudstream3.DubStatus.Subbed]=listOf(
                    fixture.newEpisode("https://native.invalid/sub1") { season=2; episode=11 },
                    fixture.newEpisode("https://native.invalid/sub2") { season=2 },
                    fixture.newEpisode("https://native.invalid/sub3") { season=2; episode=13 })
                episodes[com.lagradost.cloudstream3.DubStatus.Dubbed]=listOf(
                    fixture.newEpisode("https://native.invalid/dub1") { season=2; episode=11 },
                    fixture.newEpisode("https://native.invalid/dub2") { season=2 },
                    fixture.newEpisode("https://native.invalid/dub3") { season=2; episode=13 })
            }
            val target=TrackingTitle(page.name,TrackingKind.ANIME,2025,emptyMap())
            val parent=page.getId()
            val id=parent+2+1_000_000+20_000
            val saved=CatalogNativeResume(parent,id,2,2)
            val coordinates=CatalogCoordinates(2,2,com.lagradost.cloudstream3.DubStatus.Subbed)
            val resolver=CatalogResolver(context,target,knownPage=page)
            val result=requireNotNull(resolver.first(coordinates,saved) {})
            assertEquals(com.lagradost.cloudstream3.DubStatus.Dubbed,result.second.audio)
            assertEquals(id,result.second.episodes[result.second.selectedIndex].id)
            assertEquals(2,result.second.episodes[result.second.selectedIndex].episode)
            val repeated=requireNotNull(resolver.resolve(result.first,CatalogCoordinates(2,2,result.second.audio),origin=page))
            assertEquals(id,repeated.episodes[repeated.selectedIndex].id)
            assertNull(CatalogPlaybackMatch.episodes(page,target,coordinates,emptySet(),nativeResume=saved.copy(parentId=parent+1)))
            assertNull(CatalogPlaybackMatch.episodes(page,target,coordinates,emptySet(),nativeResume=saved.copy(episode=13)))
            assertNull(CatalogPlaybackMatch.episodes(page,target,coordinates,emptySet(),nativeResume=saved.copy(episodeId=id+999,episode=null)))
            // Manual audio selection remains explicit, even when a local checkpoint exists.
            val manual=requireNotNull(CatalogPlaybackMatch.episodes(page,target,coordinates,emptySet(),nativeNumbering=true))
            assertEquals(com.lagradost.cloudstream3.DubStatus.Subbed,manual.audio)
            assertNotEquals(id,manual.episodes[manual.selectedIndex].id)
            // Never infer a partial native numbering when resolving an unrelated catalog page.
            assertNull(CatalogPlaybackMatch.episodes(page,target,coordinates,emptySet()))
        } finally { APIHolder.apis=oldApis; APIHolder.apiMap=null }
    }

    @Test fun localSeriesResumeKeepsLegacyPositionalIdWhenEpisodeNumberIsMissing() = runBlocking {
        val context=InstrumentationRegistry.getInstrumentation().targetContext
        val oldApis=APIHolder.apis
        val fixture=object: MainAPI() {
            override var name="FixtureSeriesResume"
            override var mainUrl="https://series.invalid"
            override val supportedTypes=setOf(TvType.TvSeries)
        }
        try {
            APIHolder.apis=atomicListOf<MainAPI>(fixture); APIHolder.apiMap=null
            val page=fixture.newTvSeriesLoadResponse("Series fixture","https://series.invalid/show",TvType.TvSeries,listOf(
                fixture.newEpisode("https://series.invalid/unnumbered") { season=3 },
                fixture.newEpisode("https://series.invalid/numbered") { season=3; episode=8 }))
            val target=TrackingTitle(page.name,TrackingKind.SHOW,2025,emptyMap())
            val parent=page.getId()
            val saved=CatalogNativeResume(parent,parent+300_002,3,1)
            val resolver=CatalogResolver(context,target,knownPage=page)
            val result=requireNotNull(resolver.first(CatalogCoordinates(3,1),saved) {})
            assertEquals(saved.episodeId,result.second.episodes[result.second.selectedIndex].id)
            assertEquals(1,result.second.episodes[result.second.selectedIndex].episode)
            assertEquals(listOf(1,8),result.second.episodes.map { it.episode })
        } finally { APIHolder.apis=oldApis; APIHolder.apiMap=null }
    }

}
