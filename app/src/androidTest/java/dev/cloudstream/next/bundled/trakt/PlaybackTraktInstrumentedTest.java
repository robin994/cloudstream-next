package dev.cloudstream.next.bundled.trakt;

import androidx.test.ext.junit.runners.AndroidJUnit4;
import com.lagradost.cloudstream3.tracking.PlaybackCheckpoint;
import com.lagradost.cloudstream3.tracking.TrackingKind;
import com.lagradost.cloudstream3.tracking.TrackingTitle;
import java.util.Collections;
import java.util.ArrayList;
import java.util.List;
import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;
import org.junit.runner.RunWith;
import static org.junit.Assert.*;

@RunWith(AndroidJUnit4.class)
public class PlaybackTraktInstrumentedTest {
    private static final TrackingTitle SHOW = new TrackingTitle("Fixture", TrackingKind.ANIME, 2000, Collections.singletonMap("trakt","123"),null);
    private static final String SEASONS = "[{\"number\":1,\"episodes\":[{\"number\":1,\"number_abs\":1,\"title\":\"Pilot\"}]},{\"number\":2,\"episodes\":[{\"number\":1,\"number_abs\":752,\"title\":\"A new island\",\"first_aired\":\"2016-08-07T00:00:00.000Z\"},{\"number\":2,\"number_abs\":753,\"title\":\"The next island\"}]}]";

    @Test public void absoluteEpisodeResolvesToCanonicalSeason() throws Exception {
        JSONArray seasons=new JSONArray(SEASONS);
        assertArrayEquals(new int[]{2,1},TraktApi.unseasonedCoordinates(seasons,752,null,null));
        assertArrayEquals(new int[]{2,2},TraktApi.unseasonedCoordinates(seasons,753,null,null));
        assertArrayEquals(new int[]{2,1},TraktApi.unseasonedCoordinates(seasons,999,"A new island",null));
        assertArrayEquals(new int[]{2,1},TraktApi.unseasonedCoordinates(seasons,999,null,TraktApi.parseTime("2016-08-07T00:00:00.000Z")));
        assertNull(TraktApi.unseasonedCoordinates(seasons,752,"The next island",null));
        assertNull(TraktApi.unseasonedCoordinates(seasons,999,null,null));
        assertNull(TraktApi.unseasonedCoordinates(new JSONArray("[{\"number\":1,\"episodes\":[{\"number\":1}]},{\"number\":2,\"episodes\":[{\"number\":1}]}]"),2,null,null));
        assertArrayEquals(new int[]{1,2},TraktApi.unseasonedCoordinates(new JSONArray("[{\"number\":1,\"episodes\":[{\"number\":1},{\"number\":2}]}]"),2,null,null));
    }

    @Test public void completionAndZeroCheckpointRoundTripAcrossDevices() throws Exception {
        final JSONArray[] remote={new JSONArray()};
        final List<Double> pauses=new ArrayList<>();
        final int[] completed={0};
        JSONObject show=new JSONObject("{\"title\":\"Fixture\",\"year\":2000,\"ids\":{\"trakt\":123}}");
        TraktApi.Transport mock=(auth,path,client,token,data)->{
            if(path.equals("/shows/123/seasons?extended=full,episodes"))return new TraktApi.Reply(200,SEASONS,0);
            if(path.equals("/shows/123/seasons/2/episodes/1"))return new TraktApi.Reply(200,"{\"season\":2,\"number\":1,\"ids\":{\"trakt\":752}}",0);
            if(path.equals("/shows/123/seasons/2/episodes/2"))return new TraktApi.Reply(200,"{\"season\":2,\"number\":2,\"ids\":{\"trakt\":753}}",0);
            if(path.equals("/scrobble/stop")){
                assertEquals(752L,data.getJSONObject("episode").getJSONObject("ids").getLong("trakt"));
                assertEquals(99.5,data.getDouble("progress"),0.001);completed[0]++;remote[0]=new JSONArray();
                return new TraktApi.Reply(201,"{\"action\":\"scrobble\"}",0);
            }
            if(path.equals("/scrobble/pause")){
                assertEquals(1,completed[0]);assertEquals(753L,data.getJSONObject("episode").getJSONObject("ids").getLong("trakt"));
                double progress=data.getDouble("progress");pauses.add(progress);
                if(progress==0.0)return new TraktApi.Reply(422,"{}",0);
                remote[0]=new JSONArray().put(new JSONObject().put("id",42).put("type","episode").put("paused_at","2026-12-05T12:00:00.000Z").put("progress",progress).put("show",show).put("episode",new JSONObject("{\"season\":2,\"number\":2}")));
                return new TraktApi.Reply(201,"{\"action\":\"pause\"}",0);
            }
            if(path.startsWith("/sync/playback?"))return new TraktApi.Reply(200,remote[0].toString(),0,1);
            throw new AssertionError(path);
        };
        TraktApi tv=new TraktApi(mock),emulator=new TraktApi(mock);
        PlaybackCheckpoint finished=new PlaybackCheckpoint(SHOW,null,752,99.5,1L,null,null,null);
        PlaybackCheckpoint next=new PlaybackCheckpoint(SHOW,null,753,0.0,2L,null,null,null);
        assertTrue(tv.savePlayback("fixture","tv",finished));
        assertTrue(tv.savePlayback("fixture","tv",next));
        assertEquals(java.util.Arrays.asList(0.0,1.0),pauses);
        PlaybackCheckpoint resumed=emulator.playback("fixture","emulator",250).get(0);
        assertEquals(Integer.valueOf(2),resumed.getSeason());assertEquals(Integer.valueOf(2),resumed.getEpisode());
        assertEquals(0.0,resumed.getPercent(),0.0);
    }

    @Test public void zeroAndSmallProgressCanBeReadDirectly() throws Exception {
        JSONObject row=new JSONObject("{\"id\":42,\"type\":\"movie\",\"progress\":0,\"paused_at\":\"2026-12-05T12:00:00.000Z\",\"movie\":{\"title\":\"Fixture\",\"ids\":{\"trakt\":123}}}");
        assertEquals(0.0,TraktApi.readPlayback(new JSONArray().put(row),10).get(0).getPercent(),0.0);
        row.put("progress",0.43);assertEquals(0.0,TraktApi.readPlayback(new JSONArray().put(row),10).get(0).getPercent(),0.0);
        row.put("progress",1.25);assertEquals(1.25,TraktApi.readPlayback(new JSONArray().put(row),10).get(0).getPercent(),0.0);
    }
}
