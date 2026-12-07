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
}
