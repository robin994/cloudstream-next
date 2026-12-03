package com.lagradost.cloudstream3.ui.catalog

import android.content.Context
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.lagradost.cloudstream3.CloudStreamApp.Companion.removeKeys
import com.lagradost.cloudstream3.TrailerData
import com.lagradost.cloudstream3.TvType
import com.lagradost.cloudstream3.tracking.TasteJournal
import com.lagradost.cloudstream3.tracking.TrackingEvent
import com.lagradost.cloudstream3.tracking.TrackingJournal
import com.lagradost.cloudstream3.tracking.TrackingKind
import com.lagradost.cloudstream3.tracking.TrackingRegistry
import com.lagradost.cloudstream3.tracking.TrackingTasteProvider
import com.lagradost.cloudstream3.tracking.TrackingTitle
import com.lagradost.cloudstream3.utils.DataStoreHelper
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.util.UUID

/** Synthetic profiles, providers and trailer metadata; never send real ratings or history. */
@RunWith(AndroidJUnit4::class)
class CatalogFeedbackInstrumentedTest {
    private val movie = TrackingTitle("Fixture film", TrackingKind.MOVIE, 2025, mapOf("imdb" to "tt1234567"))
    @Test fun reservationAppearsInMyListOnlyAfterPlaybackConfirmation() {
        val profile = "next-test-${UUID.randomUUID()}"
        try {
            CatalogStore.reserve(profile, movie)
            assertTrue(CatalogStore.contains(profile, movie)); assertTrue(CatalogStore.isPending(profile, movie)); assertTrue(CatalogStore.list(profile).isEmpty())
            CatalogStore.confirmPlayback(profile, movie.copy(title = "Translated title"))
            assertFalse(CatalogStore.isPending(profile, movie)); assertEquals(1, CatalogStore.list(profile).size)
            CatalogStore.remove(profile, movie); assertFalse(CatalogStore.contains(profile, movie))
        } finally { removeKeys(profile) }
    }
    @Test fun tasteLatestOpinionAndProviderAcksAreIndependent() = runBlocking {
        val profile = "next-test-${UUID.randomUUID()}"
        val owner = "taste-fixture-${UUID.randomUUID()}"
        val sent = mutableListOf<Boolean?>()
        val provider = object : TrackingTasteProvider {
            override val id = "fixture-taste"
            override val name = "Fixture taste"
            override fun isConnected(profileId: String) = true
            override fun configure(context: Context, profileId: String, onChanged: Runnable) = Unit
            override fun recommendations(profileId: String, limit: Int) = emptyList<TrackingTitle>()
            override fun history(profileId: String, limit: Int) = emptyList<TrackingEvent>()
            override fun record(profileId: String, event: TrackingEvent) = false
            override fun rate(profileId: String, media: TrackingTitle, liked: Boolean?): Boolean { sent.add(liked); return true }
        }
        try {
            TrackingRegistry.providers.register(owner, provider); TrackingRegistry.select(profile, provider.id)
            val identity = TrackingRegistry.identity(profile)
            TasteJournal.choose(profile, movie, true); TasteJournal.choose(profile, movie, false)
            assertEquals(false, TasteJournal.opinion(profile, movie))
            assertEquals(1 to 0, TasteJournal.sync(profile, provider, identity)); assertEquals(listOf(false), sent)
            assertEquals(0 to 0, TasteJournal.sync(profile, provider, identity)); assertEquals(1, sent.size)
            TasteJournal.choose(profile, movie, null); assertNull(TasteJournal.opinion(profile, movie))
            assertEquals(1 to 0, TasteJournal.sync(profile, provider, identity)); assertEquals(listOf(false, null), sent)
        } finally { TrackingRegistry.providers.unregister(owner); removeKeys(profile) }
    }
    @Test fun markWatchedCreatesOnlyTheSelectedEpisodeAndIsIdempotent() {
        val profile = "next-test-${UUID.randomUUID()}"
        val card = DataStoreHelper.ResumeWatchingResult("Fixture show", "https://fixture.invalid/title", "fixture", TvType.TvSeries, null, null, 1337, 42, 4, 2, false)
        try {
            val event = requireNotNull(TrackingJournal.markResume(profile, card))
            assertEquals(2, event.season); assertEquals(4, event.episode)
            assertEquals(event, TrackingJournal.markResume(profile, card)); assertEquals(1, TrackingJournal.events(profile).size)
        } finally { removeKeys(profile) }
    }
    @Test fun previewSettingsArePersistentAndDirectTrailerDoesNotFetchFullContent() = runBlocking {
        val profile = "next-test-${UUID.randomUUID()}"
        try {
            assertTrue(CatalogPreviewPreferences.enabled(profile)); assertTrue(CatalogPreviewPreferences.muted(profile))
            CatalogPreviewPreferences.setEnabled(profile, false); CatalogPreviewPreferences.setMuted(profile, false)
            assertFalse(CatalogPreviewPreferences.enabled(profile)); assertFalse(CatalogPreviewPreferences.muted(profile))
            val trailer = TrailerData("https://fixture.invalid/trailer.mp4", null, true)
            val media = requireNotNull(CatalogPreviewResolver.find(listOf(trailer)))
            assertEquals(trailer.extractorUrl, media.url); assertEquals("video/mp4", media.mime)
            assertNull(CatalogPreviewResolver.find(listOf(TrailerData("http://fixture.invalid/full.mp4",null,true))))
        } finally { removeKeys(profile) }
    }
    @Test fun youtubeTrailersUseOfficialEmbedRatherThanMediaExtraction() = runBlocking {
        val id = "P3uI5sLosKU"
        for (url in listOf("https://youtube.com/watch?v=$id", "https://youtu.be/$id", "https://www.youtube.com/embed/$id")) {
            val result = requireNotNull(CatalogPreviewResolver.find(listOf(TrailerData(url,null,false))))
            assertEquals(id, result.youtubeId); assertFalse(result.externalOnly)
        }
        assertNull(CatalogPreviewResolver.youtubeId("https://youtube.com.example.org/watch?v=$id"))
        assertNull(CatalogPreviewResolver.youtubeId("https://youtube.com/watch?v=not-an-id"))
        val external = requireNotNull(CatalogPreviewResolver.find(listOf(TrailerData("https://fixture.invalid/trailer",null,false))))
        assertTrue(external.externalOnly)
        val direct = requireNotNull(CatalogPreviewResolver.find(listOf(TrailerData("https://youtube.com/watch?v=$id",null,false), TrailerData("https://fixture.invalid/trailer.mp4",null,true))))
        assertNull(direct.youtubeId); assertEquals("video/mp4", direct.mime)
        val secondId = "77d1smyqkYA"
        val alternatives = CatalogPreviewResolver.candidates(listOf(TrailerData("https://youtube.com/watch?v=$id",null,false), TrailerData("https://youtu.be/$id",null,false), TrailerData("https://youtube.com/watch?v=$secondId",null,false)))
        assertEquals(listOf(id, secondId), alternatives.map { it.youtubeId })
    }

}
