package dev.cloudstream.next.trakt;

import com.lagradost.cloudstream3.tracking.CatalogEntry;
import com.lagradost.cloudstream3.tracking.CatalogTranslation;
import com.lagradost.cloudstream3.tracking.CatalogRelatedSections;
import com.lagradost.cloudstream3.tracking.CatalogInfo;
import com.lagradost.cloudstream3.tracking.CatalogLibrarySnapshot;
import com.lagradost.cloudstream3.TrailerData;
import java.util.Collections;
import java.net.URLEncoder;
import com.lagradost.cloudstream3.tracking.CatalogEpisode;
import com.lagradost.cloudstream3.tracking.CatalogEpisodeMetadata;
import com.lagradost.cloudstream3.tracking.CatalogSection;
import com.lagradost.cloudstream3.tracking.TrackingEvent;
import com.lagradost.cloudstream3.tracking.PlaybackCheckpoint;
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
import java.util.Set;
import java.util.HashSet;
import java.util.LinkedHashSet;

/** Trakt-specific HTTP and JSON implementation. All other app code sees neutral tracking DTOs. */
final class TraktApi {
    static final String API = "https://api.trakt.tv";
    static final String AUTH = "https://auth.trakt.tv";
    static final class HttpError extends IllegalStateException {
        final int status;
        HttpError(int status){super("Trakt HTTP "+status);this.status=status;}
    }
    static final class Reply {
        final int code;
        final String body;
        final long retryAfter;
        final int pages;
        Reply(int code, String body, long retryAfter) { this(code,body,retryAfter,-1); }
        Reply(int code, String body, long retryAfter, int pages) { this.code = code; this.body = body; this.retryAfter = retryAfter; this.pages=pages; }
        JSONObject object() throws Exception { return new JSONObject(body); }
        JSONArray array() throws Exception { return new JSONArray(body); }
        Reply success() { if (code < 200 || code >= 300) throw new HttpError(code); return this; }
    }
    interface Transport { Reply call(boolean auth, String path, String clientId, String token, JSONObject data) throws Exception; }
    interface DeleteTransport { Reply call(String path,String clientId,String token)throws Exception; }
    interface FranchiseLookup { List<TrackingTitle> find(TrackingTitle target) throws Exception; }
    private final Transport transport;
    private final DeleteTransport deleteTransport;
    private final FranchiseLookup franchiseLookup;
    TraktApi() { this(TraktApi::http,(path,client,token)->http(false,path,client,token,null,"DELETE"),WikidataFranchises::find); }
    TraktApi(Transport transport) { this(transport,(path,client,token)->{throw new IllegalStateException("No test delete transport");}); }
    TraktApi(Transport transport,DeleteTransport deleteTransport) { this(transport,deleteTransport,null); }
    TraktApi(Transport transport,DeleteTransport deleteTransport,FranchiseLookup franchiseLookup) {
        this.transport=transport;this.deleteTransport=deleteTransport;this.franchiseLookup=franchiseLookup;
    }
    Reply auth(String path, String clientId, JSONObject data) throws Exception { return transport.call(true, path, clientId, null, data); }
    private volatile long retryUntil;
    private Reply api(String path, String clientId, String token, JSONObject data) throws Exception {
        if (System.currentTimeMillis() < retryUntil) throw new IllegalStateException("Trakt rate limited");
        Reply reply = transport.call(false, path, clientId, token, data);
        if (reply.code == 429) retryUntil = System.currentTimeMillis() + 1000L * Math.max(60, Math.min(86400, reply.retryAfter));
        return reply.success();
    }
    private static Reply http(boolean auth, String path, String clientId, String token, JSONObject data) throws Exception {
        return http(auth,path,clientId,token,data,data==null?"GET":"POST");
    }
    private static Reply http(boolean auth, String path, String clientId, String token, JSONObject data,String method) throws Exception {
        if (!path.startsWith("/") || path.startsWith("//")) throw new IllegalArgumentException("Invalid API path");
        HttpURLConnection conn = (HttpURLConnection)new URL((auth ? AUTH : API) + path).openConnection();
        try {
            conn.setInstanceFollowRedirects(false);
            conn.setRequestMethod(method);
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
            int pages=-1;try{pages=Integer.parseInt(conn.getHeaderField("X-Pagination-Page-Count"));}catch(Exception ignored){}
            return new Reply(code, new String(result.toByteArray(), StandardCharsets.UTF_8), retry,pages);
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
            int maximum=Math.max(1,Math.min(250,limit));
            List<CatalogEntry> entries = new ArrayList<>();
            for(int page=1;page<=10 && entries.size()<maximum;page++) {
                Reply response=api("/sync/watchlist?extended=full&limit=50&page="+page,client,token,null);
                JSONArray rows=response.array();
                for(int i=0;i<rows.length()&&entries.size()<maximum;i++) {
                    JSONObject row=rows.optJSONObject(i);if(row==null)continue;
                    JSONObject movie=row.optJSONObject("movie"),show=row.optJSONObject("show");
                    CatalogEntry item=movie!=null?entry(movie,TrackingKind.MOVIE,null,null):entry(show,TrackingKind.SHOW,null,null);
                    if(item!=null)entries.add(item);
                }
                if(rows.length()==0 || (response.pages>0&&page>=response.pages) || (response.pages<0&&rows.length()<50))break;
            }
            return unique(entries,maximum);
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
        String id=mediaId(client,token,target);
        if(id==null || !id.matches("[0-9]+"))return null;
        String path=(target.getKind()==TrackingKind.MOVIE?"/movies/":"/shows/")+id;
        JSONObject media=api(path+"?extended=full",client,token,null).object();
        Long date=target.getKind()==TrackingKind.MOVIE?releaseDay(media.optString("released","")):null;
        if(target.getKind()!=TrackingKind.MOVIE){long aired=parseTime(media.optString("first_aired",""));if(aired>0)date=aired;}
        CatalogEntry item=entry(media,target.getKind(),date,null);
        if(item==null || !id.equals(item.getMedia().getIds().get("trakt")) || !sameMedia(target,item.getMedia(),false))return null;
        List<String> aliases=new ArrayList<>();
        aliases.add(target.getTitle()); aliases.add(item.getMedia().getTitle());
        String original=text(media,"original_title"); if(original!=null)aliases.add(original);
        String translated=null, description=null, tagline=text(media,"tagline");
        String lang=languageCode(language);
        if(!"en".equals(lang)) {
            try {
                JSONArray translations=api(path+"/translations/"+lang,client,token,null).array();
                translated=localizedField(translations,language,"title");
                description=localizedField(translations,language,"overview");
                tagline=localizedField(translations,language,"tagline");
                if(translated!=null)aliases.add(translated);
            } catch(Exception ignored) { /* Optional metadata; preserve the summary. */ }
        }
        List<String> genres=new ArrayList<>(); JSONArray raw=media.optJSONArray("genres");
        if(raw!=null)for(int i=0;i<raw.length();i++) {String genre=raw.optString(i,"");if(!genre.isEmpty())genres.add(genre);}
        int runtime=media.optInt("runtime",0); double rating=media.optDouble("rating",0);
        return new CatalogInfo(item,aliases,translated,description,genres,runtime>0?runtime:null,text(media,"certification"),rating>0&&rating<=10?rating:null,image(media,"clearlogo"),tagline);
    }
    CatalogTranslation translation(String client,String token,TrackingTitle target,String language)throws Exception {
        String id=mediaId(client,token,target);
        if(id==null||!id.matches("[0-9]+"))return null;
        String lang=languageCode(language);
        String path=(target.getKind()==TrackingKind.MOVIE?"/movies/":"/shows/")+id+"/translations/"+lang;
        JSONArray rows=api(path,client,token,null).array();
        return new CatalogTranslation(localizedField(rows,language,"title"),localizedField(rows,language,"overview"));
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
    private static String normalized(String value) {
        return java.text.Normalizer.normalize(value,java.text.Normalizer.Form.NFKD).toLowerCase(Locale.ROOT).replaceAll("[^\\p{L}\\p{N}]", "");
    }
    private static boolean sameMedia(TrackingTitle expected,TrackingTitle found,boolean requireId) {
        if(found==null || (found.getKind()==TrackingKind.MOVIE)!=(expected.getKind()==TrackingKind.MOVIE))return false;
        boolean shared=false;
        for(Map.Entry<String,String> id:expected.getIds().entrySet()) {
            String other=found.getIds().get(id.getKey());
            if(other!=null&&!other.isEmpty()){if(!other.equals(id.getValue()))return false;shared=true;}
        }
        if(expected.getYear()!=null && found.getYear()!=null && !expected.getYear().equals(found.getYear()))return false;
        if(shared)return true;
        return !requireId && expected.getYear()!=null && expected.getYear().equals(found.getYear()) && normalized(expected.getTitle()).equals(normalized(found.getTitle()));
    }
    private String showId(String client,String token,TrackingTitle target)throws Exception {
        if(target.getKind()==TrackingKind.MOVIE)return null;
        return mediaId(client,token,target);
    }
    private String mediaId(String client,String token,TrackingTitle target)throws Exception {
        boolean movie=target.getKind()==TrackingKind.MOVIE;
        String type=movie?"movie":"show";
        TrackingKind kindOfMedia=movie?TrackingKind.MOVIE:TrackingKind.SHOW;
        String id=target.getIds().get("trakt");if(id!=null&&id.matches("[0-9]+"))return id;
        for(String kind:new String[]{"imdb","tmdb","tvdb"}) {
            String external=target.getIds().get(kind);if(external==null || !external.matches("(?:tt)?[0-9]+"))continue;
            JSONArray rows=api("/search/"+kind+"/"+external+"?type="+type,client,token,null).array();
            Set<String> matches=new LinkedHashSet<>();
            for(int i=0;i<rows.length();i++) {
                JSONObject row=rows.optJSONObject(i);TrackingTitle found=row==null?null:title(row.optJSONObject(type),kindOfMedia);
                if(sameMedia(target,found,true)){String match=found.getIds().get("trakt");if(match!=null&&match.matches("[0-9]+"))matches.add(match);}
            }
            if(matches.size()==1)return matches.iterator().next();
            if(matches.size()>1)return null;
        }
        if(target.getYear()==null)return null;
        Set<String> matches=new LinkedHashSet<>();
        for(CatalogEntry row:search(client,token,target.getTitle(),30)) {
            TrackingTitle found=row.getMedia();
            if(sameMedia(target,found,false)){String match=found.getIds().get("trakt");if(match!=null&&match.matches("[0-9]+"))matches.add(match);}
        }
        return matches.size()==1?matches.iterator().next():null;
    }
    List<CatalogEntry> related(String client,TrackingTitle target,int limit)throws Exception {
        return relatedSections(client,target,limit).getRecommendations();
    }

    CatalogRelatedSections relatedSections(String client,TrackingTitle target,int limit)throws Exception {
        if(limit<=0)return new CatalogRelatedSections(Collections.emptyList(),Collections.emptyList());
        int n=Math.min(24,limit);
        String id=mediaId(client,null,target);
        if(id==null)return new CatalogRelatedSections(Collections.emptyList(),Collections.emptyList());
        boolean movie=target.getKind()==TrackingKind.MOVIE;
        List<CatalogEntry> similar=new ArrayList<>();
        Exception similarError=null;
        try {
            JSONArray rows=api((movie?"/movies/":"/shows/")+id+"/related?limit="+n+"&extended=full",client,null,null).array();
            for(int i=0;i<rows.length()&&i<100;i++) {
                CatalogEntry item=entry(rows.optJSONObject(i),movie?TrackingKind.MOVIE:TrackingKind.SHOW,null,null);
                if(item==null)continue;
                String relatedId=item.getMedia().getIds().get("trakt");
                if(relatedId==null||!relatedId.matches("[1-9][0-9]*")||id.equals(relatedId))continue;
                similar.add(item);
            }
        } catch(Exception e) { similarError=e; }
        List<CatalogEntry> items=new ArrayList<>();
        if(franchiseLookup!=null) {
            try {
                TrackingTitle root=target;
                if(WikidataFranchises.publicIds(target).isEmpty()) {
                    TrackingTitle summary=title(api((movie?"/movies/":"/shows/")+id,client,null,null).object(),target.getKind());
                    if(summary!=null && id.equals(summary.getIds().get("trakt")))root=summary;
                }
                List<TrackingTitle> relatives=franchiseLookup.find(root);
                int requests=0;
                for(TrackingTitle relative:relatives) {
                    if(items.size()>=n)break;
                    if(sameMedia(root,relative,true))continue;
                    CatalogEntry match=null;
                    for(CatalogEntry row:similar)if(sameMedia(relative,row.getMedia(),true)){match=row;break;}
                    if(match==null && requests<12) {
                        requests++;
                        try { match=franchiseEntry(client,relative); } catch(Exception ignored) { /* One missing title must not hide the rest. */ }
                    }
                    if(match!=null && !sameMedia(root,match.getMedia(),true) &&
                        !(movie==(match.getMedia().getKind()==TrackingKind.MOVIE)&&id.equals(match.getMedia().getIds().get("trakt")))) items.add(match);
                }
            } catch(Exception ignored) { /* Preserve generic Trakt recommendations when the public graph is unavailable. */ }
        }
        if(items.isEmpty() && similarError!=null)throw similarError;
        List<CatalogEntry> franchise=unique(items,n);
        similar.removeIf(row->franchise.stream().anyMatch(relative->sameMedia(relative.getMedia(),row.getMedia(),true)));
        return new CatalogRelatedSections(franchise,unique(similar,n));
    }

    private CatalogEntry franchiseEntry(String client,TrackingTitle target)throws Exception {
        boolean movie=target.getKind()==TrackingKind.MOVIE;
        String type=movie?"movie":"show";
        for(Map.Entry<String,String> external:WikidataFranchises.publicIds(target).entrySet()) {
            JSONArray rows=api("/search/"+external.getKey()+"/"+external.getValue()+"?type="+type+"&extended=full",client,null,null).array();
            List<CatalogEntry> matches=new ArrayList<>();
            for(int i=0;i<rows.length()&&i<50;i++) {
                JSONObject row=rows.optJSONObject(i);
                CatalogEntry match=row==null?null:entry(row.optJSONObject(type),movie?TrackingKind.MOVIE:TrackingKind.SHOW,null,null);
                if(match!=null && sameMedia(target,match.getMedia(),true) &&
                    external.getValue().equals(match.getMedia().getIds().get(external.getKey())) &&
                    match.getMedia().getIds().getOrDefault("trakt","").matches("[1-9][0-9]*"))matches.add(match);
            }
            matches=unique(matches,2);
            if(matches.size()==1)return matches.get(0);
            if(matches.size()>1)return null;
        }
        return null;
    }

    /** Bounded public relationship graph. No Trakt credentials or profile data leave Trakt. */
    static final class WikidataFranchises {
        private static final String[] RELATIONS={"P2512","P155","P156","P4969","P144"};
        private static final int MAX_NODES=12;
        interface Request { JSONObject get(String query)throws Exception; }

        static Map<String,String> publicIds(TrackingTitle target) {
            Map<String,String> result=new LinkedHashMap<>();
            for(String key:new String[]{"imdb","tmdb","tvdb"}) {
                String value=target.getIds().get(key);
                if(value!=null && value.matches("imdb".equals(key)?"tt[0-9]{5,12}":"[1-9][0-9]{0,11}"))result.put(key,value);
            }
            return result;
        }
        static List<TrackingTitle> find(TrackingTitle target)throws Exception {return find(target,WikidataFranchises::get);}

        private static JSONObject get(String query)throws Exception {
            HttpURLConnection conn=(HttpURLConnection)new URL("https://www.wikidata.org/w/api.php?format=json&"+query).openConnection();
            try {
                conn.setInstanceFollowRedirects(false);conn.setConnectTimeout(5000);conn.setReadTimeout(7000);
                conn.setRequestProperty("Accept","application/json");
                conn.setRequestProperty("User-Agent","CloudStream-Next/1.0 (https://github.com/robin994/cloudstream-next)");
                if(conn.getResponseCode()!=200)throw new IllegalStateException("Wikidata unavailable");
                ByteArrayOutputStream data=new ByteArrayOutputStream();
                try(InputStream in=conn.getInputStream()) {
                    byte[] buf=new byte[8192];int count;
                    while((count=in.read(buf))!=-1) {
                        if(data.size()+count>4_000_000)throw new IllegalStateException("Wikidata response too large");
                        data.write(buf,0,count);
                    }
                }
                return new JSONObject(new String(data.toByteArray(),StandardCharsets.UTF_8));
            } finally {conn.disconnect();}
        }
        private static List<String> claims(JSONObject entity,String property) {
            List<String> values=new ArrayList<>();
            JSONObject claims=entity==null?null:entity.optJSONObject("claims");
            JSONArray rows=claims==null?null:claims.optJSONArray(property);
            if(rows==null)return values;
            for(int i=0;i<rows.length()&&i<80;i++) {
                JSONObject row=rows.optJSONObject(i);
                if(row==null||"deprecated".equals(row.optString("rank")))continue;
                JSONObject snak=row.optJSONObject("mainsnak");
                JSONObject value=snak==null?null:snak.optJSONObject("datavalue");
                Object raw=value==null?null:value.opt("value");
                String item=raw instanceof JSONObject?text((JSONObject)raw,"id"):raw instanceof String?(String)raw:null;
                if(item!=null&&!values.contains(item))values.add(item);
            }
            return values;
        }
        private static String single(JSONObject entity,String property,String regex) {
            List<String> valid=new ArrayList<>();
            for(String value:claims(entity,property))if(value.matches(regex))valid.add(value);
            return valid.size()==1?valid.get(0):null;
        }
        private static TrackingTitle media(JSONObject entity) {
            if(entity==null)return null;
            String imdb=single(entity,"P345","tt[0-9]{5,12}");
            String movieId=single(entity,"P4947","[1-9][0-9]{0,11}");
            String showId=single(entity,"P4983","[1-9][0-9]{0,11}");
            String tvdb=single(entity,"P4835","[1-9][0-9]{0,11}");
            List<String> types=claims(entity,"P31");
            boolean movie=movieId!=null||types.contains("Q11424");
            boolean show=showId!=null||tvdb!=null||types.contains("Q5398426")||types.contains("Q1259759");
            if(movie==show)return null;
            Map<String,String> ids=new LinkedHashMap<>();
            if(imdb!=null)ids.put("imdb",imdb);
            if(movieId!=null||showId!=null)ids.put("tmdb",movie?movieId:showId);
            if(show&&tvdb!=null)ids.put("tvdb",tvdb);
            if(ids.isEmpty())return null;
            JSONObject labels=entity.optJSONObject("labels");
            String name=labels==null?null:text(labels.optJSONObject("en"),"value");
            if(name==null)return null;
            return new TrackingTitle(name,movie?TrackingKind.MOVIE:TrackingKind.SHOW,null,ids,null);
        }
        private static JSONObject entities(Request request,Set<String> ids)throws Exception {
            if(ids.isEmpty())return new JSONObject();
            JSONObject response=request.get("action=wbgetentities&props=claims%7Clabels&languages=en&ids="+URLEncoder.encode(String.join("|",ids),"UTF-8"));
            JSONObject values=response.optJSONObject("entities");
            return values==null?new JSONObject():values;
        }
        private static void links(JSONObject entity,Set<String> into,Set<String> excluded) {
            for(String property:RELATIONS)for(String id:claims(entity,property)) {
                if(into.size()>=MAX_NODES)return;
                if(id.matches("Q[1-9][0-9]{0,11}")&&!excluded.contains(id))into.add(id);
            }
        }
        static List<TrackingTitle> find(TrackingTitle target,Request request)throws Exception {
            Map<String,String> ids=publicIds(target);
            if(ids.isEmpty())return new ArrayList<>();
            Map.Entry<String,String> first=ids.entrySet().iterator().next();
            String property="imdb".equals(first.getKey())?"P345":"tvdb".equals(first.getKey())?"P4835":target.getKind()==TrackingKind.MOVIE?"P4947":"P4983";
            JSONObject result=request.get("action=query&list=search&srlimit=5&srsearch="+URLEncoder.encode("haswbstatement:"+property+"="+first.getValue(),"UTF-8"));
            JSONObject query=result.optJSONObject("query");
            JSONArray hits=query==null?null:query.optJSONArray("search");
            Set<String> roots=new LinkedHashSet<>();
            if(hits!=null)for(int i=0;i<hits.length()&&i<5;i++) {
                String id=text(hits.optJSONObject(i),"title");
                if(id!=null&&id.matches("Q[1-9][0-9]{0,11}"))roots.add(id);
            }
            JSONObject candidates=entities(request,roots);
            String root=null;
            for(String id:roots) {
                TrackingTitle found=media(candidates.optJSONObject(id));
                if(found!=null&&sameMedia(target,found,true)&&first.getValue().equals(found.getIds().get(first.getKey()))) {
                    if(root!=null)return new ArrayList<>();
                    root=id;
                }
            }
            if(root==null)return new ArrayList<>();
            Set<String> visited=new HashSet<>();visited.add(root);
            Set<String> direct=new LinkedHashSet<>();links(candidates.optJSONObject(root),direct,visited);visited.addAll(direct);
            JSONObject neighbours=entities(request,direct);
            List<TrackingTitle> ordered=new ArrayList<>();
            Set<String> second=new LinkedHashSet<>();
            for(String id:direct) {
                JSONObject entity=neighbours.optJSONObject(id);
                TrackingTitle relative=media(entity);
                // Do not traverse novels, characters or other non-catalog nodes.
                if(relative!=null){ordered.add(relative);links(entity,second,visited);}
            }
            JSONObject siblings=entities(request,second);
            for(String id:second) {
                TrackingTitle relative=media(siblings.optJSONObject(id));
                if(relative!=null)ordered.add(relative);
            }
            return ordered;
        }
    }
    static String languageCode(String language) {
        String code=Locale.forLanguageTag(language==null?"en":language.replace('_','-')).getLanguage();
        return code.matches("[a-z]{2}")?code:"en";
    }
    static String localizedField(JSONArray translations,String language,String field) {
        if(translations==null)return null;
        String lang=languageCode(language);
        String country=Locale.forLanguageTag(language==null?"en":language.replace('_','-')).getCountry();
        String fallback=null;
        int best=-1;
        for(int j=0;j<translations.length();j++) {
            JSONObject row=translations.optJSONObject(j);
            if(row==null||!lang.equalsIgnoreCase(row.optString("language")))continue;
            String value=text(row,field);if(value==null)continue;
            String region=row.optString("country","");
            int score=!country.isEmpty()&&country.equalsIgnoreCase(region)?3:lang.equalsIgnoreCase(region)?2:region.isEmpty()?1:0;
            if(score>best){best=score;fallback=value;}
        }
        return fallback;
    }
    static List<CatalogEpisodeMetadata> readEpisodeMetadata(JSONArray rows,int season,String language) {
        return readEpisodeMetadata(rows,season,language,false);
    }
    static List<CatalogEpisodeMetadata> readEpisodeMetadata(JSONArray rows,int season,String language,boolean localizedOnly) {
        List<CatalogEpisodeMetadata> result=new ArrayList<>();
        Set<Integer> seen=new HashSet<>();
        for(int i=0;i<rows.length()&&result.size()<3000;i++) {
            JSONObject row=rows.optJSONObject(i);if(row==null || row.optInt("season",-1)!=season)continue;
            int number=row.optInt("number",0);if(number<1||!seen.add(number))continue;
            String name=localizedOnly&&!"en".equals(languageCode(language))?null:text(row,"title");
            String overview=localizedOnly&&!"en".equals(languageCode(language))?null:text(row,"overview");
            JSONArray translations=row.optJSONArray("translations");
            String translated=localizedField(translations,language,"title"),description=localizedField(translations,language,"overview");
            if(translated!=null)name=translated;if(description!=null)overview=description;
            int duration=row.optInt("runtime",0);double rating=row.optDouble("rating",0);long aired=parseTime(row.optString("first_aired",""));
            result.add(new CatalogEpisodeMetadata(season,number,name,overview,image(row,"screenshot"),duration>0?duration:null,rating>0&&rating<=10?rating:null,aired>0?aired:null));
        }
        return result;
    }
    List<CatalogEpisodeMetadata> episodeMetadata(String client,String token,TrackingTitle target,int season,String language)throws Exception {
        return episodeMetadata(client,token,target,season,language,false);
    }
    List<CatalogEpisodeMetadata> episodeMetadata(String client,String token,TrackingTitle target,int season,String language,boolean localizedOnly)throws Exception {
        String id=showId(client,token,target);if(id==null||season<0)return new ArrayList<>();
        String lang=languageCode(language);
        String path="/shows/"+id+"/seasons/"+season+"?extended=full&translations="+lang;
        return readEpisodeMetadata(api(path,client,token,null).array(),season,language,localizedOnly);
    }
    List<CatalogEpisode> episodes(String client,String token,TrackingTitle title)throws Exception {
        String id=showId(client,token,title);
        if(id==null)return new ArrayList<>();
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
        int maximum=Math.max(1,Math.min(250,limit));
        List<TrackingEvent> result=new ArrayList<>();
        for(int page=1;page<=10&&result.size()<maximum;page++) {
            Reply response=api("/sync/history?limit=50&extended=full&page="+page,client,token,null);
            JSONArray list=response.array();
            for(int i=0;i<list.length()&&result.size()<maximum;i++) {
                JSONObject row=list.optJSONObject(i);if(row==null)continue;
                boolean movie="movie".equals(row.optString("type"));
                if(!movie&&!"episode".equals(row.optString("type")))continue;
                CatalogEntry item=entry(row.optJSONObject(movie?"movie":"show"),movie?TrackingKind.MOVIE:TrackingKind.SHOW,null,null);
                if(item==null)continue;
                JSONObject ep=row.optJSONObject("episode");long time=parseTime(row.optString("watched_at"));if(time<=0)continue;
                result.add(new TrackingEvent(row.optString("id"),item.getMedia(),ep==null?null:ep.optInt("season"),ep==null?null:ep.optInt("number"),time));
            }
            if(list.length()==0||(response.pages>0&&page>=response.pages)||(response.pages<0&&list.length()<50))break;
        }
        return result;
    }
    private List<JSONObject> collectionPages(String client,String token,String path,int limit)throws Exception {
        List<JSONObject> result=new ArrayList<>();int maximum=Math.max(1,Math.min(1000,limit));
        for(int page=1;page<=20&&result.size()<maximum;page++) {
            Reply reply=api(path+(path.contains("?")?"&":"?")+"limit=50&page="+page,client,token,null);
            JSONArray rows=reply.array();for(int i=0;i<rows.length()&&result.size()<maximum;i++){JSONObject row=rows.optJSONObject(i);if(row!=null)result.add(row);}
            if(rows.length()==0 || (reply.pages>0&&page>=reply.pages) || (reply.pages<0&&rows.length()<50))break;
        }
        return result;
    }
    /** Count distinct ordinary watched episodes, not plays, respecting the rewatch reset. */
    static int watchedEpisodes(JSONObject row) {
        JSONArray seasons=row.optJSONArray("seasons");if(seasons==null)return -1;
        long reset=parseTime(row.optString("reset_at",""));Set<String> seen=new HashSet<>();
        for(int i=0;i<seasons.length();i++) {
            JSONObject season=seasons.optJSONObject(i);if(season==null||season.optInt("number",0)<=0)continue;
            JSONArray episodes=season.optJSONArray("episodes");if(episodes==null)continue;
            for(int j=0;j<episodes.length();j++) {
                JSONObject ep=episodes.optJSONObject(j);if(ep==null||ep.optInt("number",0)<1||ep.optInt("plays",0)<=0)continue;
                if(reset>0&&parseTime(ep.optString("last_watched_at",""))<reset)continue;
                seen.add(season.optInt("number")+":"+ep.optInt("number"));
            }
        }
        return seen.size();
    }
    CatalogLibrarySnapshot librarySnapshot(String client,String token,int limit)throws Exception {
        List<TrackingTitle> watching=new ArrayList<>(),completed=new ArrayList<>(),favorites=new ArrayList<>();
        // Independent reads. An optional favorites endpoint error must not discard local history.
        try {
            for(JSONObject row:collectionPages(client,token,"/sync/watched/movies?extended=full",limit)) {
                CatalogEntry item=entry(row.optJSONObject("movie"),TrackingKind.MOVIE,null,null);
                if(item!=null&&row.optInt("plays",0)>0)completed.add(item.getMedia());
            }
        } catch(Exception ignored) {}
        try {
            for(JSONObject row:collectionPages(client,token,"/sync/watched/shows?extended=progress",limit)) {
                JSONObject show=row.optJSONObject("show");CatalogEntry item=entry(show,TrackingKind.SHOW,null,null);if(item==null)continue;
                int watched=watchedEpisodes(row),aired=show.optInt("aired_episodes",0);
                if(watched==0)continue;
                if(aired>0&&watched>=aired)completed.add(item.getMedia());
                else if(watched>0||row.optInt("plays",0)>0||text(row,"last_watched_at")!=null)watching.add(item.getMedia());
            }
        } catch(Exception ignored) {}
        try {
            for(JSONObject row:collectionPages(client,token,"/sync/favorites?extended=full",limit)) {
                JSONObject movie=row.optJSONObject("movie"),show=row.optJSONObject("show");
                CatalogEntry item=movie!=null?entry(movie,TrackingKind.MOVIE,null,null):entry(show,TrackingKind.SHOW,null,null);
                if(item!=null)favorites.add(item.getMedia());
            }
        } catch(Exception ignored) {}
        return new CatalogLibrarySnapshot(watching,completed,favorites);
    }
    private static SimpleDateFormat dateFormat(String pattern){ SimpleDateFormat f=new SimpleDateFormat(pattern,Locale.US);f.setTimeZone(TimeZone.getTimeZone("UTC"));f.setLenient(false);return f; }
    static long parseTime(String value){ for(String p:new String[]{"yyyy-MM-dd'T'HH:mm:ss.SSS'Z'","yyyy-MM-dd'T'HH:mm:ss'Z'"})try{return dateFormat(p).parse(value).getTime();}catch(Exception ignored){}return 0; }
    static List<PlaybackCheckpoint> readPlayback(JSONArray rows,int limit) {
        List<PlaybackCheckpoint> result=new ArrayList<>();
        for(int i=0;i<rows.length()&&result.size()<limit;i++) {
            JSONObject row=rows.optJSONObject(i);if(row==null)continue;
            boolean movie="movie".equals(row.optString("type"));if(!movie&&!"episode".equals(row.optString("type")))continue;
            double progress=row.optDouble("progress",-1);long at=parseTime(row.optString("paused_at",""));
            String id=row.optString("id","");if(!id.matches("[0-9]+")||!Double.isFinite(progress)||progress<0||progress>=100||at<=0)continue;
            // Some Trakt deployments reject zero. Treat the minimum wire marker as not started.
            if(progress<=1.0)progress=0.0;
            JSONObject item=row.optJSONObject(movie?"movie":"show"),ep=row.optJSONObject("episode");
            CatalogEntry art=entry(item,movie?TrackingKind.MOVIE:TrackingKind.SHOW,null,null);if(art==null||art.getMedia().getIds().isEmpty())continue;
            Integer season=movie?null:ep==null?-1:ep.optInt("season",-1),number=movie?null:ep==null?0:ep.optInt("number",0);
            if(!movie&&(season<0||number<1))continue;
            int runtime=(movie?item:ep).optInt("runtime",0);String shot=movie?null:image(ep,"screenshot");
            result.add(new PlaybackCheckpoint(art.getMedia(),season,number,progress,at,runtime>0?runtime*60000L:null,id,shot==null?art.getBackdropUrl():shot));
        }
        return result;
    }
    List<PlaybackCheckpoint> playback(String client,String token,int limit)throws Exception {
        int max=Math.max(1,Math.min(250,limit));List<PlaybackCheckpoint> result=new ArrayList<>();
        for(int page=1;page<=10&&result.size()<max;page++) {
            Reply reply=api("/sync/playback?extended=full&limit=50&page="+page,client,token,null);JSONArray rows=reply.array();
            result.addAll(readPlayback(rows,max-result.size()));
            if(rows.length()==0||(reply.pages>0&&page>=reply.pages)||(reply.pages<0&&rows.length()<50))break;
        }
        result.sort((a,b)->Long.compare(b.getUpdatedAtMs(),a.getUpdatedAtMs()));return result;
    }
    /** Up Next is derived from watched history, not a saved scrobble. Never assign a playback ID. */
    static List<PlaybackCheckpoint> readNextEpisodes(JSONArray rows, int limit, long now) {
        List<PlaybackCheckpoint> result=new ArrayList<>();
        Set<String> seen=new HashSet<>();
        for(int i=0;i<rows.length()&&result.size()<limit;i++) {
            JSONObject row=rows.optJSONObject(i);if(row==null)continue;
            JSONObject progress=row.optJSONObject("progress");if(progress==null||progress.optInt("completed",0)<=0)continue;
            JSONObject next=progress.optJSONObject("next_episode");if(next==null)continue;
            int season=next.optInt("season",-1),number=next.optInt("number",0);
            long at=parseTime(progress.optString("last_watched_at","")),aired=parseTime(next.optString("first_aired",""));
            // No specials, guessed episode coordinates, unwatched shows or unaired episodes.
            if(season<=0||number<=0||at<=0||aired<=0||aired>now)continue;
            CatalogEntry art=entry(row.optJSONObject("show"),TrackingKind.SHOW,null,null);if(art==null)continue;
            String id=art.getMedia().getIds().get("trakt");if(id==null||!id.matches("[1-9][0-9]*")||!seen.add(id))continue;
            int runtime=next.optInt("runtime",0);String shot=image(next,"screenshot");
            result.add(new PlaybackCheckpoint(art.getMedia(),season,number,0.0,at,runtime>0?runtime*60000L:null,null,shot==null?art.getBackdropUrl():shot));
        }
        return result;
    }
    List<PlaybackCheckpoint> nextEpisodes(String client,String token,int limit)throws Exception {
        int max=Math.max(1,Math.min(250,limit));Map<String,PlaybackCheckpoint> points=new LinkedHashMap<>();
        long now=System.currentTimeMillis();
        for(int page=1;page<=10&&points.size()<max;page++) {
            Reply reply=api("/sync/progress/up_next?extended=full&limit=100&page="+page,client,token,null);
            JSONArray rows=reply.array();
            for(PlaybackCheckpoint point:readNextEpisodes(rows,100,now)) {
                String id=point.getMedia().getIds().get("trakt");PlaybackCheckpoint previous=points.get(id);
                if(previous==null||point.getUpdatedAtMs()>previous.getUpdatedAtMs())points.put(id,point);
            }
            // Pagination headers take precedence over a partially populated page.
            if(rows.length()==0||(reply.pages>0&&page>=reply.pages)||(reply.pages<0&&rows.length()<100))break;
        }
        List<PlaybackCheckpoint> result=new ArrayList<>(points.values());
        result.sort((a,b)->Long.compare(b.getUpdatedAtMs(),a.getUpdatedAtMs()));
        return new ArrayList<>(result.subList(0,Math.min(max,result.size())));
    }
    private static JSONObject playbackIds(TrackingTitle media)throws Exception {
        JSONObject ids=new JSONObject();
        for(String key:new String[]{"trakt","imdb","tmdb","tvdb"}) {
            String value=media.getIds().get(key);if(value==null)continue;
            if("imdb".equals(key)){if(value.matches("tt[0-9]+"))ids.put(key,value);}
            else if(value.matches("[0-9]+")){long n=Long.parseLong(value);if(n>0)ids.put(key,n);}
        }
        return ids;
    }
    private TrackingTitle playbackMovie(String client,String token,TrackingTitle target)throws Exception {
        if(playbackIds(target).length()>0)return target;
        if(target.getYear()==null)return null;
        Map<String,TrackingTitle> matches=new HashMap<>();
        for(CatalogEntry row:search(client,token,target.getTitle(),30)) {
            TrackingTitle found=row.getMedia();String id=found.getIds().get("trakt");
            if(found.getKind()==TrackingKind.MOVIE&&target.getYear().equals(found.getYear())&&normalized(target.getTitle()).equals(normalized(found.getTitle()))&&id!=null)matches.put(id,found);
        }
        return matches.size()==1?matches.values().iterator().next():null;
    }
    private static final long DAY_MS=86400000L;
    private static final class PlaybackEpisode {
        final int season,number,absolute;
        final long aired;
        final String name;
        PlaybackEpisode(int season,JSONObject row){this.season=season;number=row.optInt("number",0);absolute=row.optInt("number_abs",0);aired=parseTime(row.optString("first_aired",""));name=row.optString("title","");}
    }
    private static String episodeName(String name){
        if(name==null)return "";
        String key=normalized(name);
        return key.matches("(?:episode|episodio|ep|capitolo)?[0-9]+")?"":key;
    }
    /** Match a source's unseasoned episode to Trakt coordinates, never assume season 1. */
    static int[] unseasonedCoordinates(JSONArray seasons,int number,String hint,Long firstAiredMs){
        if(number<1)return null;
        List<PlaybackEpisode> episodes=new ArrayList<>();
        for(int i=0;i<seasons.length();i++){
            JSONObject row=seasons.optJSONObject(i);if(row==null)continue;
            int season=row.optInt("number",-1);JSONArray items=row.optJSONArray("episodes");if(season<0||items==null)continue;
            for(int j=0;j<items.length();j++){
                JSONObject ep=items.optJSONObject(j);if(ep==null||ep.optInt("season",season)!=season)continue;
                PlaybackEpisode e=new PlaybackEpisode(season,ep);
                if(e.number>0)episodes.add(e);
            }
        }
        String name=episodeName(hint);
        List<PlaybackEpisode> absolute=new ArrayList<>(),named=new ArrayList<>(),dated=new ArrayList<>(),regular=new ArrayList<>();
        for(PlaybackEpisode e:episodes){
            if(e.season>0)regular.add(e);
            boolean dateCompatible=firstAiredMs==null||firstAiredMs<=0||e.aired<=0||Math.abs(e.aired/DAY_MS-firstAiredMs/DAY_MS)<=1;
            if(!dateCompatible)continue;
            if(e.season>0&&e.absolute==number)absolute.add(e);
            if(!name.isEmpty()&&name.equals(episodeName(e.name)))named.add(e);
            if(firstAiredMs!=null&&firstAiredMs>0&&e.aired>0&&e.aired/DAY_MS==firstAiredMs/DAY_MS)dated.add(e);
        }
        PlaybackEpisode matched=null;
        if(absolute.size()==1){matched=absolute.get(0);if(named.size()==1&&named.get(0)!=matched)return null;if(dated.size()==1&&dated.get(0)!=matched)return null;}
        else if(named.size()==1){matched=named.get(0);if(!absolute.isEmpty()&&!absolute.contains(matched)||dated.size()==1&&dated.get(0)!=matched)return null;}
        else if(dated.size()==1){matched=dated.get(0);if(!absolute.isEmpty()&&!absolute.contains(matched)||!named.isEmpty()&&!named.contains(matched))return null;}
        // A single continuous numbering across all regular seasons is also unambiguous.
        if(matched==null&&absolute.isEmpty()&&named.isEmpty()&&dated.isEmpty()){
            Map<Integer,PlaybackEpisode> continuous=new HashMap<>();boolean unique=true;
            for(PlaybackEpisode e:regular){if(continuous.put(e.number,e)!=null||e.absolute>0&&e.absolute!=e.number){unique=false;break;}}
            if(unique&&!continuous.isEmpty()&&continuous.size()==Collections.max(continuous.keySet())){
                PlaybackEpisode candidate=continuous.get(number);
                if(candidate!=null&&(firstAiredMs==null||firstAiredMs<=0||candidate.aired<=0||Math.abs(candidate.aired/DAY_MS-firstAiredMs/DAY_MS)<=1))matched=candidate;
            }
        }
        return matched==null?null:new int[]{matched.season,matched.number};
    }
    private static final class CachedSeasons {
        final JSONArray seasons;final long expires;
        CachedSeasons(JSONArray seasons){this.seasons=seasons;expires=System.currentTimeMillis()+3600000L;}
    }
    private final Map<String,CachedSeasons> playbackSeasons=new LinkedHashMap<>();
    private JSONArray playbackSeasons(String client,String token,String show)throws Exception {
        synchronized(playbackSeasons){CachedSeasons cached=playbackSeasons.get(show);if(cached!=null&&cached.expires>System.currentTimeMillis())return cached.seasons;}
        JSONArray rows=api("/shows/"+show+"/seasons?extended=full,episodes",client,token,null).array();
        synchronized(playbackSeasons){if(playbackSeasons.size()>=12)playbackSeasons.remove(playbackSeasons.keySet().iterator().next());playbackSeasons.put(show,new CachedSeasons(rows));}
        return rows;
    }
    PlaybackCheckpoint resolvePlayback(String client,String token,PlaybackCheckpoint checkpoint,String name,Long aired)throws Exception {
        if(checkpoint.getMedia().getKind()==TrackingKind.MOVIE||checkpoint.getSeason()!=null)return checkpoint;
        Integer episode=checkpoint.getEpisode();if(episode==null||episode<1)return null;
        String show=showId(client,token,checkpoint.getMedia());if(show==null)return null;
        int[] coordinate=unseasonedCoordinates(playbackSeasons(client,token,show),episode,name,aired);
        if(coordinate==null)return null;
        TrackingTitle original=checkpoint.getMedia();Map<String,String> ids=new HashMap<>(original.getIds());ids.put("trakt",show);
        TrackingTitle media=new TrackingTitle(original.getTitle(),original.getKind(),original.getYear(),ids,original.getPosterUrl());
        return new PlaybackCheckpoint(media,coordinate[0],coordinate[1],checkpoint.getPercent(),checkpoint.getUpdatedAtMs(),checkpoint.getDurationMs(),checkpoint.getRemoteId(),checkpoint.getBackdropUrl());
    }
    JSONObject playbackPayload(String client,String token,PlaybackCheckpoint checkpoint)throws Exception {
        double progress=checkpoint.getPercent();if(!Double.isFinite(progress)||progress<0||progress>100)return null;
        TrackingTitle media=checkpoint.getMedia();JSONObject payload=new JSONObject().put("progress",progress);
        if(media.getKind()==TrackingKind.MOVIE) {
            TrackingTitle resolved=playbackMovie(client,token,media);if(resolved==null)return null;
            JSONObject ids=playbackIds(resolved);if(ids.length()==0)return null;
            return payload.put("movie",new JSONObject().put("ids",ids));
        }
        if(checkpoint.getSeason()==null){checkpoint=resolvePlayback(client,token,checkpoint,null,null);if(checkpoint==null)return null;media=checkpoint.getMedia();}
        Integer season=checkpoint.getSeason(),episode=checkpoint.getEpisode();if(season==null||episode==null||season<0||episode<1)return null;
        String show=showId(client,token,media);if(show==null)return null;
        JSONObject item=api("/shows/"+show+"/seasons/"+season+"/episodes/"+episode,client,token,null).object();
        if(item.optInt("season",-1)!=season||item.optInt("number",0)!=episode)return null;
        JSONObject ids=item.optJSONObject("ids");if(ids==null||ids.optLong("trakt",0)<=0)return null;
        return payload.put("episode",new JSONObject().put("ids",new JSONObject().put("trakt",ids.getLong("trakt"))));
    }
    private long lastPlaybackWrite;
    private JSONObject scrobble(String path,String client,String token,JSONObject payload)throws Exception {
        long remaining=1100L-(System.nanoTime()/1000000L-lastPlaybackWrite);if(remaining>0)Thread.sleep(remaining);
        lastPlaybackWrite=System.nanoTime()/1000000L;
        return api(path,client,token,payload).object();
    }
    synchronized boolean savePlayback(String client,String token,PlaybackCheckpoint checkpoint)throws Exception {
        JSONObject payload=playbackPayload(client,token,checkpoint);if(payload==null)return false;
        // Next retains its existing 90% completion policy; never use stop for an ordinary partial view.
        boolean complete=checkpoint.getPercent()>=90;
        JSONObject result;
        try{result=scrobble(complete?"/scrobble/stop":"/scrobble/pause",client,token,payload);}
        catch(HttpError error){
            if(error.status!=422||checkpoint.getPercent()!=0.0)throw error;
            // Preserve a restart marker when Trakt's minimum progress rule rejects zero.
            result=scrobble("/scrobble/pause",client,token,payload.put("progress",1.0));
        }
        return (complete?"scrobble":"pause").equals(result.optString("action"));
    }
    boolean removePlayback(String client,String token,String id)throws Exception {
        if(id==null||!id.matches("[0-9]+"))return false;
        if(System.currentTimeMillis()<retryUntil)throw new IllegalStateException("Trakt rate limited");
        Reply reply=deleteTransport.call("/sync/playback/"+id,client,token);
        if(reply.code==429)retryUntil=System.currentTimeMillis()+1000L*Math.max(60,Math.min(86400,reply.retryAfter));
        return reply.code==404||(reply.code>=200&&reply.code<300);
    }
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
