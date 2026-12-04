package com.lagradost.cloudstream3.ui.next

import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.lagradost.cloudstream3.MainActivity
import com.lagradost.cloudstream3.tracking.BundledTracking
import com.lagradost.cloudstream3.tracking.PlaybackSyncProvider
import com.lagradost.cloudstream3.tracking.TrackingRegistry
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class TrackingAvailabilityInstrumentedTest {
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
