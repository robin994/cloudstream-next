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
                page.render(initial)
                assertShelf(R.string.next_catalog_my_list, false)
                assertShelf(R.string.next_catalog_continue, false)
                val (heading, empty, recycler) = shelf(R.string.next_catalog_recommended)
                assertEquals(View.VISIBLE, heading.visibility)
                assertEquals(View.VISIBLE, empty.visibility)
                assertEquals(View.GONE, recycler.visibility)
            }
        }
    }
}
