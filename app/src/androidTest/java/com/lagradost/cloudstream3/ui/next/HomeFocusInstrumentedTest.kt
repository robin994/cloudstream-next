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
                    val lower = header.findViewById<View>(R.id.next_browse_sources).apply { isFocusableInTouchMode=true }
                    assertEquals(lower.id, home.nextFocusDownId)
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
}
