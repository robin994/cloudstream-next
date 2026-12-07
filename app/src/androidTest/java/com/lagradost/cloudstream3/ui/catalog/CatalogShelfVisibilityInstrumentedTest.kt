package com.lagradost.cloudstream3.ui.catalog

import android.view.ContextThemeWrapper
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.recyclerview.widget.RecyclerView
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.lagradost.cloudstream3.R
import com.lagradost.cloudstream3.TvType
import com.lagradost.cloudstream3.tracking.CatalogEntry
import com.lagradost.cloudstream3.tracking.CatalogSection
import com.lagradost.cloudstream3.tracking.TrackingKind
import com.lagradost.cloudstream3.tracking.TrackingTitle
import com.lagradost.cloudstream3.utils.DataStoreHelper
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.util.UUID

@RunWith(AndroidJUnit4::class)
class CatalogShelfVisibilityInstrumentedTest {
    @Test fun personalShelvesDisappearAndReturnIndependentlyOnTvAndPhone() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        instrumentation.runOnMainSync {
            val context = ContextThemeWrapper(instrumentation.targetContext, R.style.AppTheme)
            for (tv in listOf(true, false)) {
                val page = CatalogPage(context, false, tv, {}, {}, {}, { _, _ -> }, {})
                val body = page.getChildAt(0) as ViewGroup
                assertFalse((0 until body.childCount).map(body::getChildAt).filterIsInstance<TextView>().any { it.text == context.getString(R.string.next_library_favorites) })
                val sources = CatalogPage(context,false,tv,{},{},{},{ _,_ -> },{},embeddedPersonal=true)
                val sourceBody = sources.getChildAt(0) as ViewGroup
                assertFalse((0 until sourceBody.childCount).map(sourceBody::getChildAt).filterIsInstance<TextView>().any { it.text == context.getString(R.string.next_library_favorites) })
                fun shelf(title: Int): List<View> {
                    val heading = (0 until body.childCount).map(body::getChildAt).filterIsInstance<TextView>().first { it.text == context.getString(title) }
                    val index = body.indexOfChild(heading)
                    return listOf(heading, body.getChildAt(index+1), body.getChildAt(index+2))
                }
                fun assertShelf(title: Int, populated: Boolean) {
                    val (heading, empty, recycler) = shelf(title)
                    assertTrue(recycler is RecyclerView)
                    assertEquals(if (populated) View.VISIBLE else View.GONE, heading.visibility)
                    assertEquals(View.GONE, empty.visibility)
                    assertEquals(if (populated) View.VISIBLE else View.GONE, recycler.visibility)
                }
                val initial = CatalogState(profile="next-shelf-test-${UUID.randomUUID()}")
                val saved = TrackingTitle("Fixture movie", TrackingKind.MOVIE, 2025, mapOf("imdb" to "tt1234567"))
                val resume = DataStoreHelper.ResumeWatchingResult("Fixture show", "https://fixture.invalid/title", "fixture", TvType.TvSeries, null, null, 1337, 42, 4, 2, false)
                assertShelf(R.string.next_catalog_my_list, false)
                assertShelf(R.string.next_catalog_continue, false)
                page.render(initial.copy(saved=listOf(saved), resume=listOf(resume)))
                assertShelf(R.string.next_catalog_my_list, true)
                assertShelf(R.string.next_catalog_continue, true)
                page.render(initial.copy(resume=listOf(resume)))
                assertShelf(R.string.next_catalog_my_list, false)
                assertShelf(R.string.next_catalog_continue, true)
                page.render(initial.copy(sections=mapOf(CatalogSection.WATCHLIST to listOf(CatalogEntry(saved,null,null,null,null)))))
                assertShelf(R.string.next_catalog_my_list, true)
                assertShelf(R.string.next_catalog_continue, false)
                val checkpoint = com.lagradost.cloudstream3.tracking.PlaybackCheckpoint(saved,null,null,25.0,1L)
                page.render(initial.copy(saved=listOf(saved),cloudResume=listOf(checkpoint)))
                assertShelf(R.string.next_catalog_my_list, false)
                assertShelf(R.string.next_catalog_continue, true)
                page.render(initial)
                assertShelf(R.string.next_catalog_my_list, false)
                assertShelf(R.string.next_catalog_continue, false)
                val (heading, empty, recycler) = shelf(R.string.next_catalog_recommended)
                assertEquals(View.GONE, heading.visibility)
                assertEquals(View.GONE, empty.visibility)
                assertEquals(View.GONE, recycler.visibility)
            }
        }
    }
    @Test fun favoritesAreExclusiveToLibraryAndDoNotCreateEmptySourceHeader() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        instrumentation.runOnMainSync {
            val context = ContextThemeWrapper(instrumentation.targetContext, R.style.AppTheme)
            fun descendants(view: View): Sequence<View> = sequence {
                yield(view)
                if (view is ViewGroup) for (i in 0 until view.childCount) yieldAll(descendants(view.getChildAt(i)))
            }
            for (tv in listOf(true,false)) {
                val favorite = TrackingTitle("Fixture favorite", TrackingKind.MOVIE,2025,mapOf("trakt" to "123"))
                val state = CatalogState(profile="next-favorites-test-${UUID.randomUUID()}", remoteLibrary=com.lagradost.cloudstream3.tracking.CatalogLibrarySnapshot(favorites=listOf(favorite)))
                val home = CatalogPage(context,false,tv,{},{},{},{ _,_ -> },{})
                val sources = CatalogPage(context,false,tv,{},{},{},{ _,_ -> },{},embeddedPersonal=true)
                val library = CatalogPage(context,false,tv,{},{},{},{ _,_ -> },{},libraryMode=true)
                for (page in listOf(home,sources,library)) page.render(state)
                fun favoriteTabs(page: View) = descendants(page).filterIsInstance<TextView>().filter { it.text == context.getString(R.string.next_library_favorites) }.toList()
                assertTrue(favoriteTabs(home).isEmpty())
                assertTrue(favoriteTabs(sources).isEmpty())
                assertEquals(View.GONE,sources.visibility)
                assertTrue(favoriteTabs(library).single().performClick())
                assertEquals(1,descendants(library).filterIsInstance<RecyclerView>().single().adapter?.itemCount)
            }
        }
    }
    @Test fun resumeCardShowsRealProgressBelowImageAndResetsWhenRebound() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        instrumentation.runOnMainSync {
            val context = ContextThemeWrapper(instrumentation.targetContext, R.style.AppTheme)
            for (embedded in listOf(false,true)) {
                val page = CatalogPage(context,false,true,{},{},{},{ _,_ -> },{},embeddedPersonal=embedded)
                val profile = "next-resume-test-${UUID.randomUUID()}"
                val movie = DataStoreHelper.ResumeWatchingResult("Fixture movie","https://fixture.invalid/movie","fixture",TvType.Movie,null,DataStoreHelper.PosDur(2_700_000,5_400_000),13,42,null,null,false)
                page.render(CatalogState(profile=profile,resume=listOf(movie)))
                val body = page.getChildAt(0) as ViewGroup
                val heading = (0 until body.childCount).map(body::getChildAt).filterIsInstance<TextView>().first { it.text == context.getString(R.string.next_catalog_continue) }
                val recycler = body.getChildAt(body.indexOfChild(heading)+2) as RecyclerView
                @Suppress("UNCHECKED_CAST")
                val adapter = recycler.adapter as RecyclerView.Adapter<RecyclerView.ViewHolder>
                assertEquals(1,adapter.itemCount)
                val holder = adapter.createViewHolder(recycler,adapter.getItemViewType(0))
                adapter.bindViewHolder(holder,0)
                val card = holder.itemView as ViewGroup
                assertTrue(card.getChildAt(0) is android.widget.ImageView)
                val progress = card.getChildAt(1) as android.widget.ProgressBar
                assertEquals(View.VISIBLE,progress.visibility)
                assertEquals(50,progress.progress)
                assertEquals(100,progress.max)
                assertTrue(progress.layoutParams.height >= 4)
                assertTrue((0 until card.childCount).map(card::getChildAt).filterIsInstance<TextView>().any { it.text == context.getString(R.string.next_resume_progress,50,45L) })
                adapter.onViewRecycled(holder)
                assertEquals(View.GONE,progress.visibility)
                assertEquals(0,progress.progress)
            }
        }
    }

    @Test fun heroMembershipMatchesIndividualLookupsAndRespectsExclusions() {
        val profile = "next-hero-membership-${UUID.randomUUID()}"
        val saved = TrackingTitle("Saved", TrackingKind.MOVIE, 2024, mapOf("trakt" to "100"))
        val remote = TrackingTitle("Remote", TrackingKind.SHOW, 2024, mapOf("trakt" to "200"))
        val hidden = TrackingTitle("Excluded", TrackingKind.MOVIE, 2024, mapOf("trakt" to "300"))
        val conflicting = remote.copy(ids = mapOf("trakt" to "999"))
        val alias = saved.copy(title = "Localized title")
        val absent = TrackingTitle("Absent", TrackingKind.MOVIE, 2024, emptyMap())
        try {
            assertTrue(CatalogStore.toggle(profile, saved))
            CatalogStore.setRemote(profile, listOf(remote, hidden))
            CatalogStore.remove(profile, hidden)
            val titles = listOf(saved, alias, remote, hidden, conflicting, absent)
            val expected = titles.filter { CatalogStore.contains(profile, it) }.toSet()
            assertEquals(setOf(saved, alias, remote), expected)
            assertEquals(expected, CatalogStore.membership(profile, titles))
            val entries = titles.map { CatalogEntry(it, null, null, null, null) }
            val states = CatalogActionState.read(profile, entries)
            assertEquals(expected, states.filterValues { it.saved }.keys.map { it.media }.toSet())
            assertEquals(R.string.next_catalog_remove, states[entries.first()]?.label(entries.first()))
            assertEquals(R.string.next_catalog_save, states[entries.last()]?.label(entries.last()))
        } finally {
            CatalogStore.setRemote(profile, emptyList())
            com.lagradost.cloudstream3.CloudStreamApp.removeKeys(profile)
        }
    }

    @Test fun resumeArtworkSurvivesCacheAndKeepsSourceHeadersSeparate() {
        val profile = "next-resume-art-test-${UUID.randomUUID()}"
        val other = "next-resume-other-test-${UUID.randomUUID()}"
        val title = TrackingTitle("Fixture movie",TrackingKind.MOVIE,2025,mapOf("trakt" to "123"),"https://catalog.invalid/poster.webp")
        val source = DataStoreHelper.ResumeWatchingResult("Fixture movie","https://fixture.invalid/movie","fixture",TvType.Movie,"https://fixture.invalid/poster.jpg",null,7,42,null,null,false,posterHeaders=mapOf("Referer" to "https://fixture.invalid/"))
        try {
            ResumeArtwork.rememberCatalog(profile,42,CatalogEntry(title,"https://catalog.invalid/background.webp",null,null,null))
            val candidates = ResumeArtwork.images(profile,source,emptyList())
            assertEquals("https://catalog.invalid/background.webp",candidates.first().url)
            assertTrue(candidates.first().landscape)
            assertNull(candidates.first().headers)
            assertEquals(source.posterHeaders,candidates.last().headers)
            assertEquals(source.posterUrl,ResumeArtwork.images(other,source,emptyList()).single().url)
        } finally { com.lagradost.cloudstream3.CloudStreamApp.removeKeys(profile); com.lagradost.cloudstream3.CloudStreamApp.removeKeys(other) }
    }

}
