package com.lagradost.cloudstream3.ui.catalog

import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.lagradost.cloudstream3.APIHolder
import com.lagradost.cloudstream3.DubStatus
import com.lagradost.cloudstream3.MainAPI
import com.lagradost.cloudstream3.MainActivity
import com.lagradost.cloudstream3.R
import com.lagradost.cloudstream3.TvType
import com.lagradost.cloudstream3.addEpisodes
import com.lagradost.cloudstream3.LoadResponse.Companion.addMalId
import com.lagradost.cloudstream3.LoadResponse.Companion.getMalId
import com.lagradost.cloudstream3.newAnimeLoadResponse
import com.lagradost.cloudstream3.newEpisode
import com.lagradost.cloudstream3.syncproviders.AccountManager
import com.lagradost.cloudstream3.tracking.CatalogEpisode
import com.lagradost.cloudstream3.tracking.TrackingKind
import com.lagradost.cloudstream3.tracking.TrackingTitle
import com.lagradost.cloudstream3.ui.livetv.ChannelNumberDialog
import com.lagradost.cloudstream3.utils.Coroutines.atomicListOf
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class EpisodeNavigationInstrumentedTest {
    @Test fun episodeToolbarAlignsWithListOnTvAndPhone() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        instrumentation.runOnMainSync {
            val context = instrumentation.targetContext
            fun dp(value: Int) = (value * context.resources.displayMetrics.density + .5f).toInt()
            fun button(label: String) = TextView(context).apply {
                text = label; textSize = 15f; gravity = Gravity.CENTER
                minimumHeight = dp(46); maxLines = 2; isFocusable = true
                setPadding(dp(18), dp(10), dp(18), dp(10))
                layoutParams = LinearLayout.LayoutParams(-2,-2).apply { marginEnd = dp(10); topMargin = dp(8) }
            }
            for ((wide,widthDp) in listOf(true to 880, false to 320)) {
                val title = TextView(context).apply { text = "Episodi"; textSize = 22f }
                val jump = button("Vai all’episodio")
                val season = button("Stagione 1")
                val previous = button("‹")
                val range = button("Episodi 1271–1282")
                val next = button("›")
                val toolbar = episodeNavigationLayout(context,wide,title,jump,season,previous,range,next)
                val panel = LinearLayout(context).apply {
                    orientation = LinearLayout.VERTICAL; layoutDirection = View.LAYOUT_DIRECTION_LTR
                    addView(toolbar,LinearLayout.LayoutParams(-1,-2))
                }
                val episode = View(context).also { panel.addView(it,LinearLayout.LayoutParams(-1,dp(84))) }
                panel.measure(View.MeasureSpec.makeMeasureSpec(dp(widthDp),View.MeasureSpec.EXACTLY),View.MeasureSpec.makeMeasureSpec(0,View.MeasureSpec.UNSPECIFIED))
                panel.layout(0,0,panel.measuredWidth,panel.measuredHeight)
                assertSame(jump.parent,season.parent)
                assertEquals(jump.top,season.top)
                assertEquals(jump.bottom,season.bottom)
                assertEquals(dp(8),season.left-jump.right)
                assertEquals(episode.right,season.right)
                if (wide) assertSame(title.parent,season.parent) else assertNotSame(title.parent,season.parent)
                assertEquals(episode.left,previous.left)
                assertEquals(episode.right,next.right)
                assertEquals(previous.top,range.top)
                assertEquals(range.top,next.top)
                assertEquals(previous.bottom,range.bottom)
                assertEquals(range.bottom,next.bottom)
                assertEquals(dp(8),range.left-previous.right)
                assertEquals(dp(8),next.left-range.right)
                assertTrue("width=$widthDp, jump=${jump.height}, season=${season.height}, minimum=${dp(46)}",jump.height >= dp(46) && season.height >= dp(46))
            }
        }
    }

    class RegionalFixture : MainAPI() {
        override var name = "RegionalOrderFixture"
        override var mainUrl = "https://regional.invalid"
        override val supportedTypes = setOf(TvType.Anime)
        fun nextCanonicalAnimeEpisodes(url: String, malId: String): Map<String,Int>? =
            if (url == "$mainUrl/conan" && malId == "235") mapOf("1:53" to 52,"1:54" to 52,"1:198" to 184,"1:199" to 184,"1:500" to 460) else null
    }

    @Test fun canonicalFillerDatabaseMapsSplitEpisodesWithoutChangingPlaybackNumbers() = runBlocking {
        AccountManager.initMainAPI()
        val previous = APIHolder.apis
        val api = RegionalFixture()
        try {
            APIHolder.apis = atomicListOf<MainAPI>(api); APIHolder.apiMap = null
            val page = api.newAnimeLoadResponse("Fixture Conan","${api.mainUrl}/conan",TvType.Anime) {
                addMalId(235)
                addEpisodes(DubStatus.Subbed,listOf(53,54,198,199,500).map { n -> api.newEpisode("fixture:$n") { episode = n; name = "Titolo $n" } })
            }
            assertEquals(api.name,page.apiName)
            assertEquals("235",page.getMalId())
            assertSame("API registry",api,APIHolder.getApiFromNameNull(page.apiName))
            assertNotNull("Provider direct capability",api.nextCanonicalAnimeEpisodes(page.url,requireNotNull(page.getMalId())))
            assertNotNull("Provider reflected capability",api.javaClass.getMethod("nextCanonicalAnimeEpisodes",String::class.java,String::class.java).invoke(api,page.url,page.getMalId()))
            val map = requireNotNull(AnimeEpisodeIdentity.explicit(page))
            assertEquals(52,map.canonical(null,53))
            assertNull(map.uniqueCanonical(null,53))
            val fillers = AnimeEpisodeIdentity.fillers(page,allowNetwork=false)
            assertEquals(setOf(1 to 198,1 to 199),fillers)
            val resolved = requireNotNull(CatalogPlaybackMatch.episodes(page,
                TrackingTitle("Fixture Conan",TrackingKind.ANIME,1996,mapOf("mal" to "235")),CatalogCoordinates(1,199,DubStatus.Subbed),setOf(DubStatus.Subbed),fillers))
            assertEquals(199,resolved.episodes[resolved.selectedIndex].episode)
            assertEquals("Titolo 199",resolved.episodes[resolved.selectedIndex].name)
            assertEquals(listOf(198,199),resolved.episodes.filter { it.isFiller == true }.map { it.episode })
        } finally { APIHolder.apis = previous; APIHolder.apiMap = null }
    }

    @Test fun numericDialogFindsEpisode500InLongSeason() {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                val pages = EpisodePages((1..1278).map { CatalogEpisode(1,it,null) },1)
                var selected: Int? = null
                val dialog = ChannelNumberDialog.show(activity,R.string.next_catalog_jump_episode,R.string.next_catalog_episode_number_hint,R.string.next_catalog_episode_not_found) {
                    selected = pages.pageOf(it); selected != null
                }
                fun buttons(view: View): List<Button> = if (view is Button) listOf(view)
                    else if (view is ViewGroup) (0 until view.childCount).flatMap { buttons(view.getChildAt(it)) } else emptyList()
                try {
                    val keys = buttons(requireNotNull(dialog.window).decorView)
                    keys.single { it.text.toString() == "5" }.performClick()
                    repeat(2) { keys.single { it.text.toString() == "0" }.performClick() }
                    val ok = keys.single { it.text.toString().equals(activity.getString(android.R.string.ok),true) }
                    assertTrue(ok.isFocusable); assertTrue(ok.requestFocus()); assertTrue(ok.performClick())
                    assertEquals(49,selected)
                    assertFalse(dialog.isShowing)
                } finally { dialog.dismiss() }
            }
        }
    }
}
