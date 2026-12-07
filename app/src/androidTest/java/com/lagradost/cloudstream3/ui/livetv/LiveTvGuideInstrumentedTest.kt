package com.lagradost.cloudstream3.ui.livetv

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Rect
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.Button
import androidx.recyclerview.widget.RecyclerView
import androidx.navigation.fragment.NavHostFragment
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.lagradost.cloudstream3.MainAPI
import com.lagradost.cloudstream3.MainActivity
import com.lagradost.cloudstream3.R
import com.lagradost.cloudstream3.ui.next.NextNavigationBar
import com.lagradost.cloudstream3.newLiveSearchResponse
import java.io.File
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class LiveTvGuideInstrumentedTest {
    @Test fun dpadReachesRecycledRowsAndNumericSearchJumpsToLastChannel() {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            lateinit var view: LiveTvGuideView
            lateinit var list: RecyclerView
            scenario.onActivity { activity ->
                val api = object : MainAPI() { override var name = "Fixture live" }
                val channels = (1..80).map { n -> LiveChannel(
                    api.newLiveSearchResponse("Demo $n","https://fixture.invalid/channel/$n",fix=false),api.name,
                    LiveChannelMetadata(number=n,country="IT")) }
                view = LiveTvGuideView(activity,{},{}) {}
                activity.addContentView(view,FrameLayout.LayoutParams(-1,-1))
                view.render(LiveTvState(channels=channels,selected=api.name))
                val width = activity.window.decorView.width
                val height = activity.window.decorView.height
                view.measure(View.MeasureSpec.makeMeasureSpec(width,View.MeasureSpec.EXACTLY),View.MeasureSpec.makeMeasureSpec(height,View.MeasureSpec.EXACTLY))
                view.layout(0,0,width,height)
                list = (0 until view.childCount).map(view::getChildAt).filterIsInstance<RecyclerView>().single()
                assertEquals(80,list.adapter?.itemCount)
                assertTrue(requireNotNull(list.findViewHolderForAdapterPosition(0)).itemView.requestFocus())
            }
            val instrumentation = InstrumentationRegistry.getInstrumentation()
            fun assertFocused(position: Int) {
                var focused = false
                var diagnostic = ""
                repeat(30) {
                    instrumentation.waitForIdleSync()
                    scenario.onActivity {
                        val row = list.findViewHolderForAdapterPosition(position)?.itemView
                        val bounds = Rect(row?.left ?: 0,row?.top ?: 0,row?.right ?: 0,row?.bottom ?: 0)
                        focused = row?.hasFocus() == true && bounds.top >= list.paddingTop &&
                            bounds.bottom <= list.height - list.paddingBottom
                        diagnostic = "focus=${row?.hasFocus()}, row=$bounds, viewport=${list.paddingTop}..${list.height-list.paddingBottom}"
                    }
                    if (focused) return
                    Thread.sleep(35)
                }
                assertTrue("Channel ${position+1} is not focused and fully visible ($diagnostic)",focused)
            }
            try {
                for (i in 0 until 24) {
                    scenario.onActivity {
                        val row = requireNotNull(list.findViewHolderForAdapterPosition(i)).itemView
                        assertTrue(row.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN,KeyEvent.KEYCODE_DPAD_DOWN)))
                    }
                    assertFocused(i+1)
                }
                scenario.onActivity {
                    assertFalse(view.findNumber(9999))
                    assertTrue(view.findNumber(80))
                }
                assertFocused(79)
                scenario.onActivity {
                    val row = requireNotNull(list.findViewHolderForAdapterPosition(79)).itemView
                    assertTrue(row.contentDescription.toString().startsWith("80 - Demo 80"))
                    assertTrue(row.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN,KeyEvent.KEYCODE_DPAD_DOWN)))
                }
                assertFocused(79)
                for (i in 79 downTo 70) {
                    scenario.onActivity {
                        val row = requireNotNull(list.findViewHolderForAdapterPosition(i)).itemView
                        assertTrue(row.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN,KeyEvent.KEYCODE_DPAD_UP)))
                    }
                    assertFocused(i-1)
                }
            } finally { scenario.onActivity { (view.parent as? ViewGroup)?.removeView(view) } }
        }
    }

    @Test fun tvTabOnlyParticipatesInNavigationWhenAvailable() {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                val header = NextNavigationBar(activity)
                header.setTrackingAvailable(true, true)
                val discover = header.findViewById<View>(R.id.next_nav_discover)
                val tv = header.findViewById<View>(R.id.next_nav_tv)
                val library = header.findViewById<View>(R.id.next_nav_library)
                assertEquals(View.GONE,tv.visibility)
                assertEquals(library.id,discover.nextFocusRightId)
                assertEquals(discover.id,library.nextFocusLeftId)
                header.setLiveTvAvailable(true)
                assertEquals(View.VISIBLE,tv.visibility)
                assertEquals(tv.id,discover.nextFocusRightId)
                assertEquals(tv.id,library.nextFocusLeftId)
                header.setLiveTvAvailable(false)
                assertEquals(View.GONE,tv.visibility)
                assertEquals(library.id,discover.nextFocusRightId)
                assertEquals(discover.id,library.nextFocusLeftId)
            }
        }
    }

    @Test fun tvSettingsBackReturnsToSettingsAndIsFocusable() {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                val host = activity.supportFragmentManager.findFragmentById(R.id.nav_host_fragment) as NavHostFragment
                host.navController.navigate(R.id.navigation_settings)
                host.navController.navigate(R.id.action_navigation_global_to_navigation_settings_tv)
                host.childFragmentManager.executePendingTransactions()
                val view = requireNotNull(host.childFragmentManager.primaryNavigationFragment?.view)
                val back = requireNotNull(view.findViewById<View>(R.id.next_tv_settings_back))
                assertTrue(back.isFocusable)
                assertTrue(back.isClickable)
                val first = requireNotNull(view.findViewById<View>(back.nextFocusDownId))
                assertEquals(back.id, first.nextFocusUpId)
                assertTrue(back.performClick())
                assertEquals(R.id.navigation_settings, host.navController.currentDestination?.id)
            }
        }
    }

    @Test fun numericKeypadOkIsFocusableAndSubmitsDigits() {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                var submitted: Int? = null
                val dialog = ChannelNumberDialog.show(activity) { submitted = it; true }
                fun buttons(view: View): List<Button> = if (view is Button) listOf(view)
                    else if (view is ViewGroup) (0 until view.childCount).flatMap { buttons(view.getChildAt(it)) } else emptyList()
                try {
                    val keys = buttons(requireNotNull(dialog.window).decorView)
                    val one = keys.single { it.text.toString() == "1" }
                    val zero = keys.single { it.text.toString() == "0" }
                    val ok = keys.single { it.text.toString().equals(activity.getString(android.R.string.ok),true) }
                    assertTrue(ok.isFocusable)
                    assertEquals(ok.id,zero.nextFocusRightId)
                    assertTrue(one.performClick())
                    assertTrue(zero.performClick())
                    assertTrue(ok.requestFocus())
                    assertTrue(ok.performClick())
                    assertEquals(10,submitted)
                } finally { dialog.dismiss() }
            }
        }
    }

    @Test fun parsesXmlTvWithTimezonesAndIgnoresMissingOrInvalidSchedules() {
        val now = XmlTvGuide.timestamp("20261205200000 +0100")!!
        val xml = """<?xml version="1.0" encoding="UTF-8"?>
            <tv>
              <channel id="fixture"><display-name>Fixture TV</display-name></channel>
              <programme start="20261205200000 +0100" stop="20261205210000 +0100" channel="fixture"><title>News &amp; weather</title><desc>Test programme</desc></programme>
              <programme start="20261205220000 +0100" stop="20261205210000 +0100" channel="fixture"><title>Invalid</title></programme>
              <programme start="20261205210000 +0100" channel="fixture"><title>Missing end</title></programme>
            </tv>""".trimIndent()
        val guide = XmlTvGuide.parse(xml.byteInputStream(),now)
        val programme = guide.programmes("Fixture TV").single()
        assertEquals("News & weather",programme.title)
        assertEquals(now,programme.start)
        assertEquals(now + 3_600_000L,programme.end)
        assertTrue(guide.programmes("Unknown TV").isEmpty())
    }

    @Test fun channelRowIsFocusableAndOpensTheSelectedLiveSource() {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                val api = object : MainAPI() { override var name = "Fixture live" }
                val channels = (1..6).map { number ->
                    LiveChannel(api.newLiveSearchResponse("Demo TV $number","https://fixture.invalid/channel/$number",fix=false),api.name)
                }
                val window = GuideWindow.around(System.currentTimeMillis())
                val guide = LiveGuide(channels.mapIndexed { i, channel -> GuideChannel("test$i",listOf(channel.name)) },
                    channels.mapIndexed { i, _ -> "test$i" to listOf(
                        TvProgramme(window.start,window.start + (i % 3 + 1) * GuideWindow.HALF_HOUR,"Demo programme"),
                        TvProgramme(window.start + (i % 3 + 1) * GuideWindow.HALF_HOUR,window.end,"Next programme")) }.toMap())
                var clicked: LiveChannel? = null
                val view = LiveTvGuideView(activity,{},{}) { clicked = it }
                activity.addContentView(view,FrameLayout.LayoutParams(-1,-1))
                try {
                    view.render(LiveTvState(sources=listOf(api.name),channels=channels,guide=guide,guideStatus=GuideStatus.READY))
                    val width = activity.window.decorView.width.takeIf { it > 0 } ?: activity.resources.displayMetrics.widthPixels
                    val height = activity.window.decorView.height.takeIf { it > 0 } ?: activity.resources.displayMetrics.heightPixels
                    view.measure(View.MeasureSpec.makeMeasureSpec(width,View.MeasureSpec.EXACTLY),View.MeasureSpec.makeMeasureSpec(height,View.MeasureSpec.EXACTLY))
                    view.layout(0,0,width,height)
                    val list = (0 until view.childCount).map(view::getChildAt).filterIsInstance<RecyclerView>().single()
                    val row = requireNotNull(list.findViewHolderForAdapterPosition(0)).itemView
                    assertTrue(row.isFocusable)
                    assertTrue(row.requestFocus())
                    assertTrue(row.performClick())
                    assertEquals(channels.first(),clicked)
                    val bitmap = Bitmap.createBitmap(width,height,Bitmap.Config.ARGB_8888)
                    view.draw(Canvas(bitmap))
                    File(activity.cacheDir,"next-tv-fixture.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG,100,it) }
                    bitmap.recycle()
                } finally { (view.parent as? ViewGroup)?.removeView(view) }
            }
        }
    }
}
