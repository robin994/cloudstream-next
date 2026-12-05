package dev.cloudstream.next.trakt;
import java.util.*;
import org.json.*;
import com.lagradost.cloudstream3.tracking.*;

/** In-memory Trakt transport: no external account is read or modified. */
public class PlaybackSmoke {
    static void check(boolean value,String what){if(!value)throw new AssertionError(what);}
    public static void main(String[] args)throws Exception {
        final JSONArray[] records={new JSONArray()};final List<String> calls=new ArrayList<>();
        JSONObject movie=new JSONObject("{\"title\":\"Fixture movie\",\"year\":2025,\"ids\":{\"trakt\":123},\"runtime\":100,\"images\":{\"poster\":[\"cdn.example.test/poster.webp\"],\"fanart\":[\"cdn.example.test/fanart.webp\"]}}");
        JSONObject show=new JSONObject("{\"title\":\"Fixture series\",\"year\":2025,\"ids\":{\"trakt\":456}}");
        JSONObject episode=new JSONObject("{\"season\":2,\"number\":3,\"runtime\":45,\"ids\":{\"trakt\":789},\"images\":{\"screenshot\":[\"cdn.example.test/episode.webp\"]}}");
        TraktApi.Transport mock=(auth,path,client,token,data)->{
            calls.add(path);
            if(path.startsWith("/sync/playback?"))return new TraktApi.Reply(200,records[0].toString(),0,1);
            if(path.equals("/shows/456/seasons?extended=full,episodes"))return new TraktApi.Reply(200,"[{\"number\":2,\"episodes\":[{\"number\":3}]}]",0);
            if(path.equals("/shows/456/seasons/2/episodes/3"))return new TraktApi.Reply(200,episode.toString(),0);
            if(path.equals("/scrobble/pause")){
                boolean isMovie=data.has("movie");JSONObject row=new JSONObject().put("id",42).put("type",isMovie?"movie":"episode").put("paused_at","2026-12-04T15:00:00.000Z").put("progress",data.getDouble("progress"));
                if(isMovie){check(data.getJSONObject("movie").getJSONObject("ids").getLong("trakt")==123,"movie id");row.put("movie",movie);}
                else {check(data.getJSONObject("episode").getJSONObject("ids").getLong("trakt")==789,"episode id");row.put("show",show).put("episode",episode);}
                records[0]=new JSONArray().put(row);return new TraktApi.Reply(201,"{\"action\":\"pause\"}",0);
            }
            if(path.equals("/scrobble/stop")){records[0]=new JSONArray();return new TraktApi.Reply(201,"{\"action\":\"scrobble\"}",0);}
            throw new AssertionError("Unexpected endpoint "+path);
        };
        TraktApi.DeleteTransport delete=(path,client,token)->{check(path.equals("/sync/playback/42"),"delete id");records[0]=new JSONArray();return new TraktApi.Reply(204,"",0);};
        TraktApi tv1=new TraktApi(mock,delete),tv2=new TraktApi(mock,delete);
        TrackingTitle title=new TrackingTitle("Fixture movie",TrackingKind.MOVIE,2025,Collections.singletonMap("trakt","123"),null);
        PlaybackCheckpoint point=new PlaybackCheckpoint(title,null,null,42.3,1L,6000000L,null,null);
        check(tv1.savePlayback("fixture","tv1",point),"TV1 checkpoint");
        PlaybackCheckpoint resumed=tv2.playback("fixture","tv2",250).get(0);
        check(Math.abs(resumed.getPercent()-42.3)<.001,"TV2 percentage");check(resumed.getSeason()==null&&resumed.getEpisode()==null,"movie coordinates");check(resumed.getDurationMs()==6000000L,"runtime");check(resumed.getRemoteId().equals("42"),"remote id");
        check(tv2.savePlayback("fixture","tv2",new PlaybackCheckpoint(title,null,null,91,2L,6000000L,null,null)),"completion");check(tv1.playback("fixture","tv1",250).isEmpty(),"completed playback cleared");
        TrackingTitle series=new TrackingTitle("Fixture series",TrackingKind.SHOW,2025,Collections.singletonMap("trakt","456"),null);
        check(tv2.savePlayback("fixture","tv2",new PlaybackCheckpoint(series,2,3,26.5,3L,2700000L,null,null)),"episode sync");
        resumed=tv1.playback("fixture","tv1",250).get(0);check(resumed.getSeason()==2&&resumed.getEpisode()==3&&resumed.getPercent()==26.5,"episode coordinate");check(resumed.getBackdropUrl().endsWith("episode.webp"),"episode image");
        check(tv1.removePlayback("fixture","tv1",resumed.getRemoteId()),"remove");check(tv2.playback("fixture","tv2",250).isEmpty(),"removal sync");
        check(tv1.playbackPayload("fixture","tv1",new PlaybackCheckpoint(series,null,3,50,4L,2700000L,null,null))==null,"ambiguous episode rejected");
        System.out.println("PASS: two-device simulated Trakt movie/episode pause, resume, completion, removal, identity and artwork");
    }
}
