package dev.cloudstream.next.bundled.trakt;

import com.lagradost.cloudstream3.tracking.CatalogTranslation;
import com.lagradost.cloudstream3.tracking.CatalogEpisodeMetadata;
import com.lagradost.cloudstream3.tracking.TrackingKind;
import com.lagradost.cloudstream3.tracking.TrackingTitle;
import org.json.JSONArray;
import org.junit.Test;
import java.util.Collections;
import java.util.List;
import static org.junit.Assert.*;

public class TraktLocalizationTest {
    @Test public void requestUsesAppLanguageAndPrefersMatchingRegion() throws Exception {
        TraktApi api = new TraktApi((auth,path,client,token,data)->{
            assertEquals("/shows/235/translations/pt",path);
            return new TraktApi.Reply(200,"[{\"language\":\"pt\",\"country\":\"pt\",\"title\":\"Portugal\",\"overview\":\"Resumo\"},{\"language\":\"pt\",\"country\":\"br\",\"title\":\"Brasil\"},{\"language\":\"en\",\"title\":\"English\"}]",0);
        });
        TrackingTitle media = new TrackingTitle("Original",TrackingKind.SHOW,1996,Collections.singletonMap("trakt","235"),null);
        CatalogTranslation localized = api.translation("fixture",null,media,"pt-BR");
        assertEquals("Brasil",localized.getTitle());
        assertEquals("Resumo",localized.getOverview());
        assertEquals("Original",media.getTitle());
        assertEquals("235",media.getIds().get("trakt"));
    }

    @Test public void missingTranslationIsNotMistakenForLocalizedOverview() throws Exception {
        JSONArray rows = new JSONArray("[{\"season\":1,\"number\":2,\"title\":\"Original\",\"overview\":\"English text\",\"translations\":[{\"language\":\"it\",\"title\":\"Titolo italiano\"}]}]");
        List<CatalogEpisodeMetadata> translated = TraktApi.readEpisodeMetadata(rows,1,"it-IT",true);
        assertEquals("Titolo italiano",translated.get(0).getTitle());
        assertNull(translated.get(0).getOverview());
        assertEquals(2,translated.get(0).getEpisode());
        assertNull(TraktApi.readEpisodeMetadata(rows,1,"de-DE",true).get(0).getTitle());
        assertEquals("English text",TraktApi.readEpisodeMetadata(rows,1,"en-GB",true).get(0).getOverview());
    }
    @Test public void upNextUsesServerEpisodeCoordinatesAndIgnoresUnwatchedOrFutureTitles() throws Exception {
        JSONArray rows = new JSONArray();
        long now=TraktApi.parseTime("2026-12-09T12:00:00Z");
        org.json.JSONObject show = new org.json.JSONObject().put("title","Fixture anime").put("year",2020)
            .put("ids",new org.json.JSONObject().put("trakt",42)).put("genres",new JSONArray().put("anime"));
        org.json.JSONObject ep=new org.json.JSONObject().put("season",2).put("number",1).put("first_aired","2025-01-01T10:00:00Z").put("runtime",24);
        org.json.JSONObject progress=new org.json.JSONObject().put("completed",12).put("last_watched_at","2026-12-01T10:00:00Z").put("next_episode",ep);
        rows.put(new org.json.JSONObject().put("show",show).put("progress",progress));
        rows.put(new org.json.JSONObject().put("show",show).put("progress",progress));
        rows.put(new org.json.JSONObject().put("show",show).put("progress",new org.json.JSONObject(progress.toString()).put("completed",0)));
        org.json.JSONObject futureShow=new org.json.JSONObject(show.toString()).put("ids",new org.json.JSONObject().put("trakt",99));
        rows.put(new org.json.JSONObject().put("show",futureShow).put("progress",new org.json.JSONObject(progress.toString()).put("next_episode",new org.json.JSONObject(ep.toString()).put("first_aired","2027-01-01T10:00:00Z"))));
        rows.put(new org.json.JSONObject().put("show",futureShow).put("progress",new org.json.JSONObject(progress.toString()).put("next_episode",org.json.JSONObject.NULL)));
        java.util.List<com.lagradost.cloudstream3.tracking.PlaybackCheckpoint> result=TraktApi.readNextEpisodes(rows,250,now);
        assertEquals(1,result.size());
        com.lagradost.cloudstream3.tracking.PlaybackCheckpoint p=result.get(0);
        assertEquals(TrackingKind.ANIME,p.getMedia().getKind());
        assertEquals(Integer.valueOf(2),p.getSeason()); assertEquals(Integer.valueOf(1),p.getEpisode());
        assertEquals(0.0,p.getPercent(),0.0); assertNull(p.getRemoteId());
        assertEquals(Long.valueOf(1440000L),p.getDurationMs());
    }

    @Test public void upNextReadsAdditionalPagesEvenWhenFirstPageIsShort() throws Exception {
        java.util.concurrent.atomic.AtomicInteger calls=new java.util.concurrent.atomic.AtomicInteger();
        TraktApi api=new TraktApi((auth,path,client,token,body)-> {
            int page=calls.incrementAndGet();
            assertTrue(path.contains("/sync/progress/up_next?")); assertTrue(path.endsWith("page="+page));
            String payload="[{\"show\":{\"title\":\"Fixture "+page+"\",\"ids\":{\"trakt\":"+page+"}},\"progress\":{\"completed\":1,\"last_watched_at\":\"2020-01-02T00:00:00Z\",\"next_episode\":{\"season\":1,\"number\":2,\"first_aired\":\"2020-01-01T00:00:00Z\"}}}]";
            return new TraktApi.Reply(200,payload,0,2);
        });
        assertEquals(2,api.nextEpisodes("fixture","token",250).size()); assertEquals(2,calls.get());
    }

}
