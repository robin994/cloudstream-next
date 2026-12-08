package com.lagradost.cloudstream3.ui.catalog

import android.view.ContextThemeWrapper
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import androidx.constraintlayout.widget.ConstraintLayout
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.lagradost.cloudstream3.MainActivity
import com.lagradost.cloudstream3.R
import com.lagradost.cloudstream3.tracking.CatalogEntry
import com.lagradost.cloudstream3.tracking.CatalogSection
import com.lagradost.cloudstream3.tracking.TrackingKind
import com.lagradost.cloudstream3.tracking.TrackingTitle
import com.lagradost.cloudstream3.ui.next.NextNavigationBar
import com.lagradost.cloudstream3.utils.DataStoreHelper
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class CinematicHomeInstrumentedTest {
    @Test fun cinematicHeroUsesViewportAndKeepsContinueWatchingFirst() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        instrumentation.runOnMainSync {
            val context = ContextThemeWrapper(instrumentation.targetContext, R.style.AppTheme)
            assumeTrue(context.resources.configuration.screenWidthDp >= 720)
            var played: CatalogEntry? = null
            val page = CatalogPage(context,false,true,{},{},{},{ _,_ -> },{},playFeatured={played=it})
            val media = TrackingTitle("Featured fixture",TrackingKind.SHOW,2026,emptyMap())
            val entry = CatalogEntry(media,null,"Description",null,null)
            val profile = DataStoreHelper.currentAccount
            val state = CatalogState(profile=profile,connected=true,sections=mapOf(CatalogSection.TRENDING to listOf(entry)))
            state.projection = PersonalLibrary(state,CatalogStore.Snapshot(emptyList(),emptyList(),emptyList()))
            page.render(state)
            val w=context.resources.displayMetrics.widthPixels
            val h=context.resources.displayMetrics.heightPixels
            repeat(2) { page.measure(View.MeasureSpec.makeMeasureSpec(w,View.MeasureSpec.EXACTLY),View.MeasureSpec.makeMeasureSpec(h,View.MeasureSpec.EXACTLY)); page.layout(0,0,w,h) }
            val body=page.getChildAt(0) as LinearLayout
            val hero=page.findViewById<View>(R.id.next_hero_container)
            assertSame(hero,body.getChildAt(0))
            assertEquals(w,hero.width)
            assertEquals((h*.79f).toInt().coerceAtLeast((300*context.resources.displayMetrics.density+.5f).toInt()),hero.layoutParams.height)
            val firstHeading=body.getChildAt(1) as TextView
            assertEquals(context.getString(R.string.next_catalog_continue),firstHeading.text)
            val primary=page.findViewById<TextView>(R.id.next_hero_primary)
            assertTrue(primary.isFocusable); assertEquals(context.getString(R.string.next_catalog_play),primary.text)
            assertTrue(primary.performClick()); assertEquals(entry,played)
            page.render(CatalogState(profile=profile).also { it.projection=PersonalLibrary(it,CatalogStore.Snapshot(emptyList(),emptyList(),emptyList())) })
            assertFalse(primary.isShown)
        }
    }

    @Test fun sourceHeroCaptionNeverStartsUnderTopBar() {
        val instrumentation=InstrumentationRegistry.getInstrumentation()
        instrumentation.runOnMainSync {
            val context=ContextThemeWrapper(instrumentation.targetContext,R.style.AppTheme)
            val binding=com.lagradost.cloudstream3.databinding.FragmentHomeHeadTvBinding.inflate(android.view.LayoutInflater.from(context))
            val hero=binding.homePreviewInfoBtt
            val caption=binding.homePreviewViewpagerText
            val density=context.resources.displayMetrics.density
            val header=(65*density+.5f).toInt()
            binding.homePreviewText.text="Percy Jackson e gli dei dell'Olimpo - un titolo particolarmente lungo"
            binding.homePreviewDescription.text="Una trama lunga, ".repeat(30)
            binding.homeBackgroundPosterWatermarkBadgeHolder.visibility=View.GONE
            binding.homePreviewCast.visibility=View.GONE
            binding.homePreviewTags.visibility=View.GONE
            for (viewportDp in listOf(540,360)) {
                val h=com.lagradost.cloudstream3.ui.next.NextTvStyle.heroHeight((viewportDp*density).toInt(),density)
                val w=(viewportDp*16f/9*density).toInt()
                com.lagradost.cloudstream3.ui.next.NextTvStyle.fitHeroCaption(caption,binding.homePreviewText,binding.homePreviewDescription,binding.homeBackgroundPosterWatermarkBadgeHolder,w,h,header)
                hero.measure(View.MeasureSpec.makeMeasureSpec(w,View.MeasureSpec.EXACTLY),View.MeasureSpec.makeMeasureSpec(h,View.MeasureSpec.EXACTLY))
                hero.layout(0,0,w,h)
                assertTrue("Caption must start below the top bar",caption.top>=header)
                assertTrue("Long title must start below the top bar",caption.top+binding.homePreviewText.top>=header)
                assertTrue("Action row must stay inside the banner",caption.top+binding.nextSourceHeroActions.bottom<=h)
                assertTrue(binding.nextSourceHeroActions.height>0)
            }
        }
    }

    @Test fun sharedHeaderKeepsItsLayoutAcrossAllTvPages() {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                val header=activity.findViewById<NextNavigationBar>(R.id.next_top_bar)
                val host=activity.findViewById<View>(R.id.nav_host_fragment)
                assumeTrue(activity.resources.configuration.screenWidthDp>=720 && host.layoutParams is ConstraintLayout.LayoutParams)
                header.selectDestination(R.id.navigation_home)
                header.setTrackingAvailable(true,true)
                header.setPersonalHome(true)
                assumeTrue(header.immersiveHome)
                val params=host.layoutParams as ConstraintLayout.LayoutParams
                assertEquals(0,params.topToTop); assertEquals(-1,params.topToBottom)
                val search=header.findViewById<View>(R.id.next_nav_search)
                val settings=header.findViewById<View>(R.id.next_nav_settings)
                val profile=header.findViewById<View>(R.id.next_profile)
                val home=header.findViewById<View>(R.id.next_nav_home)
                val discover=header.findViewById<View>(R.id.next_nav_discover)
                val library=header.findViewById<View>(R.id.next_nav_library)
                val sources=header.findViewById<View>(R.id.next_browse_sources)
                val selector=header.findViewById<View>(R.id.next_source)
                val sourceActions=header.findViewById<View>(R.id.next_source_actions)
                val categories=header.findViewById<View>(R.id.next_category_dropdown)
                val menuParent=home.parent as View
                val shortcutParent=profile.parent as View
                val menuBackground=menuParent.background
                val shortcutBackground=shortcutParent.background
                assertNotNull(menuBackground); assertNotNull(shortcutBackground)
                val width=activity.resources.displayMetrics.widthPixels
                fun horizontalPosition(view: View): Int {
                    header.measure(View.MeasureSpec.makeMeasureSpec(width,View.MeasureSpec.EXACTLY),View.MeasureSpec.makeMeasureSpec(0,View.MeasureSpec.UNSPECIFIED))
                    header.layout(0,0,width,header.measuredHeight)
                    val location=IntArray(2); view.getLocationInWindow(location); return location[0]
                }
                val menuPosition=horizontalPosition(home)
                val searchPosition=horizontalPosition(search)
                assertSame(profile.parent,search.parent); assertSame(profile.parent,settings.parent)
                header.setSource("Fixture source",setOf(com.lagradost.cloudstream3.TvType.TvSeries,com.lagradost.cloudstream3.TvType.Anime))
                header.setPersonalHome(false)
                assertTrue(header.immersiveHome)
                assertEquals(0,(host.layoutParams as ConstraintLayout.LayoutParams).topToTop)
                assertEquals(-1,(host.layoutParams as ConstraintLayout.LayoutParams).topToBottom)
                assertSame(home.parent,sources.parent)
                assertSame(selector.parent,sourceActions.parent)
                assertSame(selector.parent,categories.parent)
                assertNotSame(sources.parent,selector.parent)
                assertEquals(View.GONE,header.findViewById<View>(R.id.next_recommendations).visibility)
                assertFalse(selector.isShown)
                assertFalse(categories.isShown)
                assertFalse(sourceActions.isShown)
                assertTrue(sources.isSelected); assertFalse(home.isSelected)
                assertEquals(sources.id,home.nextFocusRightId)
                assertEquals(View.NO_ID,sources.nextFocusDownId)
                val sourceHeaderHeight=header.measuredHeight
                assertTrue(settings.performClick())
                val panel=requireNotNull(header.quickSettingsView)
                val quickSource=panel.findViewById<TextView>(R.id.next_source)
                val quickCategories=panel.findViewById<TextView>(R.id.next_category_dropdown)
                val quickActions=panel.findViewById<TextView>(R.id.next_source_actions)
                val goSettings=panel.findViewById<TextView>(R.id.next_open_settings_page)
                assertTrue(quickSource.text.contains("Fixture source"))
                assertEquals(quickCategories.id,quickSource.nextFocusDownId)
                assertEquals(quickActions.id,quickCategories.nextFocusDownId)
                assertEquals(goSettings.id,quickActions.nextFocusDownId)
                assertEquals(sourceHeaderHeight,header.measuredHeight)
                val previousSource=header.onSource
                var sourceOpened=false
                try {
                    header.onSource={sourceOpened=true}
                    assertTrue(quickSource.performClick());assertTrue(sourceOpened)
                    assertNull(header.quickSettingsView)
                } finally { header.onSource=previousSource }
                assertTrue(settings.performClick())
                val previousNavigate=header.onNavigate
                var requested:Int?=null
                try {
                    header.onNavigate={requested=it}
                    assertTrue(requireNotNull(header.quickSettingsView).findViewById<View>(R.id.next_open_settings_page).performClick())
                    assertEquals(R.id.navigation_settings,requested)
                    assertNull(header.quickSettingsView)
                } finally {header.onNavigate=previousNavigate}
                assertEquals(View.GONE,header.findViewById<View>(R.id.next_filter_series).visibility)
                assertEquals(menuPosition,horizontalPosition(home))
                assertEquals(searchPosition,horizontalPosition(search))
                for (destination in listOf(R.id.navigation_discover,R.id.navigation_search,R.id.navigation_library,R.id.navigation_live_tv,R.id.navigation_settings)) {
                    header.selectDestination(destination)
                    assertFalse(header.immersiveHome)
                    assertSame(menuParent,home.parent); assertSame(menuParent,discover.parent); assertSame(menuParent,library.parent)
                    assertSame(menuParent,sources.parent); assertTrue(sources.isShown)
                    assertSame(shortcutParent,search.parent); assertSame(shortcutParent,settings.parent); assertSame(shortcutParent,profile.parent)
                    assertSame(menuBackground,menuParent.background); assertSame(shortcutBackground,shortcutParent.background)
                    assertEquals(View.GONE,selector.visibility)
                    assertEquals(menuPosition,horizontalPosition(home)); assertEquals(searchPosition,horizontalPosition(search))
                    assertEquals(R.id.next_top_bar,(host.layoutParams as ConstraintLayout.LayoutParams).topToBottom)
                }
                header.selectDestination(R.id.navigation_home)
                header.setPersonalHome(true)
                assertTrue(header.immersiveHome)
                assertTrue(home.isSelected); assertFalse(sources.isSelected)
                assertEquals(View.GONE,categories.visibility)
                assertTrue(settings.performClick())
                val homePanel=requireNotNull(header.quickSettingsView)
                assertNull(homePanel.findViewById<View>(R.id.next_source))
                assertNotNull(homePanel.findViewById<View>(R.id.next_open_settings_page))
                header.selectDestination(R.id.navigation_search)
                assertNull(header.quickSettingsView)
                header.selectDestination(R.id.navigation_home)
                assertSame(menuBackground,menuParent.background); assertSame(shortcutBackground,shortcutParent.background)
                assertEquals(menuPosition,horizontalPosition(home)); assertEquals(searchPosition,horizontalPosition(search))
            }
        }
    }
}
