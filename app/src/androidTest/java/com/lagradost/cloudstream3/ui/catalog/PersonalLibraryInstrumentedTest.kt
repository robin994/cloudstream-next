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
        val finished = TrackingTitle("Finished movie",TrackingKind.MOVIE,2025,mapOf("trakt" to "789"))
        val movieEntry = CatalogEntry(movie,null,null,null,null)
        val resume = DataStoreHelper.ResumeWatchingResult("Fixture series","https://fixture.invalid/show","fixture",TvType.TvSeries,null,null,42,99,1,1,false)
        try {
            CatalogStore.setRemote(profile,listOf(movie))
            val state = CatalogState(profile=profile,saved=listOf(movie),sections=mapOf(CatalogSection.WATCHLIST to listOf(movieEntry)),resume=listOf(resume),
                opinions=listOf(TrackingTaste(movie,true,"1")),history=listOf(TrackingEvent("1",finished,null,null,1L),TrackingEvent("2",show,1,1,2L)))
            val lists=PersonalLibrary(state)
            assertEquals(1,lists.mine.size)
            assertEquals(1,lists.resume.size)
            assertEquals(1,lists.favorites.size)
            assertEquals(listOf("Finished movie"),lists.completed.map { it.title })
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

    @Test fun startedTitlesAreExcludedFromMyListWithoutRemovingSavedEntries() {
        val profile = "next-separated-test-${UUID.randomUUID()}"
        fun title(name:String,id:String,kind:TrackingKind=TrackingKind.SHOW) = TrackingTitle(name,kind,2025,mapOf("trakt" to id))
        val local = title("Started locally","1")
        val remote = title("Started remotely","2",TrackingKind.MOVIE)
        val finished = title("Completed movie","3",TrackingKind.MOVIE)
        val watched = title("Series with watched episode","4")
        val inProgress = title("In progress without checkpoint","5")
        val fresh = title("Not started","6")
        val sameName = fresh.copy(ids=mapOf("trakt" to "7"))
        val saved = listOf(local,remote,finished,watched,inProgress,fresh,sameName)
        val point = DataStoreHelper.ResumeWatchingResult(local.title,"https://fixture.invalid/local","fixture",TvType.TvSeries,null,null,43,42,1,2,false)
        try {
            com.lagradost.cloudstream3.CloudStreamApp.setKey("$profile/next_tracking_media","42",local)
            saved.forEach { CatalogStore.toggle(profile,it) }
            CatalogStore.setRemote(profile,saved)
            val entries = saved.map { CatalogEntry(it,null,null,null,null) }
            val state = CatalogState(profile=profile,saved=CatalogStore.list(profile),sections=mapOf(CatalogSection.WATCHLIST to entries),
                resume=listOf(point),cloudResume=listOf(PlaybackCheckpoint(remote,null,null,22.0,5000L)),
                history=listOf(TrackingEvent("one",watched,1,1,1L),TrackingEvent("two",finished,null,null,2L)),
                remoteLibrary=CatalogLibrarySnapshot(watching=listOf(inProgress)))
            val lists = PersonalLibrary(state)
            assertEquals(setOf("6","7"),lists.mine.mapNotNull { it.media(profile)?.ids?.get("trakt") }.toSet())
            assertEquals(setOf(local.title,remote.title),lists.resume.map { it.title }.toSet())
            assertTrue(lists.watching.any { it.title == inProgress.title })
            assertTrue(lists.completed.any { it.title == finished.title })
            assertEquals(saved.size,CatalogStore.list(profile).size)
            assertTrue(saved.all { CatalogStore.contains(profile,it) })
            val other = PersonalLibrary(CatalogState(profile="other-${UUID.randomUUID()}",saved=listOf(local)))
            assertEquals(local.title,other.mine.single().title)
        } finally { CatalogStore.setRemote(profile,emptyList()); removeKeys(profile) }
    }

    @Test fun savedPosterAndVerifiedAlternativesSurviveMissingCatalogArtwork() {
        val profile = "next-list-art-${UUID.randomUUID()}"
        val other = "next-list-art-other-${UUID.randomUUID()}"
        val saved = TrackingTitle("Saved show",TrackingKind.SHOW,2025,mapOf("trakt" to "123"),"https://fixture.invalid/saved.jpg")
        val blank = CatalogEntry(saved.copy(posterUrl=null),"https://fixture.invalid/wide.jpg",null,null,null)
        val alternate = blank.copy(media=blank.media.copy(posterUrl="https://fixture.invalid/alternate.jpg"))
        val recovered = blank.copy(media=blank.media.copy(posterUrl="https://fixture.invalid/recovered.jpg"))
        try {
            assertTrue(CatalogStore.toggle(profile,saved))
            assertEquals(saved.posterUrl,CatalogStore.list(profile).single().posterUrl)
            assertTrue(CatalogStore.rememberArtwork(profile,blank.media,recovered))
            assertFalse(CatalogStore.rememberArtwork(profile,blank.media,recovered.copy(media=recovered.media.copy(ids=mapOf("trakt" to "999")))))
            val state = CatalogState(profile=profile,saved=CatalogStore.list(profile),sections=linkedMapOf(CatalogSection.TRENDING to listOf(blank),CatalogSection.WATCHLIST to listOf(alternate)))
            val card = PersonalLibrary(state).mine.single()
            assertEquals(setOf(saved.posterUrl,alternate.media.posterUrl,recovered.media.posterUrl,blank.backdropUrl),card.posterImages.map { it.url }.toSet())
            assertFalse(card.posterImages.first().landscape)
            assertTrue(card.posterImages.last().landscape)
            assertEquals(listOf(recovered.media.posterUrl,blank.backdropUrl),PersonalLibrary(CatalogState(profile=profile,saved=listOf(blank.media))).mine.single().posterImages.map { it.url })
            assertTrue(PersonalLibrary(CatalogState(profile=other,saved=listOf(blank.media))).mine.single().posterImages.isEmpty())
        } finally { removeKeys(profile); removeKeys(other) }
    }

}
