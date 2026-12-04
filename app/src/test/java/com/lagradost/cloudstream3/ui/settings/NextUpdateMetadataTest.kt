package com.lagradost.cloudstream3.ui.settings

import org.junit.Assert.*
import org.junit.Test

class NextUpdateMetadataTest {
    private val digest = "sha256:" + "a".repeat(64)
    private val url = NextUpdateMetadata.APK_URL

    @Test fun rollingAssetMetadata() {
        val update = NextUpdateMetadata.parse("CloudStream Next 0.10.0-alpha (versionCode=69)", digest, url)
        assertEquals(NextUpdateMetadata("0.10.0-alpha", 69), update)
        assertTrue(update!!.versionCode > 68)
        assertFalse(update.versionCode > 69)
        assertFalse(update.versionCode > 70)
    }

    @Test fun invalidMetadataRejected() {
        val label = "CloudStream Next 0.10.0-alpha (versionCode=69)"
        assertNull(NextUpdateMetadata.parse(null, digest, url))
        assertNull(NextUpdateMetadata.parse(label, null, url))
        assertNull(NextUpdateMetadata.parse(label, "sha256:abcd", url))
        assertNull(NextUpdateMetadata.parse(label, digest, "https://example.test/CloudstreamNext.apk"))
        assertNull(NextUpdateMetadata.parse(label.replace("69", "0"), digest, url))
        assertNull(NextUpdateMetadata.parse(label.replace("69", "999999999999999"), digest, url))
    }
}
