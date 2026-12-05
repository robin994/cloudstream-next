package com.lagradost.cloudstream3.ui.catalog

import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import androidx.test.core.app.ActivityScenario
import androidx.recyclerview.widget.RecyclerView
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.lagradost.cloudstream3.tracking.CatalogEntry
import com.lagradost.cloudstream3.tracking.TrackingKind
import com.lagradost.cloudstream3.tracking.TrackingTitle
import com.lagradost.cloudstream3.MainActivity
import com.lagradost.cloudstream3.R
import com.lagradost.cloudstream3.tracking.CatalogRelatedProvider
import com.lagradost.cloudstream3.tracking.TrackingRegistry
import com.lagradost.cloudstream3.utils.DataStoreHelper
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class CatalogRelatedShelfInstrumentedTest {
    /** Opt-in public metadata smoke test; requires an already connected Trakt profile. */
    @Test fun liveBigBangFranchise() = runBlocking {
        assumeTrue(InstrumentationRegistry.getArguments().getString("liveFranchise") == "true")
        ActivityScenario.launch(MainActivity::class.java).use {
            val provider = withTimeout(20_000L) {
                var active = TrackingRegistry.active(DataStoreHelper.currentAccount) as? CatalogRelatedProvider
                while (active == null) {
                    delay(250)
                    active = TrackingRegistry.active(DataStoreHelper.currentAccount) as? CatalogRelatedProvider
                }
                requireNotNull(active)
            }
            val identity = TrackingRegistry.identity(DataStoreHelper.currentAccount)
            val target = TrackingTitle("The Big Bang Theory",TrackingKind.SHOW,2007,mapOf("imdb" to "tt0898266"))
            val sections = withContext(Dispatchers.IO) { CatalogRelated.fetch(identity,provider,target) }
            val rows = sections.franchise
            android.util.Log.i("NextFranchiseSmoke",rows.joinToString(" | ") { "${it.media.title} (${it.media.year})" })
            val expected = listOf("tt6226232","tt31589662","tt27497393")
            assertEquals(expected,rows.mapNotNull { it.media.ids["imdb"] }.filter { it in expected })
            assertTrue(sections.recommendations.none { it.media.ids["imdb"] in expected })
        }
    }

    @Test fun shelfIsGoneWhenEmptyAndCardsOpenTheSelectedTitle() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        instrumentation.runOnMainSync {
            val ctx = instrumentation.targetContext
            val entries = (1..18).map { CatalogEntry(TrackingTitle("Fixture $it",TrackingKind.SHOW,2020,mapOf("trakt" to "$it")),null,null,null,null) }
            for (wide in listOf(true,false)) {
                var opened: CatalogEntry? = null
                val shelf = CatalogRelatedShelf(ctx,wide) { opened = it }
                assertEquals(View.GONE,shelf.visibility)
                val recycler = shelf.getChildAt(1) as RecyclerView
                assertEquals(0,recycler.adapter?.itemCount)
                shelf.submit(entries)
                assertEquals(View.VISIBLE,shelf.visibility)
                assertEquals(18,recycler.adapter?.itemCount)
                val width = (if (wide) 880 else 320) * ctx.resources.displayMetrics.density
                shelf.measure(View.MeasureSpec.makeMeasureSpec(width.toInt(),View.MeasureSpec.EXACTLY),View.MeasureSpec.makeMeasureSpec(0,View.MeasureSpec.UNSPECIFIED))
                shelf.layout(0,0,shelf.measuredWidth,shelf.measuredHeight)
                val card = requireNotNull(recycler.findViewHolderForAdapterPosition(0)).itemView
                assertTrue(card.isFocusable); assertTrue(card.performClick()); assertEquals(entries.first(),opened)
                shelf.submit(emptyList())
                assertEquals(View.GONE,shelf.visibility)
                assertEquals(0,recycler.adapter?.itemCount)
            }
        }
    }

    @Test fun franchiseAndRecommendationsHaveSeparateHeadingsAndVisibility() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        instrumentation.runOnMainSync {
            val ctx = instrumentation.targetContext
            val first = CatalogEntry(TrackingTitle("Prequel",TrackingKind.SHOW,2017,mapOf("trakt" to "1")),null,null,null,null)
            val second = CatalogEntry(TrackingTitle("Sequel",TrackingKind.SHOW,2026,mapOf("trakt" to "2")),null,null,null,null)
            val recommended = CatalogEntry(TrackingTitle("Similar series",TrackingKind.SHOW,2010,mapOf("trakt" to "3")),null,null,null,null)
            for (wide in listOf(true,false)) {
                val panel = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
                val franchise = CatalogRelatedShelf(ctx,wide) {}.also(panel::addView)
                val related = CatalogRelatedShelf(ctx,wide) {}.also(panel::addView)
                val heading = ctx.getString(R.string.next_catalog_franchise,"Original series")
                franchise.setHeading(heading)
                franchise.submit(listOf(first,second))
                related.submit(listOf(recommended))
                assertSame(franchise,panel.getChildAt(0))
                assertSame(related,panel.getChildAt(1))
                assertEquals(heading,(franchise.getChildAt(0) as TextView).text.toString())
                assertEquals(ctx.getString(R.string.next_catalog_related),(related.getChildAt(0) as TextView).text.toString())
                assertEquals(2,(franchise.getChildAt(1) as RecyclerView).adapter?.itemCount)
                assertEquals(1,(related.getChildAt(1) as RecyclerView).adapter?.itemCount)
                franchise.submit(emptyList())
                assertEquals(View.GONE,franchise.visibility)
                assertEquals(View.VISIBLE,related.visibility)
                franchise.submit(listOf(first,second)); related.submit(emptyList())
                assertEquals(View.VISIBLE,franchise.visibility)
                assertEquals(View.GONE,related.visibility)
            }
        }
    }
}
