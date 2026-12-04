package com.lagradost.cloudstream3.tracking

import android.content.ActivityNotFoundException

/** Some Android TV firmware has no document activity or content picker. */
internal object TrackingExtensionPicker {
    fun open(openDocument: () -> Unit, getContent: () -> Unit): Boolean {
        fun tryLaunch(launch: () -> Unit): Boolean = try {
            launch()
            true
        } catch (_: ActivityNotFoundException) {
            false
        } catch (_: SecurityException) {
            false
        } catch (_: IllegalStateException) {
            false
        }
        return tryLaunch(openDocument) || tryLaunch(getContent)
    }
}
