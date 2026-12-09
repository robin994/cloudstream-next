package dev.cloudstream.next.trakt;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.pm.PackageManager;
import android.content.res.Configuration;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.text.InputType;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;
import com.lagradost.cloudstream3.tracking.CatalogEpisodeProvider;
import com.lagradost.cloudstream3.tracking.CatalogLocalizedEpisodeProvider;
import com.lagradost.cloudstream3.tracking.CatalogEpisodeMetadata;
import com.lagradost.cloudstream3.tracking.CatalogLibraryProvider;
import com.lagradost.cloudstream3.tracking.CatalogLibrarySnapshot;
import com.lagradost.cloudstream3.tracking.CatalogMetadataProvider;
import com.lagradost.cloudstream3.tracking.CatalogTranslationProvider;
import com.lagradost.cloudstream3.tracking.CatalogTranslation;
import com.lagradost.cloudstream3.tracking.CatalogFranchiseProvider;
import com.lagradost.cloudstream3.tracking.CatalogRelatedSections;
import com.lagradost.cloudstream3.tracking.TrackingTasteProvider;
import com.lagradost.cloudstream3.tracking.CatalogTrailerProvider;
import com.lagradost.cloudstream3.TrailerData;
import com.lagradost.cloudstream3.tracking.CatalogInfo;
import com.lagradost.cloudstream3.tracking.CatalogEpisode;
import com.lagradost.cloudstream3.tracking.CatalogEntry;
import com.lagradost.cloudstream3.tracking.CatalogSection;
import com.lagradost.cloudstream3.tracking.TrackingTitle;
import com.lagradost.cloudstream3.tracking.TrackingEvent;
import com.lagradost.cloudstream3.tracking.PlaybackCheckpoint;
import com.lagradost.cloudstream3.tracking.PlaybackCoordinateProvider;
import com.lagradost.cloudstream3.tracking.PlaybackNextEpisodeProvider;
import com.lagradost.cloudstream3.tracking.TrackingPhonePairing;
import org.json.JSONObject;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;

final class TraktTrackingProvider implements PlaybackCoordinateProvider, PlaybackNextEpisodeProvider, CatalogLocalizedEpisodeProvider, CatalogLibraryProvider, CatalogMetadataProvider, CatalogTranslationProvider, CatalogFranchiseProvider, TrackingTasteProvider, CatalogTrailerProvider {
    private final TraktApi api=new TraktApi();
    private final TraktSession session;
    private final Handler main=new Handler(Looper.getMainLooper());
    private final ExecutorService login=Executors.newSingleThreadExecutor();
    private volatile boolean closed=false;
    private volatile TrackingPhonePairing phonePairing;
    TraktTrackingProvider(Context context){session=new TraktSession(context);}
    @Override public String getId(){return "trakt";}
    @Override public String getName(){return "Trakt";}
    @Override public int getApiVersion(){return 1;}
    @Override public boolean isConnected(String profile){return !closed&&session.connected(profile);}
    void close(){closed=true;TrackingPhonePairing pairing=phonePairing;if(pairing!=null)pairing.close();phonePairing=null;login.shutdownNow();}
    private void check(){if(closed)throw new IllegalStateException("Extension unloaded");}
    private synchronized String access(String profile)throws Exception {
        check();JSONObject token=session.load(profile);
        if(token.optLong("expires_at")>System.currentTimeMillis()+60000)return token.getString("access_token");
        String client=session.client(profile);
        JSONObject request=new JSONObject().put("client_id",client).put("grant_type","refresh_token").put("refresh_token",token.getString("refresh_token"));
        TraktApi.Reply reply=api.auth("/oauth/token",client,request);
        if(reply.code==400||reply.code==401){try{if("invalid_grant".equals(reply.object().optString("error")))session.clear(profile);}catch(Exception ignored){}}
        token=reply.success().object();check();session.save(profile,client,token);return token.getString("access_token");
    }
    @Override public List<TrailerData> trailers(String profile,TrackingTitle media){try{check();return api.trailers(session.client(profile),null,media);}catch(Exception e){throw new IllegalStateException("Trakt trailer unavailable",e);}}
    @Override public List<CatalogEntry> search(String profile,String query,int limit){
        try {check();return api.search(session.client(profile),null,query,limit);}
        catch(Exception e){throw new IllegalStateException("Trakt catalog search unavailable",e);}
    }
    @Override public CatalogInfo details(String profile,TrackingTitle media,String language){
        try {check();return api.details(session.client(profile),null,media,language);}
        catch(Exception e){throw new IllegalStateException("Trakt title details unavailable",e);}
    }
    @Override public CatalogTranslation translation(String profile,TrackingTitle media,String language){
        try{check();return api.translation(session.client(profile),null,media,language);}
        catch(Exception e){throw new IllegalStateException("Trakt translation unavailable",e);}
    }
    @Override public List<CatalogEntry> related(String profile,TrackingTitle media,int limit){
        try {check();return api.related(session.client(profile),media,limit);}
        catch(Exception e){throw new IllegalStateException("Trakt related titles unavailable",e);}
    }
    @Override public CatalogRelatedSections relatedSections(String profile,TrackingTitle media,int limit){
        try {check();return api.relatedSections(session.client(profile),media,limit);}
        catch(Exception e){throw new IllegalStateException("Trakt related titles unavailable",e);}
    }
    @Override public List<CatalogEpisode> episodes(String profile,TrackingTitle title){
        try {String token=access(profile);return api.episodes(session.client(profile),token,title);}
        catch(Exception e){throw new IllegalStateException("Trakt episodes unavailable",e);}
    }
    @Override public List<CatalogEpisodeMetadata> episodeMetadata(String profile,TrackingTitle title,int season,String language){
        try{check();return api.episodeMetadata(session.client(profile),null,title,season,language);}
        catch(Exception e){throw new IllegalStateException("Trakt episode metadata unavailable",e);}
    }
    @Override public List<CatalogEpisodeMetadata> localizedEpisodeMetadata(String profile,TrackingTitle title,int season,String language){
        try{check();return api.episodeMetadata(session.client(profile),null,title,season,language,true);}
        catch(Exception e){throw new IllegalStateException("Trakt localized episode metadata unavailable",e);}
    }
    @Override public CatalogLibrarySnapshot librarySnapshot(String profile,int limit){
        try{String token=access(profile);return api.librarySnapshot(session.client(profile),token,limit);}
        catch(Exception e){throw new IllegalStateException("Trakt library unavailable",e);}
    }
    @Override public List<CatalogEntry> catalog(String profile,CatalogSection section,int limit){
        try {String token=access(profile);return api.catalog(session.client(profile),token,section,limit);}
        catch(Exception e){throw new IllegalStateException("Trakt catalog unavailable",e);}
    }
    @Override public List<TrackingTitle> recommendations(String profile,int limit){try{String token=access(profile);return api.recommendations(session.client(profile),token,limit);}catch(Exception e){throw new IllegalStateException("Trakt recommendations unavailable");}}
    @Override public List<TrackingEvent> history(String profile,int limit){try{String token=access(profile);return api.history(session.client(profile),token,limit);}catch(Exception e){throw new IllegalStateException("Trakt history unavailable");}}
    @Override public boolean rate(String profile,TrackingTitle title,Boolean liked){try{if(TraktApi.ratingPayload(title,liked)==null)return false;return api.rate(session.client(profile),access(profile),title,liked);}catch(Exception e){throw new IllegalStateException("Trakt rating unavailable",e);}}
    @Override public boolean record(String profile,TrackingEvent event){try{if(TraktApi.watchPayload(event)==null)return false;String token=access(profile);return api.record(session.client(profile),token,event);}catch(Exception e){throw new IllegalStateException("Trakt sync unavailable");}}
    @Override public String playbackAccountKey(String profile){return closed?null:session.binding(profile);}
    private String boundAccess(String profile,String binding)throws Exception {
        if(binding==null||!binding.equals(session.binding(profile)))throw new IllegalStateException("Playback authorization changed");
        String token=access(profile);
        if(!binding.equals(session.binding(profile)))throw new IllegalStateException("Playback authorization changed");
        return token;
    }
    @Override public List<PlaybackCheckpoint> playback(String profile,String binding,int limit){
        try{return api.playback(session.client(profile),boundAccess(profile,binding),limit);}catch(Exception e){throw new IllegalStateException("Trakt playback unavailable",e);}
    }
    @Override public List<PlaybackCheckpoint> nextEpisodes(String profile,String binding,int limit){
        try{return api.nextEpisodes(session.client(profile),boundAccess(profile,binding),limit);}catch(Exception e){throw new IllegalStateException("Trakt Up Next unavailable",e);}
    }
    @Override public PlaybackCheckpoint resolvePlayback(String profile,String binding,PlaybackCheckpoint checkpoint,String title,Long aired){
        try{return api.resolvePlayback(session.client(profile),boundAccess(profile,binding),checkpoint,title,aired);}catch(Exception e){throw new IllegalStateException("Trakt episode resolution unavailable",e);}
    }
    @Override public boolean savePlayback(String profile,String binding,PlaybackCheckpoint checkpoint){
        try{return api.savePlayback(session.client(profile),boundAccess(profile,binding),checkpoint);}catch(Exception e){throw new IllegalStateException("Trakt playback sync unavailable",e);}
    }
    @Override public boolean removePlayback(String profile,String binding,String id){
        try{return api.removePlayback(session.client(profile),boundAccess(profile,binding),id);}catch(Exception e){throw new IllegalStateException("Trakt playback removal unavailable",e);}
    }
    private boolean alive(Context ctx){return !closed&&(!(ctx instanceof Activity)||(!((Activity)ctx).isFinishing()&&!((Activity)ctx).isDestroyed()));}
    private void show(Context ctx,String title,String message){if(alive(ctx))new AlertDialog.Builder(ctx).setTitle(title).setMessage(message).setPositiveButton(android.R.string.ok,null).show();}
    @Override public void configure(Context ctx,String profile,Runnable changed){
        if(!alive(ctx))return;
        if(isConnected(profile)){
            new AlertDialog.Builder(ctx).setTitle("Trakt").setMessage("Connected. CloudStream Next uses Trakt but is not endorsed or certified by Trakt.")
                .setPositiveButton("Disconnect",(dialog,which)->{
                    final String client=session.client(profile);JSONObject token=null;try{token=session.load(profile);}catch(Exception ignored){}
                    session.clear(profile);changed.run();final JSONObject old=token;
                    if(old!=null)login.execute(()->{try{api.auth("/oauth/revoke",client,new JSONObject().put("token",old.getString("access_token")).put("client_id",client)).success();}catch(Exception e){main.post(()->show(ctx,"Trakt","Disconnected locally. Revoke the app from your Trakt account settings if needed."));}});
                }).setNegativeButton(android.R.string.cancel,null).show();return;
        }
        if((ctx.getResources().getConfiguration().uiMode & Configuration.UI_MODE_TYPE_MASK)==Configuration.UI_MODE_TYPE_TELEVISION || ctx.getPackageManager().hasSystemFeature(PackageManager.FEATURE_LEANBACK)){
            new AlertDialog.Builder(ctx).setTitle("Connect Trakt").setItems(new String[]{"Connect using phone (QR code)","Enter Client ID manually"},(d,w)->{if(w==0)phoneLogin(ctx,profile,changed);else manualLogin(ctx,profile,changed);}).setNegativeButton(android.R.string.cancel,null).show();
        }else manualLogin(ctx,profile,changed);
    }
    private void manualLogin(Context ctx,String profile,Runnable changed){
        if(!alive(ctx))return;
        LinearLayout form=new LinearLayout(ctx);form.setOrientation(LinearLayout.VERTICAL);int pad=(int)(16*ctx.getResources().getDisplayMetrics().density);form.setPadding(pad,pad,pad,pad);
        TextView info=new TextView(ctx);info.setText("Use an approved Trakt API Client ID for a public device-flow application. No client secret or password is required or accepted by this extension. CloudStream Next uses Trakt but is not endorsed or certified by Trakt.");form.addView(info);
        EditText client=new EditText(ctx);client.setSingleLine(true);client.setInputType(InputType.TYPE_CLASS_TEXT|InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);client.setHint("Approved Client ID");client.setText(session.client(profile));form.addView(client);
        new AlertDialog.Builder(ctx).setTitle("Connect Trakt").setView(form).setNegativeButton(android.R.string.cancel,null).setNeutralButton("Use phone (QR code)",(d,w)->phoneLogin(ctx,profile,changed)).setPositiveButton("Connect",(d,w)->{String id=client.getText().toString().trim();if(id.isEmpty()){show(ctx,"Trakt","An approved Client ID is required.");return;}deviceLogin(ctx,profile,id,changed,null);}).show();
    }
    private void phoneLogin(Context ctx,String profile,Runnable changed){
        if(!alive(ctx))return;
        try{
            if(phonePairing!=null)phonePairing.close();
            phonePairing=TrackingPhonePairing.start(ctx,(pairing,id)->{if(alive(ctx)&&!pairing.isCancelled())deviceLogin(ctx,profile,id,changed,pairing);},pairing->{if(phonePairing==pairing)phonePairing=null;});
        }catch(Exception|LinkageError e){manualLogin(ctx,profile,changed);}
    }
    private boolean loginCancelled(Context ctx,AtomicBoolean cancelled,TrackingPhonePairing pairing){
        return cancelled.get()||!alive(ctx)||(pairing!=null&&pairing.isCancelled());
    }
    private void deviceLogin(Context ctx,String profile,String client,Runnable changed,TrackingPhonePairing pairing){
        AtomicBoolean cancelled=new AtomicBoolean(false);
        AlertDialog prompt=pairing==null?new AlertDialog.Builder(ctx).setTitle("Connect Trakt").setMessage("Requesting a device code…").setNegativeButton(android.R.string.cancel,(d,w)->cancelled.set(true)).create():null;
        if(prompt!=null){prompt.setOnDismissListener(d->cancelled.set(true));prompt.show();}
        login.execute(()->{
            try {
                if(loginCancelled(ctx,cancelled,pairing))return;
                JSONObject device=api.auth("/oauth/device/code",client,new JSONObject().put("client_id",client)).success().object();
                String code=device.getString("device_code"),user=device.getString("user_code"),url=device.getString("verification_url");
                if(!url.startsWith("https://auth.trakt.tv/")&&!url.startsWith("https://trakt.tv/"))throw new IllegalStateException("Invalid verification URL");
                long interval=Math.max(1000L,device.getLong("interval")*1000L),expires=SystemClock.elapsedRealtime()+device.getLong("expires_in")*1000L;
                if(loginCancelled(ctx,cancelled,pairing))return;
                if(pairing!=null)pairing.showActivation(user,url);
                else main.post(()->{if(!loginCancelled(ctx,cancelled,null))prompt.setMessage("Open on your phone or computer:\n"+url+"\n\nCode: "+user);});
                while(!loginCancelled(ctx,cancelled,pairing)&&SystemClock.elapsedRealtime()<expires){
                    Thread.sleep(interval);if(loginCancelled(ctx,cancelled,pairing)||SystemClock.elapsedRealtime()>=expires)break;
                    // Public client flow only. Do not embed client_secret or try alternate keys/endpoints on rejection.
                    TraktApi.Reply reply=api.auth("/oauth/device/token",client,new JSONObject().put("code",code).put("client_id",client));
                    if(reply.code==200){if(loginCancelled(ctx,cancelled,pairing))return;session.save(profile,client,reply.object());main.post(()->{if(pairing!=null){pairing.close();if(phonePairing==pairing)phonePairing=null;}else prompt.dismiss();changed.run();show(ctx,"Trakt","Account connected. For You and Discover use Trakt when it is the selected tracking service.");});return;}
                    if(reply.code==429){interval=Math.max(interval+5000L,reply.retryAfter*1000L);continue;}
                    if(reply.code==400){String error="";try{error=reply.object().optString("error","");}catch(Exception ignored){}if(error.isEmpty()||error.equals("authorization_pending"))continue;}
                    throw new IllegalStateException("Device authorization unavailable");
                }
                if(!loginCancelled(ctx,cancelled,pairing))loginFailed(ctx,prompt,pairing,"Device code expired. Start again to connect.");
            } catch(Exception e){if(!loginCancelled(ctx,cancelled,pairing))loginFailed(ctx,prompt,pairing,"Authorization unavailable. Verify the app is approved for public-client device login.");}
        });
    }
    private void loginFailed(Context ctx,AlertDialog prompt,TrackingPhonePairing pairing,String message){
        if(pairing!=null)pairing.retry(message);
        else main.post(()->{if(alive(ctx)){prompt.dismiss();show(ctx,"Trakt",message);}});
    }
}
