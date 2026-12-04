package com.lagradost.cloudstream3.ui.catalog

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.lagradost.cloudstream3.CloudStreamApp.Companion.removeKeys
import com.lagradost.cloudstream3.tracking.*
import com.lagradost.cloudstream3.TvType
import com.lagradost.cloudstream3.utils.DataStoreHelper
import java.util.UUID
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class PersonalLibraryInstrumentedTest {
    @Test fun listAndFavoritesAndResumeAreOneProfileProjection() {
        val profile = "next-test-${UUID.randomUUID()}"
        val movie = TrackingTitle("Fixture movie",TrackingKind.MOVIE,2025,mapOf("trakt" to "123"))
        val show = TrackingTitle("Fixture series",TrackingKind.SHOW,2025,mapOf("trakt" to "456"))
        val movieEntry = CatalogEntry(movie,null,null,null,null)
        val resume = DataStoreHelper.ResumeWatchingResult("Fixture series","https://fixture.invalid/show","fixture",TvType.TvSeries,null,null,42,99,1,1,false)
        try {
            CatalogStore.setRemote(profile,listOf(movie))
            val state = CatalogState(profile=profile,saved=listOf(movie),sections=mapOf(CatalogSection.WATCHLIST to listOf(movieEntry)),resume=listOf(resume),
                opinions=listOf(TrackingTaste(movie,true,"1")),history=listOf(TrackingEvent("1",movie,null,null,1L),TrackingEvent("2",show,1,1,2L)))
            val lists=PersonalLibrary(state)
            assertEquals(1,lists.mine.size)
            assertEquals(1,lists.resume.size)
            assertEquals(1,lists.favorites.size)
            assertEquals(listOf("Fixture movie"),lists.completed.map { it.title })
            assertEquals(2,lists.history.size)
            CatalogStore.remove(profile,movie)
            assertTrue(PersonalLibrary(state).mine.isEmpty())
            assertTrue(PersonalLibrary(state).favorites.isNotEmpty())
            assertFalse(CatalogStore.isExcluded("other-${UUID.randomUUID()}",movie))
            CatalogStore.toggle(profile,movie)
            assertEquals(1,PersonalLibrary(state).mine.size)
        } finally { CatalogStore.setRemote(profile,emptyList()); removeKeys(profile) }
    }
    @Test fun remoteResumeProjectsIntoOneCardAndNewerProgressWins() {
        val profile="next-cloud-test-${UUID.randomUUID()}"
        val movie=TrackingTitle("Fixture movie",TrackingKind.MOVIE,2025,mapOf("trakt" to "123"))
        val remote=PlaybackCheckpoint(movie,null,null,42.3,5000L,6_000_000L,"42")
        val local=DataStoreHelper.ResumeWatchingResult("Fixture movie","https://fixture.invalid/movie","fixture",TvType.Movie,null,DataStoreHelper.PosDur(3_600_000L,6_000_000L),7,42,null,null,false)
        try {
            com.lagradost.cloudstream3.CloudStreamApp.setKey("$profile/next_tracking_media","42",movie)
            val state=CatalogState(profile=profile,cloudResume=listOf(remote))
            assertEquals(remote,PersonalLibrary(state).resume.single().cloud)
            val both=state.copy(resume=listOf(local),resumeTimes=mapOf(42 to 1000L))
            assertEquals(remote,PersonalLibrary(both).resume.single().cloud)
            assertEquals(local,PersonalLibrary(both.copy(resumeTimes=mapOf(42 to 10000L))).resume.single().local)
            val done=TrackingEvent("finished",movie,null,null,12000L)
            assertTrue(PersonalLibrary(both.copy(history=listOf(done))).resume.isEmpty())
        } finally { removeKeys(profile) }
    }

}
