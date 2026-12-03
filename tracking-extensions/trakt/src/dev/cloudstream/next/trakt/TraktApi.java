package dev.cloudstream.next.trakt;

import com.lagradost.cloudstream3.tracking.TrackingEvent;
import com.lagradost.cloudstream3.tracking.TrackingKind;
import com.lagradost.cloudstream3.tracking.TrackingTitle;
import org.json.JSONArray;
import org.json.JSONObject;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TimeZone;

/** Trakt-specific HTTP and JSON implementation. All other app code sees neutral tracking DTOs. */
final class TraktApi {
    static final String API = "https://api.trakt.tv";
    static final String AUTH = "https://auth.trakt.tv";
    static final class Reply {
        final int code;
        final String body;
        final long retryAfter;
        Reply(int code, String body, long retryAfter) { this.code = code; this.body = body; this.retryAfter = retryAfter; }
        JSONObject object() throws Exception { return new JSONObject(body); }
        JSONArray array() throws Exception { return new JSONArray(body); }
        Reply success() { if (code < 200 || code >= 300) throw new IllegalStateException("Trakt HTTP " + code); return this; }
    }
    interface Transport { Reply call(boolean auth, String path, String clientId, String token, JSONObject data) throws Exception; }
    private final Transport transport;
    TraktApi() { this(TraktApi::http); }
    TraktApi(Transport transport) { this.transport = transport; }
    Reply auth(String path, String clientId, JSONObject data) throws Exception { return transport.call(true, path, clientId, null, data); }
    private Reply api(String path, String clientId, String token, JSONObject data) throws Exception { return transport.call(false, path, clientId, token, data).success(); }
    private static Reply http(boolean auth, String path, String clientId, String token, JSONObject data) throws Exception {
        if (!path.startsWith("/") || path.startsWith("//")) throw new IllegalArgumentException("Invalid API path");
        HttpURLConnection conn = (HttpURLConnection)new URL((auth ? AUTH : API) + path).openConnection();
        try {
            conn.setInstanceFollowRedirects(false);
            conn.setConnectTimeout(12000); conn.setReadTimeout(18000);
            conn.setRequestProperty("Accept", "application/json");
            conn.setRequestProperty("Content-Type", "application/json");
            conn.setRequestProperty("trakt-api-version", "2");
            conn.setRequestProperty("trakt-api-key", clientId);
            conn.setRequestProperty("User-Agent", "CloudStream-Next-Tracking/1.0");
            if (token != null) conn.setRequestProperty("Authorization", "Bearer " + token);
            if (data != null) {
                conn.setRequestMethod("POST"); conn.setDoOutput(true);
                byte[] bytes = data.toString().getBytes(StandardCharsets.UTF_8);
                conn.setFixedLengthStreamingMode(bytes.length);
                try (java.io.OutputStream out = conn.getOutputStream()) { out.write(bytes); }
            }
            int code = conn.getResponseCode(); long retry = 0;
            try { retry = Long.parseLong(conn.getHeaderField("Retry-After")); } catch (Exception ignored) {}
            InputStream raw = code >= 400 ? conn.getErrorStream() : conn.getInputStream();
            ByteArrayOutputStream result = new ByteArrayOutputStream();
            if (raw != null) try (InputStream in = raw) {
                byte[] buf = new byte[8192]; int n;
                while ((n = in.read(buf)) != -1) { if (result.size() + n > 4_000_000) throw new IllegalStateException("Response too large"); result.write(buf, 0, n); }
            }
            return new Reply(code, new String(result.toByteArray(), StandardCharsets.UTF_8), retry);
        } finally { conn.disconnect(); }
    }
    private static TrackingTitle title(JSONObject data, TrackingKind kind) {
        if (data == null) return null;
        String title = data.optString("title", "");
        if (title.isEmpty()) return null;
        Map<String,String> ids = new HashMap<>();
        JSONObject raw = data.optJSONObject("ids");
        if (raw != null) for (String id : new String[]{"trakt", "imdb", "tmdb", "tvdb"}) {
            if (!raw.isNull(id)) ids.put(id, raw.optString(id));
        }
        int year = data.optInt("year", 0);
        return new TrackingTitle(title, kind, year > 0 ? year : null, ids, null);
    }
    List<TrackingTitle> recommendations(String client, String token, int limit) throws Exception {
        int n = Math.max(1, Math.min(50, limit));
        JSONArray movies = api("/recommendations/movies?limit="+n, client, token, null).array();
        JSONArray shows = api("/recommendations/shows?limit="+n, client, token, null).array();
        List<TrackingTitle> result = new ArrayList<>();
        for (int i=0; i<Math.max(movies.length(),shows.length()) && result.size()<n; i++) {
            if (i<movies.length()) { TrackingTitle t=title(movies.optJSONObject(i), TrackingKind.MOVIE); if(t!=null)result.add(t); }
            if (result.size()<n && i<shows.length()) { TrackingTitle t=title(shows.optJSONObject(i), TrackingKind.SHOW); if(t!=null)result.add(t); }
        }
        return result;
    }
    List<TrackingEvent> history(String client, String token, int limit) throws Exception {
        JSONArray list = api("/sync/history?limit="+Math.max(1,Math.min(50,limit)),client,token,null).array();
        List<TrackingEvent> result=new ArrayList<>();
        for(int i=0;i<list.length();i++) {
            JSONObject row=list.optJSONObject(i); if(row==null)continue;
            boolean movie="movie".equals(row.optString("type"));
            TrackingTitle media=title(row.optJSONObject(movie?"movie":"show"),movie?TrackingKind.MOVIE:TrackingKind.SHOW);
            if(media==null)continue;
            JSONObject ep=row.optJSONObject("episode");
            long time=parseTime(row.optString("watched_at")); if(time<=0)continue;
            result.add(new TrackingEvent(row.optString("id"),media,ep==null?null:ep.optInt("season"),ep==null?null:ep.optInt("number"),time));
        }
        return result;
    }
    private static SimpleDateFormat dateFormat(String pattern){ SimpleDateFormat f=new SimpleDateFormat(pattern,Locale.US);f.setTimeZone(TimeZone.getTimeZone("UTC"));f.setLenient(false);return f; }
    static long parseTime(String value){ for(String p:new String[]{"yyyy-MM-dd'T'HH:mm:ss.SSS'Z'","yyyy-MM-dd'T'HH:mm:ss'Z'"})try{return dateFormat(p).parse(value).getTime();}catch(Exception ignored){}return 0; }
    static JSONObject watchPayload(TrackingEvent event) throws Exception {
        JSONObject ids=new JSONObject();
        for(String key:new String[]{"trakt","imdb","tmdb","tvdb"}) {
            String value=event.getMedia().getIds().get(key);
            if(value==null)continue;
            if(key.equals("imdb")){if(value.matches("tt[0-9]+"))ids.put(key,value);}
            else if(value.matches("[0-9]+")){long n=Long.parseLong(value);if(n>0)ids.put(key,n);}
        }
        if(ids.length()==0)return null;
        String watched=dateFormat("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'").format(new Date(event.getWatchedAtMs()));
        JSONObject media=new JSONObject().put("ids",ids);
        if(event.getMedia().getKind()==TrackingKind.MOVIE) {
            media.put("watched_at",watched);return new JSONObject().put("movies",new JSONArray().put(media));
        }
        Integer season=event.getSeason(), episode=event.getEpisode();
        if(season==null||episode==null||season<0||episode<1)return null;
        media.put("seasons",new JSONArray().put(new JSONObject().put("number",season).put("episodes",new JSONArray().put(new JSONObject().put("number",episode).put("watched_at",watched)))));
        return new JSONObject().put("shows",new JSONArray().put(media));
    }
    boolean record(String client,String token,TrackingEvent event)throws Exception {
        JSONObject payload=watchPayload(event); if(payload==null)return false;
        JSONObject result=api("/sync/history",client,token,payload).object();
        JSONObject added=result.optJSONObject("added");
        return added!=null && (added.optInt("movies")>0 || added.optInt("episodes")>0);
    }
}
