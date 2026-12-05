package com.lagradost.cloudstream3.ui.livetv

import com.lagradost.cloudstream3.MainAPI
import com.lagradost.cloudstream3.TvType
import com.lagradost.cloudstream3.newLiveSearchResponse
import com.lagradost.cloudstream3.newMovieSearchResponse
import org.junit.Assert.*
import org.junit.Test

class LiveGuideTest {
    @Test fun singlePreferredSourceAndChannelNumberAreStable() {
        val defaults = LiveTvPreferences(null,"IT","")
        assertNull(defaults.selected(listOf("Other","TV")))
        assertEquals("TV",defaults.copy(source="TV").selected(listOf("Other","TV")))
        assertEquals("Other",defaults.copy(source="Other").selected(listOf("Other","TV")))
        assertNull(defaults.copy(source="Removed").selected(listOf("Other","TV")))
        assertNull(defaults.selected(emptyList()))
        val api = object : MainAPI() { override var name = "Fixture live" }
        val channel = LiveChannel(api.newLiveSearchResponse("Rai 1","https://fixture.invalid/channel",fix=false),api.name,
            LiveChannelMetadata(number=1))
        assertEquals("1 - Rai 1",channel.displayName)
        assertEquals("Rai 1",channel.copy(metadata=null).displayName)
    }

    @Test fun timestampsAndWindowRespectOffsets() {
        val start = XmlTvGuide.timestamp("20261205210000 +0100")!!
        assertEquals(XmlTvGuide.timestamp("20261205200000 +0000"),start)
        assertEquals(start,XmlTvGuide.timestamp("20261205200000"))
        assertNull(XmlTvGuide.timestamp("20260230000000 +0000"))
        assertNull(XmlTvGuide.timestamp("20261205200000 +2500"))
        val window = GuideWindow.around(start + 300_000)
        assertEquals(0f,window.position(start - 1),0.0001f)
        assertEquals(.5f,window.position(start + 60 * 60_000L),.0001f)
        assertEquals(1f,window.position(window.end + 1),.0001f)
        assertTrue(window.overlaps(TvProgramme(start - 1000,start + 1000,"Overlap")))
        assertFalse(window.overlaps(TvProgramme(window.end,window.end + 1000,"Later")))
    }

    @Test fun guideOnlyMatchesUnambiguousChannels() {
        val a = TvProgramme(100,200,"A")
        val b = TvProgramme(100,200,"B")
        val guide = LiveGuide(listOf(GuideChannel("one",listOf("Test 1","Ambiguous")),GuideChannel("two",listOf("Test 2","Ambiguous"))),mapOf("one" to listOf(a),"two" to listOf(b)))
        assertEquals(listOf(a),guide.programmes("TEST 1"))
        assertEquals(listOf(b),guide.programmes("two"))
        assertTrue(guide.programmes("Ambiguous").isEmpty())
        assertTrue(guide.programmes("Test 1 HD").isEmpty())
    }

    @Test fun excludesVodAndDeduplicatesWithinTheSource() {
        val api = object : MainAPI() { override var name = "Fixture live" }
        val one = api.newLiveSearchResponse("Channel","https://fixture.invalid/channel",fix=false)
        val movie = api.newMovieSearchResponse("Movie","https://fixture.invalid/movie",TvType.Movie,fix=false)
        assertEquals(listOf(one),liveChannels(listOf(one,movie,one),api.name).map { it.result })
        assertTrue(liveChannels(listOf(one),"Other provider").isEmpty())
    }

    @Test fun explicitMetadataIdWinsAndCountryFallbackIsScoped() {
        val api = object : MainAPI() { override var name = "Fixture live" }
        val channel = LiveChannel(api.newLiveSearchResponse("Rai 1 HD","https://fixture.invalid/channel",fix=false),api.name,
            LiveChannelMetadata(epgId="Rai1.it",epgName="Rai 1",country="IT",guideUrls=listOf("https://fixture.invalid/guide.xml")))
        val italian = TvProgramme(100,200,"Italian")
        val foreign = TvProgramme(100,200,"Other")
        val guide = LiveGuide(listOf(GuideChannel("Rai1.it",listOf("Rai 1")),GuideChannel("other",listOf("Rai 1"))),
            mapOf("Rai1.it" to listOf(italian),"other" to listOf(foreign)))
        assertEquals(listOf(italian),guide.programmes(channel))
        assertTrue(guide.programmes(channel.copy(metadata=null)).isEmpty())
        val candidates = CountryGuides.candidates(channel,"US","")
        assertEquals("https://fixture.invalid/guide.xml",candidates.first())
        assertEquals(CountryGuides.fallback("IT"),candidates.drop(1))
        assertTrue(candidates.none { "US1" in it })
        assertEquals(CountryGuides.fallback("GB"),CountryGuides.fallback("UK"))
        assertNull(CountryGuides.validUrl("https://user:pass@fixture.invalid/guide.xml"))
    }

    @Test fun conservativeNameMatchingAcceptsQualityButNotAmbiguousOrRegionalVariants() {
        val api = object : MainAPI() { override var name = "Fixture live" }
        fun channel(name: String) = LiveChannel(api.newLiveSearchResponse(name,"https://fixture.invalid/$name",fix=false),api.name)
        val programme = TvProgramme(100,200,"Programme")
        val guide = LiveGuide(listOf(GuideChannel("one",listOf("Rai 1")),GuideChannel("two",listOf("Rai 3 Campania"))),
            mapOf("one" to listOf(programme),"two" to listOf(programme)))
        assertEquals(listOf(programme),guide.programmes(channel("Rai 1 HD")))
        assertTrue(guide.programmes(channel("Rai 3" )).isEmpty())
    }
}
