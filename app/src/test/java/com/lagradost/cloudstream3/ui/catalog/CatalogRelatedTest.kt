package com.lagradost.cloudstream3.ui.catalog

import android.content.Context
import com.lagradost.cloudstream3.tracking.*
import org.junit.Assert.*
import org.junit.Test

class CatalogRelatedTest {
    private fun entry(title: String,id: String,year: Int = 2006) = CatalogEntry(
        TrackingTitle(title,TrackingKind.SHOW,year,mapOf("trakt" to id)),null,null,null,null)

    @Test fun removesSelfDuplicatesAndUnidentifiableRowsButKeepsDistinctRelatedTitles() {
        val original = entry("Dexter","1")
        val sequel = entry("Dexter: New Blood","2",2021)
        val prequel = entry("Dexter: Original Sin","3",2024)
        val other = entry("Dexter","4",2025)
        val bad = entry("","5")
        val unknown = entry("No identity","")
        assertEquals(listOf(sequel,prequel,other),CatalogRelated.filter(original.media,
            listOf(original,sequel,sequel.copy(overview="duplicate"),bad,unknown,prequel,other)))
        assertTrue(CatalogRelated.filter(original.media,listOf(original,bad,unknown)).isEmpty())
        assertEquals(CatalogRelated.LIMIT,CatalogRelated.filter(original.media,(20..60).map { entry("Related $it","$it") }).size)
    }

    @Test fun cachesByProviderProfileAndTitleAndRetriesFailures() {
        var calls = 0
        var fail = true
        val original = entry("Fixture","101")
        val other = entry("Related","102")
        val provider = object : CatalogRelatedProvider {
            override val id = "related-test"
            override val name = "Fixture"
            override fun isConnected(profileId: String) = true
            override fun configure(context: Context, profileId: String, onChanged: Runnable) = Unit
            override fun recommendations(profileId: String, limit: Int) = emptyList<TrackingTitle>()
            override fun history(profileId: String, limit: Int) = emptyList<TrackingEvent>()
            override fun record(profileId: String, event: TrackingEvent) = false
            override fun catalog(profileId: String, section: CatalogSection, limit: Int) = emptyList<CatalogEntry>()
            override fun related(profileId: String, media: TrackingTitle, limit: Int): List<CatalogEntry> {
                calls++; if (fail) error("network")
                return listOf(other)
            }
        }
        assertTrue(runCatching { CatalogRelated.fetch("a",provider,original.media) }.isFailure)
        fail = false
        assertEquals(CatalogRelatedSections(emptyList(),listOf(other)),CatalogRelated.fetch("a",provider,original.media))
        CatalogRelated.fetch("a",provider,original.media.copy(posterUrl="https://example.test/a.jpg"))
        assertEquals(2,calls)
        CatalogRelated.fetch("b",provider,original.media)
        assertEquals(3,calls)
        CatalogRelated.fetch("a",provider,other.media)
        assertEquals(4,calls)
    }

    @Test fun franchiseSortsByReleaseDateAndRecommendationsRemainInProviderOrder() {
        val original = entry("Original","1")
        val sequel = entry("Sequel","2",2026)
        val prequel = entry("Prequel","3",2017)
        val spinoff = entry("Spin-off","4",2024)
        val earlier = entry("Z earlier","5",2024).copy(releaseAtMs=1704067200000L)
        val later = entry("A later","6",2024).copy(releaseAtMs=1733011200000L)
        val undated = entry("Undated","7").let { it.copy(media=it.media.copy(year=null)) }
        val a = entry("Recommendation A","8",2022)
        val b = entry("Recommendation B","9",2000)
        val sections = CatalogRelated.separate(original.media,CatalogRelatedSections(
            listOf(sequel,later,original,undated,prequel,spinoff,earlier,prequel),
            listOf(a,sequel,original,b,spinoff,a)))
        assertEquals(listOf(prequel,earlier,later,spinoff,sequel,undated),sections.franchise)
        assertEquals(listOf(a,b),sections.recommendations)
    }
}
