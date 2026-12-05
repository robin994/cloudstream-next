package com.lagradost.cloudstream3.ui.catalog

import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.lagradost.cloudstream3.APIHolder
import com.lagradost.cloudstream3.AnimeLoadResponse
import com.lagradost.cloudstream3.LoadResponse.Companion.getMalId
import com.lagradost.cloudstream3.MainActivity
import com.lagradost.cloudstream3.mvvm.Resource
import com.lagradost.cloudstream3.tracking.CatalogLocalizedEpisodeProvider
import com.lagradost.cloudstream3.tracking.CatalogMetadataProvider
import com.lagradost.cloudstream3.tracking.TrackingKind
import com.lagradost.cloudstream3.tracking.TrackingRegistry
import com.lagradost.cloudstream3.tracking.TrackingTitle
import com.lagradost.cloudstream3.ui.APIRepository
import com.lagradost.cloudstream3.utils.DataStoreHelper
import com.lagradost.cloudstream3.utils.FillerEpisodeCheck
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class AnimeFillerInstrumentedTest {
    @Test fun bundledFillerDatabaseCanResolveConanByVerifiedIds() {
        val canonical = requireNotNull(FillerEpisodeCheck.canonicalMedia(mapOf("mal" to "235")))
        assertEquals("tt0131179",canonical.ids["imdb"])
        assertTrue(6 in canonical.fillers)
        assertTrue(14 in canonical.fillers)
        assertFalse(13 in canonical.fillers)
        assertEquals(canonical,FillerEpisodeCheck.canonicalMedia(mapOf("imdb" to "tt0131179","tvdb" to "72454")))
        assertNull(FillerEpisodeCheck.canonicalMedia(mapOf("mal" to "235","tvdb" to "99999")))
        assertEquals(setOf(1 to 6,1 to 15),AnimeEpisodeIdentity(mapOf((1 to 6) to 6,(1 to 14) to 13,(1 to 15) to 14)).fillerCoordinates(canonical.fillers))
    }

    /** Metadata-only diagnostic; never opens or tests playback links. */
    @Test fun liveConanFillerAndItalianMetadata(): Unit = runBlocking {
        assumeTrue(InstrumentationRegistry.getArguments().getString("liveConanMetadata") == "true")
        ActivityScenario.launch(MainActivity::class.java).use {
            val host = withTimeout(30_000L) {
                var api = APIHolder.getApiFromNameNull("AnimeUnity")
                while (api == null) { delay(250); api = APIHolder.getApiFromNameNull("AnimeUnity") }
                requireNotNull(api)
            }
            val repo = APIRepository(host)
            val items = (repo.search("Detective Conan",1) as? Resource.Success)?.value?.items.orEmpty()
            val selected = requireNotNull(items.firstOrNull { it.url.substringBefore('?').trimEnd('/').substringAfterLast('/').substringAfter('-') == "detective-conan" })
            val page = requireNotNull((repo.load(selected.url) as? Resource.Success)?.value as? AnimeLoadResponse)
            assertEquals("235",page.getMalId())
            val explicit = requireNotNull(AnimeEpisodeIdentity.explicit(page))
            assertEquals(13,explicit.canonical(1,14)); assertEquals(14,explicit.canonical(1,15))
            val fillers = AnimeEpisodeIdentity.fillers(page,allowNetwork=false)
            assertTrue("Italian episode 15 must be filler",1 to 15 in fillers)
            assertFalse("Italian episode 14 is not a filler",1 to 14 in fillers)
            android.util.Log.i("NextConanSmoke","AnimeUnity regional filler count=${fillers.size}; IT14=canon, IT15=filler")
            val provider = withTimeout(20_000L) {
                var active = TrackingRegistry.active(DataStoreHelper.currentAccount)
                while (active == null) { delay(250); active = TrackingRegistry.active(DataStoreHelper.currentAccount) }
                requireNotNull(active)
            }
            val identity = TrackingRegistry.identity(DataStoreHelper.currentAccount)
            val media = EpisodeTitleCatalog.crossReference(TrackingTitle("Detective Conan",TrackingKind.ANIME,1996,mapOf("mal" to "235")))
            val detail = (provider as CatalogMetadataProvider).details(identity,media,"it")
            val metadataProvider = provider as CatalogLocalizedEpisodeProvider
            val rows = metadataProvider.episodeMetadata(identity,media,1,"it")
            val localized = metadataProvider.localizedEpisodeMetadata(identity,media,1,"it")
            val tracker = EpisodeTitleCatalog.trackerFillers(media,rows)
            android.util.Log.i("NextConanSmoke","Trakt title translation=${!detail?.localizedOverview.isNullOrBlank()}, season 1 Italian descriptions=${localized.count { !it.overview.isNullOrBlank() }}/${localized.size}, filler coordinates=${tracker.size}")
            assertNotNull("Trakt must resolve the anime by cross IDs",detail)
            assertTrue("Tracker filler mapping must not be empty",tracker.isNotEmpty())
            val order = EpisodeTitleCatalog.anime(page,EpisodeTitleCatalog.localMetadata(page))
            val descriptions = EpisodeTitleCatalog.localizedSourceEpisodes(order,media,(1..10).map { 1 to it }.toSet(),localized)
            android.util.Log.i("NextConanSmoke","Italian source overview mappings=${descriptions.values.count { !it.overview.isNullOrBlank() }}")
            Unit
        }
    }
}
