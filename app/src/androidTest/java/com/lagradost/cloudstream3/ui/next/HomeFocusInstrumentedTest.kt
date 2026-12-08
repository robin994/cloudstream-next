package com.lagradost.cloudstream3.ui.next

import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.lagradost.cloudstream3.MainActivity
import com.lagradost.cloudstream3.R
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

/** Attached, local view hierarchy: no extension requests or account changes. */
@RunWith(AndroidJUnit4::class)
class HomeFocusInstrumentedTest {
    @Test fun secondDownEntersVisibleSourceAndNeverWrapsThroughHiddenSentinel() {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                val root = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
                val header = NextNavigationBar(activity)
                root.addView(header, LinearLayout.LayoutParams(-1,-2))
                val host = FrameLayout(activity)
                root.addView(host, LinearLayout.LayoutParams(-1,0,1f))
                val content = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL; id = R.id.home_master_recycler }
                host.addView(content, FrameLayout.LayoutParams(-1,-1))
                fun item(id: Int) = TextView(activity).apply { this.id=id; text="Fixture"; isFocusableInTouchMode=true; isClickable=true }
                val sentinel = item(R.id.home_preview_hidden_prev_focus)
                val banner = item(R.id.home_preview_info_btt)
                val artwork = View(activity).apply { id=R.id.home_preview_viewpager }
                val card = item(View.generateViewId())
                content.addView(sentinel, LinearLayout.LayoutParams(2,2))
                content.addView(banner, LinearLayout.LayoutParams(-1,80))
                content.addView(artwork, LinearLayout.LayoutParams(-1,30))
                content.addView(card, LinearLayout.LayoutParams(-1,80))
                header.setPersonalHome(false)
                activity.addContentView(root, FrameLayout.LayoutParams(-1,-1))
                try {
                    val w=activity.window.decorView.width; val h=activity.window.decorView.height
                    fun layout() { root.measure(View.MeasureSpec.makeMeasureSpec(w,View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(h,View.MeasureSpec.EXACTLY)); root.layout(0,0,w,h) }
                    layout()
                    val home = header.findViewById<View>(R.id.next_nav_home)
                    val sources = header.findViewById<View>(R.id.next_browse_sources)
                    val split = sources.parent === home.parent
                    val lower = sources.apply { isFocusableInTouchMode=true }
                    assertEquals(if(split) View.NO_ID else lower.id, (if(split) sources else home).nextFocusDownId)
                    assertTrue(lower.requestFocus())
                    assertTrue(header.handleHomeContentDown(lower,host)); assertTrue(banner.hasFocus())
                    banner.visibility=View.GONE; artwork.visibility=View.GONE; layout(); assertTrue(lower.requestFocus())
                    assertTrue(header.handleHomeContentDown(lower,host)); assertTrue(card.hasFocus()); assertFalse(sentinel.hasFocus())
                    card.visibility=View.GONE; layout(); assertTrue(lower.requestFocus())
                    assertTrue(header.handleHomeContentDown(lower,host)); assertTrue(lower.hasFocus())
                    header.selectDestination(R.id.navigation_search)
                    assertFalse(header.handleHomeContentDown(lower,host))
                } finally { (root.parent as? android.view.ViewGroup)?.removeView(root) }
            }
        }
    }
    @Test fun sourceBannerDownEntersPersonalShelfThenProviderRowsWithoutWrapping() {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                val root = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
                val nav = NextNavigationBar(activity).apply { setPersonalHome(false) }
                root.addView(nav, LinearLayout.LayoutParams(-1,-2))
                val master = androidx.recyclerview.widget.RecyclerView(activity).apply {
                    id = R.id.home_master_recycler
                    layoutManager = androidx.recyclerview.widget.LinearLayoutManager(activity)
                }
                root.addView(master, LinearLayout.LayoutParams(-1,0,1f))
                fun card(id: Int) = TextView(activity).apply { this.id=id; text="Fixture"; isFocusableInTouchMode=true; isClickable=true }
                val banner=card(R.id.home_preview_info_btt)
                val personal=com.lagradost.cloudstream3.ui.catalog.CatalogPage(activity,false,true,{},{},{},{ _,_ -> },{},embeddedPersonal=true)
                val resume=com.lagradost.cloudstream3.utils.DataStoreHelper.ResumeWatchingResult("Fixture show","https://fixture.invalid/show","fixture",com.lagradost.cloudstream3.TvType.TvSeries,null,null,11,42,1,1,false)
                personal.render(com.lagradost.cloudstream3.ui.catalog.CatalogState(profile="focus-fixture",resume=listOf(resume)))
                val header=LinearLayout(activity).apply {
                    orientation=LinearLayout.VERTICAL; id=R.id.home_header
                    addView(banner,LinearLayout.LayoutParams(-1,100))
                    addView(personal,LinearLayout.LayoutParams(-1,-2))
                }
                val providerCard=card(View.generateViewId())
                val providerRow=LinearLayout(activity).apply {
                    id=R.id.home_child_recyclerview
                    addView(providerCard,LinearLayout.LayoutParams(200,100))
                }
                master.adapter=object: androidx.recyclerview.widget.RecyclerView.Adapter<androidx.recyclerview.widget.RecyclerView.ViewHolder>() {
                    override fun getItemCount()=2
                    override fun getItemViewType(position:Int)=position
                    override fun onCreateViewHolder(parent:android.view.ViewGroup,viewType:Int):androidx.recyclerview.widget.RecyclerView.ViewHolder {
                        val child=if(viewType==0)header else providerRow
                        child.layoutParams=androidx.recyclerview.widget.RecyclerView.LayoutParams(-1,-2)
                        return object:androidx.recyclerview.widget.RecyclerView.ViewHolder(child){}
                    }
                    override fun onBindViewHolder(holder:androidx.recyclerview.widget.RecyclerView.ViewHolder,position:Int){}
                }
                activity.addContentView(root,FrameLayout.LayoutParams(-1,-1))
                try {
                    val w=activity.window.decorView.width;val h=activity.window.decorView.height
                    root.measure(View.MeasureSpec.makeMeasureSpec(w,View.MeasureSpec.EXACTLY),View.MeasureSpec.makeMeasureSpec(h,View.MeasureSpec.EXACTLY));root.layout(0,0,w,h)
                    val sources=nav.findViewById<View>(R.id.next_browse_sources)
                    val lower=sources.apply { isFocusableInTouchMode=true }
                    assertTrue(banner.requestFocus())
                    assertTrue(nav.handleHomeContentDown(banner,root))
                    val focus=root.findFocus()
                    assertTrue("Focus enters personal shelf",HomeContentFocus.contains(personal,focus))
                    assertTrue(nav.handleHomeContentDown(focus,root))
                    assertTrue(providerCard.hasFocus())
                    assertTrue(nav.handleHomeContentDown(providerCard,root))
                    assertTrue(providerCard.hasFocus());assertFalse(lower.hasFocus())
                    personal.render(com.lagradost.cloudstream3.ui.catalog.CatalogState(profile="focus-fixture"))
                    root.measure(View.MeasureSpec.makeMeasureSpec(w,View.MeasureSpec.EXACTLY),View.MeasureSpec.makeMeasureSpec(h,View.MeasureSpec.EXACTLY));root.layout(0,0,w,h)
                    assertTrue(banner.requestFocus());assertTrue(nav.handleHomeContentDown(banner,root));assertTrue(providerCard.hasFocus())
                } finally { (root.parent as? android.view.ViewGroup)?.removeView(root) }
            }
        }
    }

}
