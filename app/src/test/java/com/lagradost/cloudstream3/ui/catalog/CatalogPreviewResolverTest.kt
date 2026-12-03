package com.lagradost.cloudstream3.ui.catalog

import com.lagradost.cloudstream3.TrailerData
import org.junit.Assert.*
import org.junit.Test

class CatalogPreviewResolverTest {
    private val first = "P3uI5sLosKU"
    private val second = "77d1smyqkYA"
    private fun trailer(url: String, raw: Boolean = false) = TrailerData(url, null, raw)
    @Test fun directVideoPreferredAndOfficialEmbedsDeduplicated() {
        val candidates = CatalogPreviewResolver.candidates(listOf(trailer("https://youtube.com/watch?v=$first"), trailer("https://youtu.be/$first"), trailer("https://youtu.be/$second"), trailer("https://fixture.invalid/trailer.mp4",true)))
        assertEquals(3,candidates.size)
        assertEquals("video/mp4",candidates[0].mime)
        assertEquals(listOf(first,second),candidates.drop(1).map { it.youtubeId })
    }
    @Test fun noGuessedMediaOrLookalikeEmbedHosts() {
        assertNull(CatalogPreviewResolver.youtubeId("https://youtube.com.fixture.invalid/watch?v=$first"))
        assertNull(CatalogPreviewResolver.youtubeId("https://youtube.com@fixture.invalid/watch?v=$first"))
        assertNull(CatalogPreviewResolver.youtubeId("http://youtube.com/watch?v=$first"))
        val external = CatalogPreviewResolver.candidates(listOf(trailer("https://fixture.invalid/trailer-page"))).single()
        assertTrue(external.externalOnly)
        assertTrue(CatalogPreviewResolver.candidates(listOf(trailer("http://fixture.invalid/trailer.mp4",true))).isEmpty())
    }
}
