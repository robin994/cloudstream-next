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

    @Test fun rollingReleaseParsesPublicGithubAsset() {
        val response = """{"tag_name":"next-latest","draft":false,"body":null,"prerelease":true,
            "assets":[{"name":"CloudstreamNext.apk","size":92734832,"browser_download_url":"$url",
            "content_type":"application/vnd.android.package-archive","digest":"$digest",
            "label":"CloudStream Next 0.10.1-alpha (versionCode=70)","state":"uploaded","node_id":"asset-id"}]}"""
        val update = GithubReleases.parseRelease(response)
        assertEquals(70, update.versionCode)
        assertEquals("0.10.1-alpha", update.displayName)
        assertEquals("asset-id", update.nodeId)
        assertEquals("", update.changeLog)
        assertEquals(update, GithubReleases.parseRelease(response.replace("application/vnd.android.package-archive", "application/octet-stream")))
        assertTrue(runCatching { GithubReleases.parseRelease(response.replace("\"draft\":false", "\"draft\":true")) }.isFailure)
        assertTrue(runCatching { GithubReleases.parseRelease(response.replace("\"uploaded\"", "\"new\"")) }.isFailure)
    }
}
