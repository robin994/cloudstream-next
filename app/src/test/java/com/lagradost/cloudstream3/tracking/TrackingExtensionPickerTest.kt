package com.lagradost.cloudstream3.tracking

import android.content.ActivityNotFoundException
import org.junit.Assert.*
import org.junit.Test

class TrackingExtensionPickerTest {
    @Test fun documentPickerWorksWithoutFallback() {
        var fallback = false
        assertTrue(TrackingExtensionPicker.open({}, { fallback = true }))
        assertFalse(fallback)
    }

    @Test fun missingDocumentPickerUsesContentPicker() {
        var fallback = false
        assertTrue(TrackingExtensionPicker.open({ throw ActivityNotFoundException() }, { fallback = true }))
        assertTrue(fallback)
    }

    @Test fun missingBothPickersDoesNotCrash() {
        assertFalse(TrackingExtensionPicker.open({ throw ActivityNotFoundException() }, { throw ActivityNotFoundException() }))
    }

    @Test fun blockedPickerDoesNotCrash() {
        assertFalse(TrackingExtensionPicker.open({ throw SecurityException() }, { throw IllegalStateException() }))
    }
}
