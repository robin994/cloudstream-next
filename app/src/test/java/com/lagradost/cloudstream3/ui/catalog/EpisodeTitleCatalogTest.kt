package com.lagradost.cloudstream3.ui.catalog

import com.lagradost.cloudstream3.tracking.CatalogEpisodeMetadata
import com.lagradost.cloudstream3.tracking.TrackingKind
import com.lagradost.cloudstream3.tracking.TrackingTitle
import com.lagradost.cloudstream3.DubStatus
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonArray
import org.junit.Assert.*
import org.junit.Test

class EpisodeTitleCatalogTest {
    private fun local(n: Int, title: String? = null, season: Int = 1, date: Long? = null) = CatalogEpisodeMetadata(season,n,title,null,null,null,null,date)
    private fun record(n: Int, title: String = "Original episode $n", date: Long? = 0L) = EpisodeTitleCatalog.Record(n,1,n,mapOf("en" to title,"it" to "Titolo $n"),date)

    @Test fun localizedAnimeUsesCanonicalAirDateAndKeepsSplitSpecialTitles() {
        val aired = 10 * 86_400_000L
        val first = record(11,date=aired)
        val next = record(12,date=aired+86_400_000L)
        val order = EpisodeTitleCatalog.AnimeResult(emptyMap(),AnimeEpisodeIdentity(mapOf((1 to 11) to 11,(1 to 12) to 11,(1 to 13) to 12)),listOf(first,next))
        val rows = listOf(local(11,"Titolo originale speciale",date=aired).copy(overview="Trama speciale"),local(12,"Titolo seguente",date=next.aired).copy(overview="Trama seguente"))
        val keys = setOf(1 to 11,1 to 12,1 to 13)
        val mapped = EpisodeTitleCatalog.localizedAnimeFromRows(order,keys,rows)
        assertEquals(keys,mapped.keys)
        assertNull(mapped[1 to 11]?.title)
        assertNull(mapped[1 to 12]?.title)
        assertEquals("Trama speciale",mapped[1 to 12]?.overview)
        assertEquals("Titolo seguente",mapped[1 to 13]?.title)
        assertEquals(13,mapped[1 to 13]?.episode)
        assertTrue(EpisodeTitleCatalog.localizedAnimeFromRows(order,keys,rows+rows.first().copy(episode=99)).keys.none { it.second in 11..12 })
        assertTrue(EpisodeTitleCatalog.localizedAnimeFromRows(order.copy(records=order.records+record(99,date=aired)),keys,rows).keys.none { it.second in 11..12 })
    }

    @Test fun anizipUsesAbsoluteKeyAndLanguageRatherThanTvdbNumber() {
        val json = Json.parseToJsonElement("""{"mappings":{"mal_id":21,"anilist_id":21},"episodes":{
            "1":{"episode":"1","title":{"it":"Il ragazzo di gomma","en":"Original title"},"seasonNumber":1,"episodeNumber":1},
            "500":{"episode":"500","title":{"it":"Un amico in trappola","en":"Stolen freedom"},"seasonNumber":14,"episodeNumber":19},
            "501":{"episode":"501","title":{"en":"English fallback"}},
            "S1":{"episode":"S1","title":{"it":"Speciale"}},"502":{"episode":"503","title":{"it":"Wrong"}}}}""").jsonObject
        val parsed = EpisodeTitleCatalog.parseAnime(json,mapOf("mal_id" to "21","anilist_id" to "21"))
        assertEquals(listOf(1,500,501),parsed.map { it.absolute })
        assertEquals("Il ragazzo di gomma",parsed[0].metadata(1 to 1,"it-IT").title)
        val episode = parsed[1].metadata(1 to 500,"it-IT")
        assertEquals("Un amico in trappola",episode.title)
        assertEquals(500,episode.episode)
        assertEquals(1,episode.season)
        assertEquals(14,parsed[1].season)
        assertEquals(19,parsed[1].number)
        assertEquals("English fallback",parsed[2].metadata(1 to 501,"it").title)
        assertTrue(EpisodeTitleCatalog.parseAnime(json,mapOf("mal_id" to "235")).isEmpty())
        assertTrue(EpisodeTitleCatalog.parseAnime(json,mapOf("mal_id" to "21","anilist_id" to "235")).isEmpty())
    }

    @Test fun longContinuousAnimeWithUndatedFutureSuffixGetsDisplayTitlesWithoutUnverifiedFillers() {
        val source = (1..1180).map { local(it,"[SUB] - Episodio $it") }
        val records = (1..1184).map { record(it,date=if(it<=1180) 0L else null) }
        val matches = EpisodeTitleCatalog.matchAnime(source,records,null,100_000L)
        assertEquals(1180,matches.size)
        assertEquals("Titolo 500",matches[1 to 500]?.record?.metadata(1 to 500,"it")?.title)
        assertFalse(requireNotNull(matches[1 to 500]).verifiedOrder)
        assertEquals("Titolo 500",EpisodeMetadata.merge(source[499],matches[1 to 500]?.record?.metadata(1 to 500,"it")).title)
    }

    @Test fun aMissingOrShiftedEditionMustNotGetBlindNumberMatches() {
        val records = (1..54).map { record(it) }
        assertTrue(EpisodeTitleCatalog.matchAnime((1..55).map { local(it) },records,null,100_000L).isEmpty())
        assertTrue(EpisodeTitleCatalog.matchAnime((1..53).map { local(it) },records,null,100_000L).isEmpty())
        val shifted = (1..54).map { local(it,if(it==53) "Original episode 52" else null) }
        val matches = EpisodeTitleCatalog.matchAnime(shifted,records,null,100_000L)
        assertEquals(setOf(1 to 53),matches.keys)
        assertEquals(52,matches[1 to 53]?.record?.absolute)
        assertTrue(requireNotNull(matches[1 to 53]).verifiedOrder)
        val explicit = AnimeEpisodeIdentity(mapOf((1 to 53) to 52,(1 to 54) to 52,(1 to 55) to 53))
        assertEquals(setOf(1 to 55),EpisodeTitleCatalog.matchAnime((53..55).map { local(it) },records,explicit,100_000L).keys)
    }

    @Test fun missingAudioEpisodesDoNotShiftTitlesOrBlockTheWholeLongSeries() {
        val holes = setOf(24,492,590,990)
        val source = (1..1180).filterNot { it in holes }.map { local(it) }
        val records = (1..1184).map { record(it,date=if(it<=1180) 0L else null) }
        val matches = EpisodeTitleCatalog.matchAnime(source,records,null,100_000L)
        assertEquals(1176,matches.size)
        assertEquals("Titolo 1",matches[1 to 1]?.record?.metadata(1 to 1,"it")?.title)
        assertEquals("Titolo 750",matches[1 to 750]?.record?.metadata(1 to 750,"it")?.title)
        assertEquals(750,matches[1 to 750]?.record?.absolute)
        assertNull(matches[1 to 590])
        assertFalse(requireNotNull(matches[1 to 750]).verifiedOrder)
    }

    @Test fun trackerSeasonCoordinatesResolveToNativeAbsoluteNumberAndRespectEditionIdentity() {
        val row = EpisodeTitleCatalog.Record(750,18,4,mapOf("it" to "Situazione disperata","en" to "A difficult situation"),1468713600000L)
        val ids = mapOf("mal" to "21","tvdb" to "81797","imdb" to "tt0388629")
        val result = EpisodeTitleCatalog.AnimeResult(mapOf((1 to 750) to EpisodeTitleCatalog.Match(row,false)),null,listOf(row),ids)
        val tracker = TrackingTitle("Fixture",TrackingKind.SHOW,1999,mapOf("tvdb" to "81797","imdb" to "tt0388629"))
        val selected = CatalogCoordinates(18,4,DubStatus.Subbed)
        assertEquals(row,EpisodeTitleCatalog.trackerRecord(result,tracker,selected,CatalogEpisodeHint()))
        assertEquals(row,EpisodeTitleCatalog.trackerRecord(result,tracker,CatalogCoordinates(18,750),CatalogEpisodeHint()))
        assertEquals(row,EpisodeTitleCatalog.trackerRecord(result,tracker,CatalogCoordinates(20,99),CatalogEpisodeHint(listOf("Situazione disperata"),row.aired)))
        assertNull(EpisodeTitleCatalog.trackerRecord(result,tracker.copy(ids=mapOf("tvdb" to "99999")),selected,CatalogEpisodeHint(listOf("Situazione disperata"))))
        assertNull(EpisodeTitleCatalog.trackerRecord(result,tracker,CatalogCoordinates(1,4),CatalogEpisodeHint()))
        assertEquals(CatalogCoordinates(1,750,DubStatus.Subbed),EpisodeTitleCatalog.sourceCoordinate(result,row,selected.audio))
        assertNull(EpisodeTitleCatalog.sourceCoordinate(result.copy(matches=emptyMap()),row,selected.audio))
        assertNull(EpisodeTitleCatalog.sourceCoordinate(result.copy(matches=result.matches + ((1 to 751) to EpisodeTitleCatalog.Match(row,true))),row,selected.audio))
    }

    @Test fun tvmazeKeepsSeasonCoordinatesAndDoesNotInventTranslation() {
        val parsed = EpisodeTitleCatalog.parseTv(Json.parseToJsonElement("""[
            {"season":1,"number":1,"name":"Pilot","airdate":"2001-01-01"},
            {"season":2,"number":1,"name":"New chapter"},
            {"season":2,"number":null,"name":"Special"}]""").jsonArray)
        assertEquals(2,parsed.size)
        assertEquals("New chapter",parsed[1].metadata(2 to 1,"it").title)
        assertNull(parsed[1].localized("it"))
    }

    @Test fun trackerFillersAndLocalizedDescriptionsFollowCanonicalIdentityNotLocalNumber() {
        val row = EpisodeTitleCatalog.Record(14,1,14,mapOf("en" to "A particular case"),null)
        val ids = mapOf("mal" to "235","tvdb" to "72454","imdb" to "tt0131179")
        val result = EpisodeTitleCatalog.AnimeResult(mapOf((1 to 15) to EpisodeTitleCatalog.Match(row,true)),null,listOf(row),ids)
        val target = TrackingTitle("Fixture",TrackingKind.ANIME,1996,ids)
        val ep = local(14).copy(title="A particular case",overview="Trama italiana")
        assertEquals(setOf(1 to 14),EpisodeTitleCatalog.trackerFillers(result,target,listOf(ep),setOf(14)))
        assertTrue(EpisodeTitleCatalog.trackerFillers(result,target.copy(ids=mapOf("tvdb" to "99")),listOf(ep),setOf(14)).isEmpty())
        val localized = EpisodeTitleCatalog.localizedSourceEpisodes(result,target,setOf(1 to 15),listOf(ep))
        assertEquals("Trama italiana",localized[1 to 15]?.overview)
        assertEquals(15,localized[1 to 15]?.episode)
        assertTrue(EpisodeTitleCatalog.localizedSourceEpisodes(result,target,setOf(1 to 14),listOf(ep)).isEmpty())
        assertTrue(EpisodeTitleCatalog.localizedSourceEpisodes(result,target,setOf(1 to 15),listOf(ep,ep)).isEmpty())
    }
}
