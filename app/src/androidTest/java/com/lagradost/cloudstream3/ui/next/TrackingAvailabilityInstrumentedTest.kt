package com.lagradost.cloudstream3.ui.next

import android.content.Context
import android.view.ContextThemeWrapper
import android.view.View
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.lagradost.cloudstream3.CloudStreamApp.Companion.removeKeys
import com.lagradost.cloudstream3.MainActivity
import com.lagradost.cloudstream3.R
import com.lagradost.cloudstream3.tracking.BundledTracking
import com.lagradost.cloudstream3.tracking.PlaybackCheckpoint
import com.lagradost.cloudstream3.tracking.PlaybackSync
import com.lagradost.cloudstream3.tracking.PlaybackSyncProvider
import com.lagradost.cloudstream3.tracking.TrackingEvent
import com.lagradost.cloudstream3.tracking.TrackingRegistry
import com.lagradost.cloudstream3.tracking.TrackingTitle
import java.util.UUID
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class TrackingAvailabilityInstrumentedTest {
    @Test fun navigationOnlyShowsAvailableTrackingFeatures() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        instrumentation.runOnMainSync {
            val header = NextNavigationBar(ContextThemeWrapper(instrumentation.targetContext, R.style.AppTheme))
            val discover = header.findViewById<View>(R.id.next_nav_discover)
            val sources = header.findViewById<View>(R.id.next_browse_sources)
            val home = header.findViewById<View>(R.id.next_nav_home)
            val personal = if (home.parent === sources.parent) home else header.findViewById<View>(R.id.next_recommendations)
            val library = header.findViewById<View>(R.id.next_nav_library)
            assertEquals(View.GONE, personal.visibility)
            assertEquals(View.GONE, discover.visibility)
            assertEquals(View.VISIBLE, sources.visibility)
            assertEquals(View.VISIBLE, library.visibility)
            header.setTrackingAvailable(true, false)
            header.setPersonalHome(true)
            assertEquals(View.VISIBLE, personal.visibility)
            assertTrue(personal.isSelected)
            assertEquals(View.GONE, discover.visibility)
            header.setTrackingAvailable(true, true)
            assertEquals(View.VISIBLE, discover.visibility)
            header.setTrackingAvailable(false, false)
            assertEquals(View.GONE, personal.visibility)
            assertEquals(View.GONE, discover.visibility)
            assertTrue(sources.isSelected)
            assertEquals(View.VISIBLE, library.visibility)
        }
    }

    @Test fun connectedDefaultSyncsByDefaultButExplicitOptOutIsPreserved() {
        val profile = "next-test-${UUID.randomUUID()}"
        val other = "next-test-${UUID.randomUUID()}"
        val identity = TrackingRegistry.identity(profile)
        val owner = "fixture-${UUID.randomUUID()}"
        var connected = true
        val provider = object : PlaybackSyncProvider {
            override val id = "fixture-default-sync"
            override val name = "Fixture tracking"
            override fun isConnected(profileId: String) = connected && profileId == identity
            override fun configure(context: Context, profileId: String, onChanged: Runnable) = Unit
            override fun recommendations(profileId: String, limit: Int) = emptyList<TrackingTitle>()
            override fun history(profileId: String, limit: Int) = emptyList<TrackingEvent>()
            override fun record(profileId: String, event: TrackingEvent) = false
            override fun playbackAccountKey(profileId: String) = if (isConnected(profileId)) "fixture-binding" else null
            override fun playback(profileId: String, accountKey: String, limit: Int) = emptyList<PlaybackCheckpoint>()
            override fun savePlayback(profileId: String, accountKey: String, checkpoint: PlaybackCheckpoint) = false
            override fun removePlayback(profileId: String, accountKey: String, remoteId: String) = false
        }
        try {
            TrackingRegistry.providers.register(owner, provider)
            TrackingRegistry.selectInitial(profile)
            assertSame(provider, TrackingRegistry.active(profile))
            assertTrue(PlaybackSync.enabled(profile, provider))
            assertNotNull(PlaybackSync.active(profile))
            assertNull(PlaybackSync.active(other))
            PlaybackSync.enable(profile, provider, false)
            assertFalse(PlaybackSync.enabled(profile, provider))
            assertNull(PlaybackSync.active(profile))
            TrackingRegistry.select(profile, null)
            TrackingRegistry.selectInitial(profile)
            assertNull(TrackingRegistry.active(profile))
            TrackingRegistry.select(profile, provider.id)
            assertNull(PlaybackSync.active(profile))
            connected = false
            assertNull(TrackingRegistry.active(profile))
            assertFalse(PlaybackSync.enabled(profile, provider))
        } finally {
            TrackingRegistry.providers.unregister(owner)
            removeKeys(profile)
            removeKeys(other)
        }
    }

    @Test fun builtInTraktIsAvailableEvenAfterAnUnrelatedCrash() {
        val previous = MainActivity.lastError
        MainActivity.lastError = "Regression test: unrelated crash"
        try {
            ActivityScenario.launch(MainActivity::class.java).use { scenario ->
                scenario.onActivity { activity ->
                    val provider = TrackingRegistry.providers.get("trakt")
                    assertNotNull("Trakt must be registered before the safe mode dialog", provider)
                    assertTrue(provider is PlaybackSyncProvider)
                    BundledTracking.ensureLoaded(activity)
                    assertSame(provider, TrackingRegistry.providers.get("trakt"))
                }
            }
        } finally {
            MainActivity.lastError = previous
        }
    }
}
