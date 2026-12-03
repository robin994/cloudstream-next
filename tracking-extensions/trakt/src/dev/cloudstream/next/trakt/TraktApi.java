package dev.cloudstream.next.trakt;

import com.lagradost.cloudstream3.tracking.CatalogEntry;
import com.lagradost.cloudstream3.tracking.CatalogInfo;
import com.lagradost.cloudstream3.TrailerData;
import java.util.Collections;
import java.net.URLEncoder;
import com.lagradost.cloudstream3.tracking.CatalogEpisode;
import com.lagradost.cloudstream3.tracking.CatalogSection;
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
import java.util.Calendar;
import java.util.Comparator;
import java.util.LinkedHashMap;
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
    private volatile long retryUntil;
    private Reply api(String path, String clientId, String token, JSONObject data) throws Exception {
        if (System.currentTimeMillis() < retryUntil) throw new IllegalStateException("Trakt rate limited");
        Reply reply = transport.call(false, path, clientId, token, data);
        if (reply.code == 429) retryUntil = System.currentTimeMillis() + 1000L * Math.max(60, Math.min(86400, reply.retryAfter));
        return reply.success();
    }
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
    /** Catalog metadata only. Public and user-specific endpoints follow the documented API. */
    List<CatalogEntry> catalog(String client, String token, CatalogSection section, int limit) throws Exception {
        final int n = Math.max(1, Math.min(30, limit));
        final String query = "?limit=" + n + "&extended=full";
        if (section == CatalogSection.UPCOMING) return calendar(client, token, n);
        if (section == CatalogSection.WATCHLIST) {
            List<CatalogEntry> entries = new ArrayList<>();
            JSONArray rows = api("/sync/watchlist" + query, client, token, null).array();
            for (int i = 0; i < rows.length(); i++) {
                JSONObject row = rows.optJSONObject(i);
                if (row == null) continue;
                JSONObject movie = row.optJSONObject("movie"), show = row.optJSONObject("show");
                CatalogEntry entry = movie != null ? entry(movie, TrackingKind.MOVIE, null, null) : entry(show, TrackingKind.SHOW, null, null);
                if (entry != null) entries.add(entry);
            }
            return unique(entries, n);
        }
        String movies, shows;
        switch (section) {
            case TRENDING: movies = "/movies/trending"; shows = "/shows/trending"; break;
            case POPULAR: movies = "/movies/popular"; shows = "/shows/popular"; break;
            case ANTICIPATED: movies = "/movies/anticipated"; shows = "/shows/anticipated"; break;
            case RECOMMENDED: movies = "/recommendations/movies"; shows = "/recommendations/shows"; break;
            default: throw new IllegalArgumentException("Unknown catalog section");
        }
        JSONArray m = api(movies + query, client, token, null).array();
        JSONArray s = api(shows + query, client, token, null).array();
        List<Ranked> ranked = new ArrayList<>();
        for (int i = 0; i < Math.max(m.length(), s.length()); i++) {
            if (i < m.length()) addRanked(ranked, m.optJSONObject(i), TrackingKind.MOVIE);
            if (i < s.length()) addRanked(ranked, s.optJSONObject(i), TrackingKind.SHOW);
        }
        // Trending endpoints share the current watcher count; other lists retain provider order.
        if (section == CatalogSection.TRENDING) ranked.sort((a,b) -> Long.compare(b.watchers,a.watchers));
        List<CatalogEntry> entries = new ArrayList<>();
        for (Ranked r : ranked) entries.add(r.entry);
        return unique(entries, n);
    }
    List<CatalogEntry> search(String client, String token, String query, int limit) throws Exception {
        final int n = Math.max(1, Math.min(40, limit));
        if (query == null || query.trim().isEmpty()) return new ArrayList<>();
        // Escape the documented query syntax; the user's title is literal text, not a query expression.
        String literal = query.replaceAll("([+\\-!(){}\\[\\]^\"~*?:/\\\\&|])", "\\\\$1");
        JSONArray rows = api("/search/movie,show?query="+URLEncoder.encode(literal, "UTF-8")+"&limit="+n+"&extended=full",client,token,null).array();
        List<CatalogEntry> entries = new ArrayList<>();
        for (int i=0;i<rows.length();i++) {
            JSONObject row=rows.optJSONObject(i); if(row==null) continue;
            String type=row.optString("type");
            CatalogEntry item = "movie".equals(type) ? entry(row.optJSONObject("movie"),TrackingKind.MOVIE,null,null)
                : "show".equals(type) ? entry(row.optJSONObject("show"),TrackingKind.SHOW,null,null) : null;
            if(item!=null) entries.add(item);
        }
        return unique(entries,n);
    }
    private static String text(JSONObject obj,String key) {
        if(obj==null || obj.isNull(key)) return null;
        String value=obj.optString(key,"").trim(); return value.isEmpty()?null:value;
    }
    CatalogInfo details(String client,String token,TrackingTitle target,String language)throws Exception {
        String id=target.getIds().get("trakt");
        if(id==null || !id.matches("[0-9]+"))return null;
        String path=(target.getKind()==TrackingKind.MOVIE?"/movies/":"/shows/")+id;
        JSONObject media=api(path+"?extended=full",client,token,null).object();
        Long date=target.getKind()==TrackingKind.MOVIE?releaseDay(media.optString("released","")):null;
        if(target.getKind()!=TrackingKind.MOVIE){long aired=parseTime(media.optString("first_aired",""));if(aired>0)date=aired;}
        CatalogEntry item=entry(media,target.getKind(),date,null);
        if(item==null || !id.equals(item.getMedia().getIds().get("trakt")))return null;
        List<String> aliases=new ArrayList<>();
        aliases.add(target.getTitle()); aliases.add(item.getMedia().getTitle());
        String original=text(media,"original_title"); if(original!=null)aliases.add(original);
        String translated=null, description=null;
        if(language!=null && language.matches("[a-z]{2}") && !"en".equals(language)) {
            try {
                JSONArray translations=api(path+"/translations/"+language,client,token,null).array();
                for(int i=0;i<translations.length();i++) {
                    JSONObject t=translations.optJSONObject(i);String name=text(t,"title");
                    if(name!=null){aliases.add(name);if(translated==null)translated=name;}
                    if(description==null)description=text(t,"overview");
                }
            } catch(Exception ignored) { /* Optional metadata; preserve the summary. */ }
        }
        List<String> genres=new ArrayList<>(); JSONArray raw=media.optJSONArray("genres");
        if(raw!=null)for(int i=0;i<raw.length();i++) {String genre=raw.optString(i,"");if(!genre.isEmpty())genres.add(genre);}
        int runtime=media.optInt("runtime",0); double rating=media.optDouble("rating",0);
        return new CatalogInfo(item,aliases,translated,description,genres,runtime>0?runtime:null,text(media,"certification"),rating>0&&rating<=10?rating:null,image(media,"clearlogo"),text(media,"tagline"));
    }
    private static TrailerData trailerReference(String url) {
        if(url==null||!url.startsWith("https://"))return null;
        try {
            String file=new URL(url).getPath().toLowerCase(Locale.ROOT);
            boolean raw=file.endsWith(".mp4")||file.endsWith(".m3u8")||file.endsWith(".mpd")||file.endsWith(".webm");
            return new TrailerData(url,null,raw,Collections.emptyMap());
        } catch(Exception ignored) {return null;}
    }
    static List<TrailerData> trailerReferences(JSONArray videos,String language,String summaryTrailer) {
        List<JSONObject> eligible=new ArrayList<>();
        for(int i=0;i<videos.length();i++) {
            JSONObject v=videos.optJSONObject(i);
            if(v==null||!"trailer".equalsIgnoreCase(v.optString("type")))continue;
            if(trailerReference(text(v,"url"))!=null)eligible.add(v);
        }
        // Prefer an official localized trailer, then an official international one.
        eligible.sort(Comparator.comparingInt((JSONObject v)->v.optBoolean("official")?0:1)
            .thenComparingInt(v->language.equalsIgnoreCase(v.optString("language"))?0:"en".equalsIgnoreCase(v.optString("language"))?1:2));
        LinkedHashMap<String,TrailerData> refs=new LinkedHashMap<>();
        for(JSONObject v:eligible) {
            TrailerData ref=trailerReference(text(v,"url"));
            if(ref!=null)refs.putIfAbsent(ref.getExtractorUrl(),ref);
            if(refs.size()>=4)break;
        }
        TrailerData summary=trailerReference(summaryTrailer);
        if(summary!=null)refs.putIfAbsent(summary.getExtractorUrl(),summary);
        return new ArrayList<>(refs.values());
    }
    List<TrailerData> trailers(String client,String token,TrackingTitle target)throws Exception {
        String id=target.getIds().get("trakt");
        if(id==null||!id.matches("[0-9]+"))return new ArrayList<>();
        String path=(target.getKind()==TrackingKind.MOVIE?"/movies/":"/shows/")+id;
        JSONArray videos;
        try { videos=api(path+"/videos",client,token,null).array(); }
        catch(Exception unavailable) { videos=new JSONArray(); }
        List<TrailerData> result=trailerReferences(videos,Locale.getDefault().getLanguage(),null);
        if(!result.isEmpty())return result;
        JSONObject summary=api(path+"?extended=full",client,token,null).object();
        return trailerReferences(videos,Locale.getDefault().getLanguage(),text(summary,"trailer"));
    }
    List<CatalogEpisode> episodes(String client,String token,TrackingTitle title)throws Exception {
        String id=title.getIds().get("trakt");
        if(id==null || !id.matches("[0-9]+"))return new ArrayList<>();
        JSONArray seasons=api("/shows/"+id+"/seasons?extended=episodes",client,token,null).array();
        List<CatalogEpisode> result=new ArrayList<>();
        for(int i=0;i<seasons.length();i++) {
            JSONObject row=seasons.optJSONObject(i);if(row==null)continue;
            int season=row.optInt("number",-1);if(season<0)continue;
            JSONArray episodes=row.optJSONArray("episodes");if(episodes==null)continue;
            for(int j=0;j<episodes.length()&&result.size()<3000;j++) {
                JSONObject ep=episodes.optJSONObject(j);if(ep==null)continue;
                int number=ep.optInt("number",0);if(number<1)continue;
                String name=ep.optString("title", "");
                result.add(new CatalogEpisode(season,number,name.isEmpty()||name.equals("null")?null:name));
            }
        }
        return result;
    }
    private static final class Ranked {
        final CatalogEntry entry; final long watchers;
        Ranked(CatalogEntry entry,long watchers){this.entry=entry;this.watchers=watchers;}
    }
    private static void addRanked(List<Ranked> result, JSONObject row, TrackingKind kind) {
        if (row == null) return;
        JSONObject media = row.optJSONObject(kind == TrackingKind.MOVIE ? "movie" : "show");
        CatalogEntry entry = entry(media != null ? media : row, kind, null, null);
        if (entry != null) result.add(new Ranked(entry, row.optLong("watchers",0)));
    }
    private static String image(JSONObject media,String key) {
        JSONObject images = media.optJSONObject("images");
        if (images == null) return null;
        JSONArray urls = images.optJSONArray(key);
        String value = urls == null ? images.optString(key,"") : urls.optString(0,"");
        if (value.isEmpty() || value.equals("null")) return null;
        if (value.startsWith("//")) value="https:"+value;
        else if (!value.contains("://")) value="https://"+value;
        try { URL url=new URL(value); return "https".equals(url.getProtocol()) && !url.getHost().isEmpty() ? value : null; }
        catch (Exception ignored) { return null; }
    }
    private static CatalogEntry entry(JSONObject media, TrackingKind kind, Long release, String releaseLabel) {
        TrackingTitle base = title(media, kind);
        if (base == null) return null;
        JSONArray genres = media.optJSONArray("genres");
        if (kind == TrackingKind.SHOW && genres != null) for (int i=0;i<genres.length();i++) {
            if ("anime".equalsIgnoreCase(genres.optString(i))) kind=TrackingKind.ANIME;
        }
        TrackingTitle title = new TrackingTitle(base.getTitle(), kind, base.getYear(), base.getIds(), image(media,"poster"));
        String overview = media.optString("overview", "");
        String backdrop = image(media,"fanart");
        if (backdrop == null) backdrop = image(media,"banner");
        if(release==null) {
            if(kind==TrackingKind.MOVIE)release=releaseDay(media.optString("released",""));
            else {long aired=parseTime(media.optString("first_aired",""));if(aired>0)release=aired;}
        }
        return new CatalogEntry(title, backdrop, overview.isEmpty() || overview.equals("null") ? null : overview, release, releaseLabel);
    }
    private static List<CatalogEntry> unique(List<CatalogEntry> rows,int limit) {
        Map<String,CatalogEntry> result=new LinkedHashMap<>();
        for (CatalogEntry entry:rows) {
            TrackingTitle title=entry.getMedia();
            String id=title.getIds().get("trakt");
            String key=title.getKind()+":"+(id!=null?id:title.getTitle()+":"+title.getYear());
            if (!result.containsKey(key)) result.put(key,entry);
            if (result.size()>=limit) break;
        }
        return new ArrayList<>(result.values());
    }
    private List<CatalogEntry> calendar(String client,String token,int limit) throws Exception {
        String date = new SimpleDateFormat("yyyy-MM-dd",Locale.US).format(new Date());
        String query = "/" + date + "/14?extended=full";
        JSONArray movies=api("/calendars/all/movies"+query,client,token,null).array();
        JSONArray shows=api("/calendars/all/shows"+query,client,token,null).array();
        long now=System.currentTimeMillis();
        List<CatalogEntry> rows=new ArrayList<>();
        for(int i=0;i<movies.length();i++) {
            JSONObject row=movies.optJSONObject(i); if(row==null) continue;
            String released=row.optString("released", "");
            Long at=releaseDay(released);
            CatalogEntry item=entry(row.optJSONObject("movie"),TrackingKind.MOVIE,at,released.isEmpty()?null:released);
            if(item!=null && at!=null && at>=now-86400000L) rows.add(item);
        }
        for(int i=0;i<shows.length();i++) {
            JSONObject row=shows.optJSONObject(i); if(row==null)continue;
            long at=parseTime(row.optString("first_aired",""));
            if(at<=now)continue;
            String label=new SimpleDateFormat("yyyy-MM-dd",Locale.US).format(new Date(at));
            JSONObject ep=row.optJSONObject("episode");
            if(ep!=null && ep.has("season") && ep.has("number")) label += String.format(Locale.US," · S%02d E%02d",ep.optInt("season"),ep.optInt("number"));
            CatalogEntry item=entry(row.optJSONObject("show"),TrackingKind.SHOW,at,label);
            if(item!=null)rows.add(item);
        }
        rows.sort(Comparator.comparingLong(item -> item.getReleaseAtMs()==null ? Long.MAX_VALUE : item.getReleaseAtMs()));
        return unique(rows,limit);
    }
    private static Long releaseDay(String date) {
        try {
            SimpleDateFormat f=new SimpleDateFormat("yyyy-MM-dd",Locale.US); f.setLenient(false);
            Date parsed=f.parse(date); if(parsed==null)return null;
            Calendar c=Calendar.getInstance(); c.setTime(parsed); c.set(Calendar.HOUR_OF_DAY,9);
            return c.getTimeInMillis();
        } catch(Exception ignored) { return null; }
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
    static JSONObject ratingPayload(TrackingTitle media, Boolean liked) throws Exception {
        JSONObject ids = new JSONObject();
        for (String key : new String[]{"trakt","imdb","tmdb","tvdb"}) {
            String value=media.getIds().get(key); if(value==null) continue;
            if("imdb".equals(key)){if(value.matches("tt[0-9]+"))ids.put(key,value);}
            else if(value.matches("[0-9]+")){long n=Long.parseLong(value);if(n>0)ids.put(key,n);}
        }
        if(ids.length()==0)return null;
        JSONObject item=new JSONObject().put("ids",ids);
        if(liked!=null)item.put("rating",liked?10:1);
        return new JSONObject().put(media.getKind()==TrackingKind.MOVIE?"movies":"shows",new JSONArray().put(item));
    }
    boolean rate(String client,String token,TrackingTitle media,Boolean liked)throws Exception {
        JSONObject payload=ratingPayload(media,liked); if(payload==null)return false;
        String kind=media.getKind()==TrackingKind.MOVIE?"movies":"shows";
        JSONObject result=api(liked==null?"/sync/ratings/remove":"/sync/ratings",client,token,payload).object();
        JSONObject missing=result.optJSONObject("not_found");
        if(missing!=null && missing.optJSONArray(kind)!=null && missing.optJSONArray(kind).length()>0)return false;
        JSONObject added=result.optJSONObject(liked==null?"deleted":"added"), existing=result.optJSONObject("existing"), updated=result.optJSONObject("updated");
        return (added!=null&&added.optInt(kind)>0)||(existing!=null&&existing.optInt(kind)>0)||(updated!=null&&updated.optInt(kind)>0);
    }
    boolean record(String client,String token,TrackingEvent event)throws Exception {
        JSONObject payload=watchPayload(event); if(payload==null)return false;
        JSONObject result=api("/sync/history",client,token,payload).object();
        JSONObject added=result.optJSONObject("added");
        return added!=null && (added.optInt("movies")>0 || added.optInt("episodes")>0);
    }
}
