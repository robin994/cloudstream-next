package com.lagradost.cloudstream3.ui.player

import android.content.Context
import android.content.pm.PackageManager
import android.content.res.Configuration
import androidx.preference.PreferenceManager
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.lagradost.cloudstream3.CommonActivity
import com.lagradost.cloudstream3.MainActivity
import com.lagradost.cloudstream3.R
import com.lagradost.cloudstream3.ui.player.PlayerPipHelper.isPIPAllowedOnDevice
import com.lagradost.cloudstream3.ui.player.PlayerPipHelper.isPIPPossible
import com.lagradost.cloudstream4.compose.DeviceLayout.Companion.isAutoTv
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class PlayerPipInstrumentedTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext

    private fun withLayout(layout: Int, block: () -> Unit) {
        val preferences = PreferenceManager.getDefaultSharedPreferences(context)
        val key = context.getString(R.string.app_layout_key)
        val previous = preferences.getInt(key, -1)
        val existed = preferences.contains(key)
        try {
            assertTrue(preferences.edit().putInt(key, layout).commit())
            block()
        } finally {
            val editor = preferences.edit()
            if (existed) editor.putInt(key, previous) else editor.remove(key)
            assertTrue(editor.commit())
        }
    }

    private fun isTv(context: Context): Boolean = isAutoTv(context) ||
        (context.resources.configuration.uiMode and Configuration.UI_MODE_TYPE_MASK) == Configuration.UI_MODE_TYPE_TELEVISION ||
        context.packageManager.hasSystemFeature(PackageManager.FEATURE_LEANBACK)

    @Test fun explicitTvLayoutBlocksPip() = withLayout(1) {
        assertFalse(context.isPIPAllowedOnDevice())
        assertFalse(context.isPIPPossible())
    }

    @Test fun physicalTvCannotEnablePipEvenInPhoneLayout() {
        assumeTrue(isTv(context))
        withLayout(0) {
            assertFalse(context.isPIPAllowedOnDevice())
            assertFalse(context.isPIPPossible())
        }
    }

    @Test fun playbackOnTvClearsPipEntryState() {
        assumeTrue(isTv(context))
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                try {
                    CommonActivity.isPipDesired = true
                    PlayerPipHelper.updatePIPModeActions(activity, CSPlayerLoading.IsPlaying, true, null)
                    assertFalse(CommonActivity.isPipDesired)
                    assertFalse(activity.isPIPPossible())
                } finally {
                    CommonActivity.isPipDesired = false
                }
            }
        }
    }

    @Test fun mobileLayoutRemainsEligibleOnNonTvDevices() {
        assumeTrue(!isTv(context))
        withLayout(0) { assertTrue(context.isPIPAllowedOnDevice()) }
    }
}
