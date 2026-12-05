package dev.cloudstream.next.bundled.trakt;

import androidx.test.ext.junit.runners.AndroidJUnit4;
import com.lagradost.cloudstream3.tracking.CatalogEntry;
import com.lagradost.cloudstream3.tracking.TrackingKind;
import com.lagradost.cloudstream3.tracking.TrackingTitle;
import org.junit.Test;
import org.junit.runner.RunWith;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import org.json.JSONArray;
import org.json.JSONObject;
import static org.junit.Assert.*;

@RunWith(AndroidJUnit4.class)
public class RelatedTraktInstrumentedTest {
    @Test public void relatedUsesCorrectEndpointAndResolvesExternalIds() throws Exception {
        final List<String> calls = new ArrayList<>();
        TraktApi api = new TraktApi((auth,path,client,token,data)->{
            calls.add(path); assertFalse(auth); assertNull(token); assertNull(data);
            if(path.equals("/search/imdb/tt0773262?type=show")) return new TraktApi.Reply(200,"[{\"show\":{\"title\":\"Dexter\",\"year\":2006,\"ids\":{\"trakt\":1,\"imdb\":\"tt0773262\"}}}]",0);
            if(path.equals("/shows/1/related?limit=18&extended=full")) return new TraktApi.Reply(200,"[{\"title\":\"Dexter\",\"ids\":{\"trakt\":1}},{\"title\":\"Dexter: New Blood\",\"year\":2021,\"ids\":{\"trakt\":2},\"images\":{\"poster\":[\"cdn.example.test/poster.webp\"]}},{\"title\":\"Dexter: New Blood\",\"ids\":{\"trakt\":2}},{\"title\":\"Missing ID\"}]",0);
            if(path.equals("/movies/10/related?limit=18&extended=full")) return new TraktApi.Reply(200,"[{\"title\":\"Related film\",\"ids\":{\"trakt\":11}}]",0);
            throw new AssertionError("Unexpected endpoint "+path);
        });
        TrackingTitle source = new TrackingTitle("Dexter",TrackingKind.SHOW,2006,Collections.singletonMap("imdb","tt0773262"),null);
        List<CatalogEntry> shows = api.related("fixture",source,18);
        assertEquals(1,shows.size()); assertEquals("Dexter: New Blood",shows.get(0).getMedia().getTitle());
        assertEquals("https://cdn.example.test/poster.webp",shows.get(0).getMedia().getPosterUrl());
        TrackingTitle movie = new TrackingTitle("Movie",TrackingKind.MOVIE,2020,Collections.singletonMap("trakt","10"),null);
        List<CatalogEntry> movies = api.related("fixture",movie,18);
        assertEquals(1,movies.size()); assertEquals(TrackingKind.MOVIE,movies.get(0).getMedia().getKind());
        assertTrue(api.related("fixture",new TrackingTitle("Unknown",TrackingKind.SHOW,null,Collections.emptyMap(),null),18).isEmpty());
        assertEquals(3,calls.size());
    }

    private static TrackingTitle show(String title,String imdb) {
        return new TrackingTitle(title,TrackingKind.SHOW,null,Collections.singletonMap("imdb",imdb),null);
    }

    @Test public void franchiseIsPrioritizedEvenIfTraktRelatedOmitsIt() throws Exception {
        TrackingTitle root = new TrackingTitle("The Big Bang Theory",TrackingKind.SHOW,2007,Map.of("trakt","1","imdb","tt0898266"),null);
        List<TrackingTitle> franchise=Arrays.asList(show("Young Sheldon","tt6226232"),show("Stuart Fails to Save the Universe","tt27497393"),show("Georgie & Mandy's First Marriage","tt31589662"));
        TraktApi api = new TraktApi((auth,path,client,token,data)->{
            assertNull(token);assertNull(data);
            if(path.equals("/shows/1/related?limit=18&extended=full"))return new TraktApi.Reply(200,"[{\"title\":\"Generic sitcom\",\"ids\":{\"trakt\":5}},{\"title\":\"Young Sheldon\",\"ids\":{\"trakt\":2,\"imdb\":\"tt6226232\"}}]",0);
            if(path.equals("/search/imdb/tt27497393?type=show&extended=full"))return new TraktApi.Reply(200,"[{\"show\":{\"title\":\"Stuart Fails to Save the Universe\",\"ids\":{\"trakt\":3,\"imdb\":\"tt27497393\"}}}]",0);
            if(path.equals("/search/imdb/tt31589662?type=show&extended=full"))return new TraktApi.Reply(200,"[{\"show\":{\"title\":\"Wrong identity\",\"ids\":{\"trakt\":99,\"imdb\":\"tt0000000\"}}},{\"show\":{\"title\":\"Georgie & Mandy's First Marriage\",\"ids\":{\"trakt\":4,\"imdb\":\"tt31589662\"}}}]",0);
            throw new AssertionError("Unexpected endpoint "+path);
        },(path,client,token)->{throw new AssertionError("Unexpected delete");},target->{assertEquals(root,target);return franchise;});
        com.lagradost.cloudstream3.tracking.CatalogRelatedSections sections=api.relatedSections("fixture",root,18);
        List<CatalogEntry> result=sections.getFranchise();
        assertEquals(3,result.size());
        assertEquals("Young Sheldon",result.get(0).getMedia().getTitle());
        assertEquals("Stuart Fails to Save the Universe",result.get(1).getMedia().getTitle());
        assertEquals("Georgie & Mandy's First Marriage",result.get(2).getMedia().getTitle());
        assertEquals(1,sections.getRecommendations().size());
        assertEquals("Generic sitcom",sections.getRecommendations().get(0).getMedia().getTitle());
    }

    private static JSONObject entity(String name,String imdb,String... links)throws Exception {
        JSONObject claims=new JSONObject();
        claims.put("P31",new JSONArray().put(new JSONObject().put("mainsnak",new JSONObject().put("datavalue",new JSONObject().put("value",new JSONObject().put("id","Q5398426"))))));
        claims.put("P345",new JSONArray().put(new JSONObject().put("mainsnak",new JSONObject().put("datavalue",new JSONObject().put("value",imdb)))));
        JSONArray children=new JSONArray();
        for(String link:links)children.put(new JSONObject().put("mainsnak",new JSONObject().put("datavalue",new JSONObject().put("value",new JSONObject().put("id",link)))));
        claims.put("P2512",children);
        return new JSONObject().put("claims",claims).put("labels",new JSONObject().put("en",new JSONObject().put("value",name)));
    }

    @Test public void wikidataFollowsExplicitRelationsAndSecondHopByExactExternalId() throws Exception {
        JSONObject root=entity("The Big Bang Theory","tt0898266","Q30014613","Q138836131");
        JSONObject young=entity("Young Sheldon","tt6226232","Q125755654");
        JSONObject stuart=entity("Stuart Fails to Save the Universe","tt27497393");
        JSONObject georgie=entity("Georgie & Mandy's First Marriage","tt31589662");
        List<TrackingTitle> result=TraktApi.WikidataFranchises.find(show("Big Bang Theory","tt0898266"),query->{
            if(query.startsWith("action=query"))return new JSONObject("{\"query\":{\"search\":[{\"title\":\"Q8539\"}]}}");
            if(query.endsWith("ids=Q8539"))return new JSONObject().put("entities",new JSONObject().put("Q8539",root));
            if(query.endsWith("ids=Q30014613%7CQ138836131"))return new JSONObject().put("entities",new JSONObject().put("Q30014613",young).put("Q138836131",stuart));
            if(query.endsWith("ids=Q125755654"))return new JSONObject().put("entities",new JSONObject().put("Q125755654",georgie));
            throw new AssertionError("Unexpected graph query "+query);
        });
        assertEquals(3,result.size());
        assertEquals("Young Sheldon",result.get(0).getTitle());
        assertEquals("Stuart Fails to Save the Universe",result.get(1).getTitle());
        assertEquals("Georgie & Mandy's First Marriage",result.get(2).getTitle());
        assertTrue(TraktApi.WikidataFranchises.find(show("Unrelated","tt0000000"),query->{
            if(query.startsWith("action=query"))return new JSONObject("{\"query\":{\"search\":[{\"title\":\"Q8539\"}]}}");
            return new JSONObject().put("entities",new JSONObject().put("Q8539",root));
        }).isEmpty());
    }

    @Test public void wikidataUnavailableDoesNotHideOrdinaryRecommendations()throws Exception {
        TraktApi api=new TraktApi((auth,path,client,token,data)->new TraktApi.Reply(200,"[{\"title\":\"Related\",\"ids\":{\"trakt\":2}}]",0),(path,client,token)->{throw new AssertionError();},target->{throw new IllegalStateException("offline");});
        TrackingTitle root=new TrackingTitle("Original",TrackingKind.SHOW,2020,Map.of("trakt","1","imdb","tt0898266"),null);
        assertEquals("Related",api.related("fixture",root,18).get(0).getMedia().getTitle());
    }

    @Test public void episodeTranslationsPreferRequestedLanguageAndDoNotInventItalian()throws Exception {
        JSONArray rows=new JSONArray("[{\"season\":1,\"number\":14,\"title\":\"English title\",\"overview\":\"English overview\",\"translations\":[{\"language\":\"en\",\"overview\":\"Wrong language\"},{\"language\":\"it\",\"country\":\"ch\",\"title\":\"Titolo\",\"overview\":\"Altra variante\"},{\"language\":\"it\",\"country\":\"it\",\"overview\":\"Trama italiana\"}]},{\"season\":1,\"number\":15,\"title\":\"Only English\",\"overview\":\"Only English\"}]");
        List<com.lagradost.cloudstream3.tracking.CatalogEpisodeMetadata> translated=TraktApi.readEpisodeMetadata(rows,1,"it",true);
        assertEquals("Titolo",translated.get(0).getTitle());
        assertEquals("Trama italiana",translated.get(0).getOverview());
        assertNull(translated.get(1).getTitle());assertNull(translated.get(1).getOverview());
        assertEquals("Only English",TraktApi.readEpisodeMetadata(rows,1,"it").get(1).getOverview());
    }
}
