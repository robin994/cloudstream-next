package dev.cloudstream.next.demo;

import android.app.Activity;
import android.app.UiModeManager;
import android.content.Context;
import android.content.res.Configuration;
import android.graphics.*;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.text.TextUtils;
import android.view.*;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.*;
import java.util.*;

/** Offline interaction prototype. It deliberately contains no provider or playback code. */
public final class DemoActivity extends Activity {
    private static final int BG=0xff101416, PANEL=0xff1b2529, INK=0xfff1f5f4, MUTED=0xffa4b4b8, ACCENT=0xff78dcc9;
    private static final String[] PAGES={"Home","Search","Library","Sources","Settings"};
    private static final Title[] TITLES={
        new Title("Beyond the Horizon","2026  /  Science fiction","A research crew discovers a signal from a world beyond the known stars.",0xff244d63,0xffe6a56c,0),
        new Title("Northern Lights","2025  /  Drama","Two strangers meet in a remote town under an endless winter sky.",0xff265e56,0xffa1e2ad,1),
        new Title("Midnight City","2026  /  Thriller","A late-night train brings an unexpected mystery into the city.",0xff322c59,0xffe397b4,2),
        new Title("Wild Tides","2024  /  Adventure","A voyage across wild seas becomes a journey of discovery.",0xff16485c,0xff76cdd2,3),
        new Title("The Last Signal","2025  /  Mystery","An abandoned observatory receives a mysterious transmission.",0xff51443b,0xffefbf75,4),
        new Title("A Quiet Summer","2026  /  Drama","An unexpected reunion changes a summer by the coast.",0xff4c5940,0xffe3ce94,5)
    };
    private static final class Title {
        final String name,meta,summary; final int dark,light,art;
        Title(String n,String m,String s,int d,int l,int a){name=n;meta=m;summary=s;dark=d;light=l;art=a;}
    }
    private boolean tv, previewTv;
    private int page, selectedTitle=-1, detailFrom, previousFocus=-1;
    private String query="";
    private final Set<String> saved=new LinkedHashSet<>();
    private LinearLayout root, content, nav;
    private ScrollView scroll;
    private View firstContent;
    private final ArrayList<View> navItems=new ArrayList<>();
    private final ArrayList<ArrayList<View>> rows=new ArrayList<>();
    private final Map<Integer,View> titleCards=new HashMap<>();
    private int dp(float n){return Math.round(n*getResources().getDisplayMetrics().density);}
    @Override public void onCreate(Bundle state){super.onCreate(state); getWindow().setStatusBarColor(BG);getWindow().setNavigationBarColor(BG);
        saved.addAll(getPreferences(0).getStringSet("saved",Collections.emptySet()));
        if(state!=null){page=state.getInt("page");selectedTitle=state.getInt("detail",-1);detailFrom=state.getInt("from");query=state.getString("query","");previewTv=state.getBoolean("previewTv");}
        render(false);
    }
    @Override protected void onSaveInstanceState(Bundle b){super.onSaveInstanceState(b);b.putInt("page",page);b.putInt("detail",selectedTitle);b.putInt("from",detailFrom);b.putString("query",query);b.putBoolean("previewTv",previewTv);}
    @Override public void onConfigurationChanged(Configuration c){super.onConfigurationChanged(c);render(false);}
    private LinearLayout column(){LinearLayout l=new LinearLayout(this);l.setOrientation(LinearLayout.VERTICAL);return l;}
    private LinearLayout line(){LinearLayout l=new LinearLayout(this);l.setOrientation(LinearLayout.HORIZONTAL);l.setGravity(Gravity.CENTER_VERTICAL);return l;}
    private TextView text(String s,int size,int color,boolean bold){TextView t=new TextView(this);t.setText(s);t.setTextColor(color);t.setTextSize(size);t.setIncludeFontPadding(false);t.setTypeface(Typeface.create(bold?"sans-serif-medium":"sans-serif",Typeface.NORMAL));return t;}
    private GradientDrawable shape(int color,int radius,int stroke){GradientDrawable d=new GradientDrawable();d.setColor(color);d.setCornerRadius(dp(radius));if(stroke!=0)d.setStroke(dp(3),stroke);return d;}
    private void pad(View v,int x,int y){v.setPadding(dp(x),dp(y),dp(x),dp(y));}
    private void gap(LinearLayout l,int n){View v=new View(this);l.addView(v,new LinearLayout.LayoutParams(1,dp(n)));}
    private void add(LinearLayout l,View v){l.addView(v,new LinearLayout.LayoutParams(-1,-2));}
    private void focus(View v, int base, int radius){v.setId(View.generateViewId());v.setFocusable(true);v.setClickable(true);v.setBackground(shape(base,radius,0));
        v.setOnFocusChangeListener((w,f)->{w.setBackground(shape(base,radius,f?ACCENT:0));w.setElevation(f?dp(6):0);if(tv){w.animate().scaleX(f?1.035f:1f).scaleY(f?1.035f:1f).setDuration(110).start();}});
    }
    private TextView action(String label, boolean primary, Runnable click){TextView b=text(label, tv?17:15,primary?BG:INK,true);b.setGravity(Gravity.CENTER);pad(b,18,14);b.setMinHeight(dp(48));focus(b,primary?ACCENT:PANEL,12);
        if(primary)b.setOnFocusChangeListener((w,f)->{w.setBackground(shape(ACCENT,12,f?INK:0));w.setElevation(f?dp(6):0);});b.setOnClickListener(v->click.run());return b;}
    private void section(String title){gap(content,20);add(content,text(title,tv?23:21,INK,true));gap(content,12);}
    private void render(boolean focusNav){
        int mode=((UiModeManager)getSystemService(UI_MODE_SERVICE)).getCurrentModeType();tv=previewTv||mode==Configuration.UI_MODE_TYPE_TELEVISION||getPackageManager().hasSystemFeature("android.software.leanback");
        getWindow().getDecorView().setSystemUiVisibility(tv?View.SYSTEM_UI_FLAG_FULLSCREEN|View.SYSTEM_UI_FLAG_HIDE_NAVIGATION|View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY:0);
        rows.clear();navItems.clear();titleCards.clear();firstContent=null;
        root=tv?line():column();root.setBackgroundColor(BG);root.setGravity(Gravity.TOP);root.setClipChildren(false);
        nav=tv?column():line();nav.setBackgroundColor(0xff141e22);nav.setClipChildren(false);pad(nav,tv?12:4,tv?22:8);
        if(tv){TextView brand=text("NEXT",27,ACCENT,true);pad(brand,8,12);add(nav,brand);gap(nav,16);root.addView(nav,new LinearLayout.LayoutParams(dp(166),-1));}
        scroll=new ScrollView(this);scroll.setFillViewport(true);scroll.setClipToPadding(false);scroll.setVerticalScrollBarEnabled(false);
        content=column();content.setClipChildren(false);content.setClipToPadding(false);pad(content,tv?34:18,tv?26:20);scroll.addView(content,new ScrollView.LayoutParams(-1,-2));
        if(tv)root.addView(scroll,new LinearLayout.LayoutParams(0,-1,1));else root.addView(scroll,new LinearLayout.LayoutParams(-1,0,1));
        for(int i=0;i<PAGES.length;i++){final int index=i;TextView b=text(PAGES[i],tv?17:11,i==page?ACCENT:INK,true);b.setGravity(tv?Gravity.CENTER_VERTICAL:Gravity.CENTER);pad(b,tv?14:3,15);focus(b,i==page?0xff25413f:0xff141e22,12);b.setContentDescription(PAGES[i]+(i==page?", selected":""));b.setOnClickListener(v->{page=index;selectedTitle=-1;previousFocus=-1;render(tv);});navItems.add(b);
            LinearLayout.LayoutParams lp=tv?new LinearLayout.LayoutParams(-1,dp(54)):new LinearLayout.LayoutParams(0,dp(52),1);if(tv)lp.bottomMargin=dp(7);nav.addView(b,lp);}
        if(!tv)root.addView(nav,new LinearLayout.LayoutParams(-1,-2));
        if(selectedTitle>=0)detail();else if(page==0)home();else if(page==1)search();else if(page==2)library();else if(page==3)sources();else settings();
        setContentView(root);wireFocus();
        if(tv){View target=focusNav?navItems.get(page):previousFocus>=0?titleCards.get(previousFocus):firstContent;previousFocus=-1;if(target==null)target=navItems.get(page);View finalTarget=target;finalTarget.post(finalTarget::requestFocus);}
    }
    private void row(View... views){ArrayList<View> r=new ArrayList<>(Arrays.asList(views));rows.add(r);if(firstContent==null&&views.length>0)firstContent=views[0];}
    private void wireFocus(){if(!tv)return;
        for(int i=0;i<navItems.size();i++){View v=navItems.get(i);if(i>0)v.setNextFocusUpId(navItems.get(i-1).getId());if(i+1<navItems.size())v.setNextFocusDownId(navItems.get(i+1).getId());if(firstContent!=null)v.setNextFocusRightId(firstContent.getId());}
        for(int i=0;i<rows.size();i++){ArrayList<View> r=rows.get(i);for(int j=0;j<r.size();j++){View v=r.get(j);v.setNextFocusLeftId(j==0?navItems.get(page).getId():r.get(j-1).getId());if(j+1<r.size())v.setNextFocusRightId(r.get(j+1).getId());if(i>0){ArrayList<View> p=rows.get(i-1);v.setNextFocusUpId(p.get(Math.min(j,p.size()-1)).getId());}if(i+1<rows.size()){ArrayList<View> n=rows.get(i+1);v.setNextFocusDownId(n.get(Math.min(j,n.size()-1)).getId());}}}
    }
    private void header(String label,String sub){add(content,text("CLOUDSTREAM  /  NEXT",12,ACCENT,true));gap(content,12);add(content,text(label,tv?35:30,INK,true));gap(content,7);add(content,text(sub,tv?16:14,MUTED,false));gap(content,18);}
    private void home(){header("Find your next story","Your movies and series, in one place.  /  DESIGN PREVIEW");
        Title t=TITLES[0];FrameLayout hero=new FrameLayout(this);hero.setBackground(shape(PANEL,18,0));hero.setClipToOutline(true);hero.addView(new Art(this,t),new FrameLayout.LayoutParams(-1,-1));
        LinearLayout caption=column();pad(caption,24,20);caption.setBackground(new GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT,new int[]{0xee101416,0x15101416}));add(caption,text("FEATURED  /  DEMO",13,ACCENT,true));gap(caption,12);add(caption,text(t.name,tv?36:28,INK,true));gap(caption,8);add(caption,text(t.meta,15,INK,false));gap(caption,12);TextView more=action("View details",true,()->open(0));caption.addView(more,new LinearLayout.LayoutParams(dp(176),-2));FrameLayout.LayoutParams clp=new FrameLayout.LayoutParams(tv?dp(440):-1,-2,Gravity.BOTTOM|Gravity.LEFT);hero.addView(caption,clp);content.addView(hero,new LinearLayout.LayoutParams(-1,dp(tv?270:275)));row(more);
        shelf("Continue watching",new int[]{1,3},true);shelf("Discover more",new int[]{0,2,4,5,1,3},false);
    }
    private void shelf(String title,int[] indices,boolean progress){if(indices.length==0)return;section(title);HorizontalScrollView h=new HorizontalScrollView(this);h.setHorizontalScrollBarEnabled(false);h.setClipToPadding(false);h.setClipChildren(false);LinearLayout strip=line();strip.setClipChildren(false);strip.setClipToPadding(false);pad(strip,5,6);h.addView(strip,new HorizontalScrollView.LayoutParams(-2,-2));ArrayList<View> focusRow=new ArrayList<>();
        for(int ix:indices){Title t=TITLES[ix];LinearLayout card=column();focus(card,PANEL,14);pad(card,5,5);card.setContentDescription(t.name+", "+t.meta);card.setOnClickListener(v->open(ix));Art art=new Art(this,t);art.setBackground(shape(t.dark,10,0));art.setClipToOutline(true);card.addView(art,new LinearLayout.LayoutParams(-1,dp(tv?122:102)));TextView titleView=text(t.name,tv?16:14,INK,true);titleView.setMaxLines(1);titleView.setEllipsize(TextUtils.TruncateAt.END);pad(titleView,7,8);add(card,titleView);if(progress){ProgressBar p=new ProgressBar(this,null,android.R.attr.progressBarStyleHorizontal);p.setProgress(ix==1?42:68);p.setProgressTintList(android.content.res.ColorStateList.valueOf(ACCENT));card.addView(p,new LinearLayout.LayoutParams(-1,dp(4)));}LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(dp(tv?214:171),-2);lp.rightMargin=dp(12);strip.addView(card,lp);focusRow.add(card);if(!titleCards.containsKey(ix))titleCards.put(ix,card);}
        add(content,h);row(focusRow.toArray(new View[0]));
    }
    private void open(int ix){detailFrom=page;selectedTitle=ix;render(false);}
    private void detail(){Title t=TITLES[selectedTitle];header(t.name,t.meta+"   /   FICTIONAL TITLE");Art image=new Art(this,t);image.setBackground(shape(t.dark,18,0));image.setClipToOutline(true);content.addView(image,new LinearLayout.LayoutParams(-1,dp(tv?230:220)));gap(content,18);add(content,text(t.summary,tv?19:16,INK,false));gap(content,18);
        TextView back=action("Back",false,this::leaveDetail);TextView save=action(saved.contains(t.name)?"Remove from library":"Add to library",true,()->{if(!saved.add(t.name))saved.remove(t.name);getPreferences(0).edit().putStringSet("saved",new HashSet<>(saved)).apply();render(false);});LinearLayout actions=line();actions.addView(save,new LinearLayout.LayoutParams(0,-2,1));LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(0,-2,1);lp.leftMargin=dp(10);actions.addView(back,lp);add(content,actions);row(save,back);gap(content,18);add(content,text("Playback and source resolution are outside this design demo.",14,MUTED,false));}
    private void leaveDetail(){previousFocus=selectedTitle;page=detailFrom;selectedTitle=-1;render(false);}
    private void search(){header("Search","Find a title in the sample catalogue.");EditText input=new EditText(this);input.setId(View.generateViewId());input.setTextColor(INK);input.setHintTextColor(MUTED);input.setHint("Movie or series");input.setSingleLine(true);input.setText(query);input.setImeOptions(EditorInfo.IME_ACTION_SEARCH);input.setBackground(shape(PANEL,12,0));pad(input,16,12);input.setOnFocusChangeListener((v,f)->v.setBackground(shape(PANEL,12,f?ACCENT:0)));add(content,input);gap(content,10);Runnable submit=()->{query=input.getText().toString().trim();((InputMethodManager)getSystemService(INPUT_METHOD_SERVICE)).hideSoftInputFromWindow(input.getWindowToken(),0);render(false);};TextView b=action("Search",true,submit);add(content,b);input.setOnEditorActionListener((v,id,event)->{if(id==EditorInfo.IME_ACTION_SEARCH){submit.run();return true;}return false;});row(input);row(b);ArrayList<Integer> found=new ArrayList<>();for(int i=0;i<TITLES.length;i++)if(TITLES[i].name.toLowerCase(Locale.ROOT).contains(query.toLowerCase(Locale.ROOT)))found.add(i);if(found.isEmpty()){section("No matches");add(content,text("Try another title.",16,MUTED,false));}else shelf(query.isEmpty()?"Browse sample titles":"Results",indices(found),false);}
    private static int[] indices(ArrayList<Integer> found){int[] result=new int[found.size()];for(int i=0;i<result.length;i++)result[i]=found.get(i);return result;}
    private void library(){header("Your library","Saved titles on this device. / DESIGN PREVIEW");ArrayList<Integer> found=new ArrayList<>();for(int i=0;i<TITLES.length;i++)if(saved.contains(TITLES[i].name))found.add(i);if(found.isEmpty()){add(content,text("Nothing saved yet.",20,INK,true));gap(content,14);TextView b=action("Browse titles",true,()->{page=0;render(false);});add(content,b);row(b);}else shelf("Watchlist",indices(found),false);}
    private void sources(){header("Sources","Extensions and repositories will keep their existing functionality in the main app.");add(content,text("No providers are loaded in this offline design demo.",18,INK,true));gap(content,16);TextView b=action("Back to home",false,()->{page=0;render(false);});add(content,b);row(b);}
    private void settings(){header("Settings","Design preview controls");TextView b=action(previewTv?"Use device layout":"Preview TV layout",false,()->{previewTv=!previewTv;setRequestedOrientation(previewTv?android.content.pm.ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE:android.content.pm.ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED);render(false);});add(content,b);row(b);gap(content,14);add(content,text("Version 0.1 / Offline UI demo\nNo network, accounts, playback or external services.",16,MUTED,false));}
    @Override public void onBackPressed(){if(selectedTitle>=0){leaveDetail();return;}if(page!=0){page=0;render(false);return;}if(tv&&!navItems.get(0).hasFocus()){navItems.get(0).requestFocus();return;}super.onBackPressed();}
    private static final class Art extends View {
        private final Title t;private final Paint p=new Paint(Paint.ANTI_ALIAS_FLAG);
        Art(Context c,Title title){super(c);t=title;setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);}
        @Override protected void onDraw(Canvas c){float w=getWidth(),h=getHeight();p.setShader(new LinearGradient(0,0,w,h,new int[]{t.dark,t.light,0xff101416},new float[]{0,.57f,1},Shader.TileMode.CLAMP));c.drawRect(0,0,w,h,p);p.setShader(null);p.setColor(t.light);c.drawCircle(w*(.7f-.05f*(t.art%3)),h*.31f,h*.18f,p);p.setColor(0x99505a68);Path far=new Path();far.moveTo(0,h*.79f);for(int i=0;i<=7;i++)far.lineTo(w*i/7,h*(.42f+.08f*((i+t.art)%4)));far.lineTo(w,h);far.lineTo(0,h);far.close();c.drawPath(far,p);p.setColor(0xcc101416);Path near=new Path();near.moveTo(0,h*.81f);for(int i=0;i<=6;i++)near.lineTo(w*i/6,h*(.66f+.06f*((i*3+t.art)%4)));near.lineTo(w,h);near.lineTo(0,h);near.close();c.drawPath(near,p);}
    }
}
