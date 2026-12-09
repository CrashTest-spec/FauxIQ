package au.local.foxtellive;

import android.app.*;
import android.os.*;
import android.content.*;
import android.graphics.*;
import android.graphics.drawable.*;
import android.text.InputType;
import android.view.*;
import android.widget.*;
import android.net.Uri;
import androidx.media3.common.*;
import androidx.media3.datasource.*;
import androidx.media3.exoplayer.*;
import androidx.media3.ui.PlayerView;
import java.util.*;
import java.util.concurrent.*;
import java.text.SimpleDateFormat;
import java.time.Instant;
import org.json.*;

public class MainActivity extends Activity {
    private final ExecutorService network=Executors.newSingleThreadExecutor(), pictures=Executors.newFixedThreadPool(3);
    private final Handler ui=new Handler(Looper.getMainLooper());
    private final Deque<Runnable> history=new ArrayDeque<>();
    private final List<TvItem> liveChannels=new ArrayList<>();
    private final Map<String,List<RailEntry>> catalogueCache=new ConcurrentHashMap<>();
    private final Map<String,Long> catalogueTimes=new ConcurrentHashMap<>();
    private final android.util.LruCache<String,Bitmap> imageCache=new android.util.LruCache<String,Bitmap>(16*1024*1024){@Override protected int sizeOf(String key,Bitmap value){return value.getByteCount();}};
    private Provider binge,kayo;
    private Freeview freeview=new Freeview();
    private android.content.SharedPreferences prefs;
    private LinearLayout root,body,nav;
    private TextView heading,status,tuning;
    private FrameLayout frame;
    private ExoPlayer player;
    private PlayerView playerView;
    private LinearLayout channelDrawer;
    private LinearLayout playerActions;
    private TextView playerClock;
    private long lineupLoadedAt;
    private Playback playback;
    private TvItem current;
    private Runnable page;
    private String screen="",digits="",playingFreeviewStream="";
    private int generation=0;
    private boolean destroyed=false;
    private static final int BG=Color.rgb(8,14,18),FG=Color.rgb(249,250,250),ACCENT=Color.rgb(255,68,40),MUTED=Color.rgb(158,162,164);
    interface Work<T>{T run() throws Exception;}
    interface Done<T>{void run(T result);}

    @Override public void onCreate(Bundle saved){super.onCreate(saved);getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);getWindow().getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_FULLSCREEN|View.SYSTEM_UI_FLAG_HIDE_NAVIGATION|View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY);
        prefs=getSharedPreferences("settings",MODE_PRIVATE);TokenStore store=new TokenStore(this);binge=new Provider("BINGE",store);kayo=new Provider("KAYO",store);
        if(binge.signedIn()||kayo.signedIn())showLive(false);else showAccounts(false);
        ui.postDelayed(tick,30000);
    }
    private int dp(int n){return (int)(n*getResources().getDisplayMetrics().density);}
    private TextView text(String value,int size,int color){TextView v=new TextView(this);v.setText(value);v.setTextSize(size);v.setTextColor(color);v.setPadding(dp(8),dp(5),dp(8),dp(5));return v;}
    private android.graphics.drawable.Drawable buttonBackground(){StateListDrawable states=new StateListDrawable();GradientDrawable focused=new GradientDrawable();focused.setColor(Color.rgb(64,41,38));focused.setCornerRadius(dp(8));focused.setStroke(dp(2),ACCENT);GradientDrawable normal=new GradientDrawable();normal.setColor(Color.rgb(29,31,41));normal.setCornerRadius(dp(8));states.addState(new int[]{android.R.attr.state_focused},focused);states.addState(new int[]{android.R.attr.state_pressed},focused);states.addState(new int[]{},normal);return states;}
    private Button button(String label,Runnable action){Button b=new Button(this);b.setText(label);b.setTextColor(FG);b.setTextSize(15);b.setAllCaps(false);b.setBackground(buttonBackground());b.setPadding(dp(16),dp(8),dp(16),dp(8));b.setFocusable(true);LinearLayout.LayoutParams p=new LinearLayout.LayoutParams(-2,dp(50));p.setMargins(dp(4),dp(4),dp(4),dp(4));b.setLayoutParams(p);b.setOnClickListener(v->action.run());return b;}
    private void go(Runnable next,boolean push){if(push&&page!=null)history.push(page);page=next;next.run();}
    private void shell(String title,String key){generation++;screen=key;frame=new FrameLayout(this);frame.setBackgroundColor(BG);
        LinearLayout layout=new LinearLayout(this);layout.setOrientation(LinearLayout.VERTICAL);frame.addView(layout,new FrameLayout.LayoutParams(-1,-1));
        HorizontalScrollView navigation=new HorizontalScrollView(this);navigation.setHorizontalScrollBarEnabled(false);nav=new LinearLayout(this);nav.setGravity(Gravity.CENTER_VERTICAL);nav.setPadding(dp(18),dp(6),dp(18),dp(6));nav.setBackgroundColor(BG);navigation.addView(nav);layout.addView(navigation,new LinearLayout.LayoutParams(-1,dp(64)));
        ImageView logo=new ImageView(this);logo.setImageResource(R.drawable.fauxiq_wordmark);logo.setScaleType(ImageView.ScaleType.FIT_CENTER);nav.addView(logo,new LinearLayout.LayoutParams(dp(140),dp(36)));View gap=new View(this);nav.addView(gap,new LinearLayout.LayoutParams(dp(20),1));
        navButton("Live TV",()->showLive(false),key.equals("live"));navButton("Movies",()->showCategory("Movies",false),title.equals("Movies"));navButton("TV Shows",()->showCategory("TV",false),title.equals("TV"));navButton("Sport",()->showCategory("Sport",false),title.equals("Sport"));navButton("Search",()->searchDialog(),false);navButton("Accounts",()->showAccounts(false),key.equals("accounts"));
        root=new LinearLayout(this);root.setOrientation(LinearLayout.VERTICAL);root.setPadding(dp(26),dp(8),dp(26),dp(12));layout.addView(root,new LinearLayout.LayoutParams(-1,0,1));
        LinearLayout top=new LinearLayout(this);top.setGravity(Gravity.CENTER_VERTICAL);heading=text(title,22,FG);heading.setTypeface(null,Typeface.BOLD);top.addView(heading,new LinearLayout.LayoutParams(0,-2,1));TextView clock=text(new SimpleDateFormat("EEE h:mm a",Locale.getDefault()).format(new Date()),14,MUTED);top.addView(clock);root.addView(top);
        status=text("",13,MUTED);status.setMinHeight(dp(20));status.addTextChangedListener(new android.text.TextWatcher(){public void beforeTextChanged(CharSequence s,int start,int count,int after){}public void onTextChanged(CharSequence s,int start,int before,int count){status.setVisibility(s.length()==0?View.GONE:View.VISIBLE);}public void afterTextChanged(android.text.Editable s){}});status.setVisibility(View.GONE);root.addView(status);ScrollView scroll=new ScrollView(this);scroll.setClipToPadding(false);scroll.setFillViewport(true);body=new LinearLayout(this);body.setOrientation(LinearLayout.VERTICAL);body.setPadding(dp(2),dp(8),dp(2),dp(20));scroll.addView(body);root.addView(scroll,new LinearLayout.LayoutParams(-1,0,1));setContentView(frame);
    }
    private void navButton(String label,Runnable action,boolean selected){Button b=button(label,action);b.setGravity(Gravity.CENTER);b.setSingleLine(true);b.setTextSize(14);b.setMinWidth(0);b.setMinimumWidth(0);b.setPadding(dp(14),0,dp(14),0);b.setTextColor(selected?ACCENT:FG);b.setBackground(navBackground(selected));b.setLayoutParams(new LinearLayout.LayoutParams(-2,dp(42)));nav.addView(b);}
    private android.graphics.drawable.Drawable navBackground(boolean selected){StateListDrawable states=new StateListDrawable();GradientDrawable focused=new GradientDrawable();focused.setColor(0xff28343d);focused.setCornerRadius(dp(4));focused.setStroke(dp(2),FG);states.addState(new int[]{android.R.attr.state_focused},focused);GradientDrawable normal=new GradientDrawable();normal.setColor(selected?0xff202c33:BG);normal.setCornerRadius(dp(4));states.addState(new int[]{},normal);return states;}
    private <T> void task(Work<T> work,Done<T> done){int expected=generation;status.setText("Loading…");network.execute(()->{try{T result=work.run();ui.post(()->{if(!destroyed&&expected==generation){status.setText("");done.run(result);}});}catch(Exception error){ui.post(()->{if(!destroyed&&expected==generation)status.setText(message(error));});}});}
    private String message(Exception error){String m=error.getMessage();return m==null?error.getClass().getSimpleName():m;}
    private void note(String value){body.addView(text(value,16,MUTED));}
    private void focusFirst(){ui.post(()->{List<View> targets=body.getFocusables(View.FOCUS_FORWARD);if(!targets.isEmpty())targets.get(0).requestFocus();});}

    private void showAccounts(boolean push){go(()->{shell("Accounts & Region","accounts");
        note("One login. Both services. Get the most out of FauxIQ with active Binge AND Kayo subscriptions. The same email and password will be used to sign in to both. Freeview does not require a subscription.");
        note("Unofficial personal player. Sign-in is sent directly to the selected provider over HTTPS. Passwords are never saved. Account tokens are encrypted on this TV.");
        body.addView(text("Binge · "+(binge.signedIn()?"Connected":"Not connected"),20,FG));
        body.addView(text("Kayo · "+(kayo.signedIn()?"Connected":"Not connected"),20,FG));
        body.addView(button(binge.signedIn()||kayo.signedIn()?"Update shared login":"Sign in to Binge & Kayo",()->loginDialog()));
        if(binge.signedIn()||kayo.signedIn())body.addView(button("Sign out of both services",()->new AlertDialog.Builder(this).setTitle("Sign out?").setMessage("Remove both saved accounts from this TV?").setPositiveButton("Sign out",(d,w)->{stopPlayback();binge.logout();kayo.logout();liveChannels.clear();showAccounts(false);}).setNegativeButton("Cancel",null).show()));
        body.addView(text("Freeview region · "+region(),20,FG));body.addView(button("Change Freeview region",()->regionDialog()));body.addView(button("Watch Live TV",()->showLive(true)));focusFirst();
    },push);}
    private String region(){return prefs.getString("region","Melbourne");}
    private void regionDialog(){int currentIndex=Arrays.asList(Freeview.REGIONS).indexOf(region());new AlertDialog.Builder(this).setTitle("Freeview broadcast region").setSingleChoiceItems(Freeview.REGIONS,currentIndex,(dialog,index)->{prefs.edit().putString("region",Freeview.REGIONS[index]).apply();freeview=new Freeview();liveChannels.clear();dialog.dismiss();showLive(true);}).setNegativeButton("Cancel",null).show();}
    private void loginDialog(){LinearLayout form=new LinearLayout(this);form.setOrientation(LinearLayout.VERTICAL);form.setPadding(dp(25),dp(15),dp(25),dp(10));form.addView(text("For the complete experience, both subscriptions are needed. Enter your shared credentials once; each service will confirm its own access.",15,MUTED));EditText email=new EditText(this);email.setHint("Email address");email.setSingleLine();email.setInputType(InputType.TYPE_CLASS_TEXT|InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS);form.addView(email);EditText password=new EditText(this);password.setHint("Password");password.setSingleLine();password.setInputType(InputType.TYPE_CLASS_TEXT|InputType.TYPE_TEXT_VARIATION_PASSWORD);form.addView(password);
        AlertDialog dialog=new AlertDialog.Builder(this).setTitle("Sign in to Binge & Kayo").setView(form).setPositiveButton("Sign in",null).setNegativeButton("Cancel",null).create();dialog.setOnShowListener(d->dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v->{String e=email.getText().toString().trim(),p=password.getText().toString();if(e.isEmpty()||p.isEmpty()){email.setError("Enter your email and password");return;}password.setText("");dialog.dismiss();task(()->{List<String> results=new ArrayList<>();for(Provider provider:Arrays.asList(binge,kayo))try{provider.login(e,p);results.add(provider.brand+": connected");}catch(Exception error){results.add(provider.brand+": "+message(error));}return String.join("\n",results);},result->{liveChannels.clear();catalogueCache.clear();showAccounts(false);new AlertDialog.Builder(this).setTitle("Account results").setMessage(result).setPositiveButton("Continue",null).show();});}));dialog.show();email.requestFocus();}

    private void showLive(boolean push){go(()->{shell("Live TV · "+region(),"live");task(()->{
        if(!liveChannels.isEmpty()&&System.currentTimeMillis()-lineupLoadedAt<300000)return new LiveResult(new ArrayList<>(liveChannels),"");
        List<TvItem> all=new ArrayList<>();List<String> warnings=new ArrayList<>();
        try{all.addAll(freeview.load(region()));if(!freeview.guideWarning.isEmpty())warnings.add(freeview.guideWarning);}catch(Exception e){warnings.add("Freeview: "+message(e));}
        for(Provider p:Arrays.asList(binge,kayo))if(p.signedIn())try{all.addAll(p.channels());}catch(Exception e){warnings.add(p.brand+": "+message(e));}
        Set<String> seen=new HashSet<>();all.removeIf(item->{String name=item.name.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]","");if(name.equals("foxsportsnews")||name.equals("racingcom")||name.equals("tvsn")||name.equals("tvsnshopping")){String k=name.startsWith("tvsn")?"tvsn":name;return !seen.add(k);}return false;});
        all.sort(Comparator.comparingInt((TvItem i)->i.number>0?i.number:9999).thenComparing(i->i.name));
        liveChannels.clear();liveChannels.addAll(all);lineupLoadedAt=System.currentTimeMillis();return new LiveResult(all,String.join("\n",warnings));
        },result->{status.setText(result.warning);LinearLayout columns=new LinearLayout(this);columns.addView(text("CHANNEL",12,MUTED),new LinearLayout.LayoutParams(dp(215),-2));columns.addView(text("NOW",12,ACCENT),new LinearLayout.LayoutParams(0,-2,1));columns.addView(text("NEXT",12,MUTED),new LinearLayout.LayoutParams(0,-2,1));body.addView(columns);for(TvItem item:result.items)addItem(item,()->play(item));focusFirst();});
    },push);}
    static class LiveResult{List<TvItem> items;String warning;LiveResult(List<TvItem> i,String w){items=i;warning=w;}}
    private String programmeText(TvItem item){long now=System.currentTimeMillis();for(Programme p:item.programmes)if(p.start<=now&&p.end>now)return p.title+(p.description.isEmpty()?"":"\n"+p.description);return item.live?"No current programme details available.":item.description;}
    private void addItem(TvItem item,Runnable click){LinearLayout row=new LinearLayout(this);row.setOrientation(LinearLayout.HORIZONTAL);row.setGravity(Gravity.CENTER_VERTICAL);row.setPadding(dp(12),dp(10),dp(12),dp(10));row.setBackground(buttonBackground());row.setFocusable(true);row.setClickable(true);row.setOnClickListener(v->click.run());LinearLayout.LayoutParams rp=new LinearLayout.LayoutParams(-1,-2);rp.setMargins(0,dp(4),0,dp(4));row.setLayoutParams(rp);
        if(item.live){addLiveRow(item,click);return;}
        row.setOnLongClickListener(v->{showInfo(item);return true;});
        ImageView image=new ImageView(this);image.setScaleType(ImageView.ScaleType.FIT_CENTER);row.addView(image,new LinearLayout.LayoutParams(dp(110),dp(65)));loadImage(image,item.freeview()?Freeview.logo(item):item.image);
        LinearLayout labels=new LinearLayout(this);labels.setOrientation(LinearLayout.VERTICAL);String number=item.live&&item.number>0?item.number+"  ":"";labels.addView(text(number+item.name,19,FG));String detail=item.live?programmeText(item):item.description;if(!detail.isEmpty()){TextView desc=text(detail,14,MUTED);desc.setMaxLines(3);labels.addView(desc);}row.addView(labels,new LinearLayout.LayoutParams(0,-2,1));body.addView(row);
    }
    private void loadImage(ImageView view,String url){if(url==null||url.isEmpty())return;view.setTag(url);Bitmap cached=imageCache.get(url);if(cached!=null){view.setImageBitmap(cached);return;}int expected=generation;pictures.execute(()->{if(destroyed||expected!=generation)return;try{byte[] data=Provider.bytes(url,"GET",Collections.emptyMap(),null);BitmapFactory.Options options=new BitmapFactory.Options();options.inJustDecodeBounds=true;BitmapFactory.decodeByteArray(data,0,data.length,options);options.inSampleSize=1;while(options.outWidth/options.inSampleSize>960||options.outHeight/options.inSampleSize>640)options.inSampleSize*=2;options.inJustDecodeBounds=false;Bitmap bitmap=BitmapFactory.decodeByteArray(data,0,data.length,options);if(bitmap!=null){imageCache.put(url,bitmap);ui.post(()->{if(!destroyed&&expected==generation&&url.equals(view.getTag()))view.setImageBitmap(bitmap);});}}catch(Exception ignored){}});}

    private void addLiveRow(TvItem item,Runnable click){LinearLayout row=new LinearLayout(this);row.setGravity(Gravity.CENTER_VERTICAL);row.setPadding(dp(5),dp(4),dp(9),dp(4));row.setBackground(buttonBackground());row.setFocusable(true);row.setClickable(true);row.setOnClickListener(v->click.run());row.setOnLongClickListener(v->{showInfo(item);return true;});LinearLayout.LayoutParams rp=new LinearLayout.LayoutParams(-1,dp(64));rp.setMargins(0,dp(3),0,dp(3));row.setLayoutParams(rp);
        LinearLayout channel=new LinearLayout(this);channel.setGravity(Gravity.CENTER_VERTICAL);TextView number=text(item.number>0?String.valueOf(item.number):"—",16,ACCENT);channel.addView(number,new LinearLayout.LayoutParams(dp(44),-2));ImageView logo=new ImageView(this);logo.setScaleType(ImageView.ScaleType.FIT_CENTER);channel.addView(logo,new LinearLayout.LayoutParams(dp(53),dp(42)));loadImage(logo,item.freeview()?Freeview.logo(item):item.image);TextView name=text(item.name,14,FG);name.setMaxLines(2);channel.addView(name,new LinearLayout.LayoutParams(0,-2,1));row.addView(channel,new LinearLayout.LayoutParams(dp(210),-1));
        long now=System.currentTimeMillis();Programme present=null,next=null;for(Programme p:item.programmes){if(p.start<=now&&p.end>now)present=p;else if(p.start>now){next=p;break;}}
        row.addView(programmeCell(present,now,true),new LinearLayout.LayoutParams(0,-1,1));row.addView(programmeCell(next,now,false),new LinearLayout.LayoutParams(0,-1,1));body.addView(row);
    }
    private LinearLayout programmeCell(Programme p,long now,boolean current){LinearLayout cell=new LinearLayout(this);cell.setOrientation(LinearLayout.VERTICAL);cell.setGravity(Gravity.CENTER_VERTICAL);cell.setPadding(dp(7),0,dp(6),0);TextView title=text(p==null?"No programme information":p.title,15,p==null?MUTED:FG);title.setMaxLines(1);title.setEllipsize(android.text.TextUtils.TruncateAt.END);title.setPadding(dp(8),dp(1),dp(8),dp(1));cell.addView(title,new LinearLayout.LayoutParams(-1,-2));if(p!=null){SimpleDateFormat time=new SimpleDateFormat("h:mm a",Locale.getDefault());cell.addView(text(time.format(new Date(p.start))+" – "+time.format(new Date(p.end)),11,MUTED));if(current){ProgressBar progress=new ProgressBar(this,null,android.R.attr.progressBarStyleHorizontal);progress.setProgressTintList(android.content.res.ColorStateList.valueOf(ACCENT));progress.setMax(1000);progress.setProgress((int)Math.max(0,Math.min(1000,1000*(now-p.start)/Math.max(1,p.end-p.start))));cell.addView(progress,new LinearLayout.LayoutParams(-1,dp(3)));}}return cell;}

private LinearLayout vodCard(TvItem item,int width){LinearLayout card=new LinearLayout(this);card.setOrientation(LinearLayout.VERTICAL);card.setPadding(dp(6),dp(6),dp(6),dp(8));card.setBackground(buttonBackground());card.setFocusable(true);card.setClickable(true);card.setOnClickListener(v->openItem(item));card.setOnLongClickListener(v->{showInfo(item);return true;});LinearLayout.LayoutParams cp=new LinearLayout.LayoutParams(dp(width),-2);cp.setMargins(dp(4),dp(4),dp(4),dp(8));card.setLayoutParams(cp);ImageView image=new ImageView(this);image.setScaleType(ImageView.ScaleType.CENTER_CROP);card.addView(image,new LinearLayout.LayoutParams(-1,dp((width-12)*9/16)));loadImage(image,item.image);TextView title=text(item.name,15,FG);title.setMaxLines(2);title.setMinHeight(dp(48));card.addView(title);return card;}
    private void vodGrid(List<TvItem> items){int available=(int)(getResources().getDisplayMetrics().widthPixels/getResources().getDisplayMetrics().density)-60;int columns=Math.max(2,Math.min(5,available/180));int width=Math.max(145,available/columns-10);LinearLayout row=null;for(int i=0;i<items.size();i++){if(i%columns==0){row=new LinearLayout(this);body.addView(row);}row.addView(vodCard(items.get(i),width));}}
    private String resumeKey(TvItem item){return "resume:"+(item.provider==null?"freeview":item.provider.brand)+":"+item.asset;}
    private void saveResume(){if(player==null||current==null||current.live)return;long position=player.getCurrentPosition(),duration=player.getDuration();if(position<10000||(duration>0&&position>=duration-30000))prefs.edit().remove(resumeKey(current)).apply();else prefs.edit().putLong(resumeKey(current),position).apply();}
    private void chooseSpeed(){String[] labels={"0.75×","Normal","1.25×","1.5×","2×"};float[] speeds={0.75f,1f,1.25f,1.5f,2f};new AlertDialog.Builder(this).setTitle("Playback speed").setItems(labels,(d,index)->{if(player!=null)player.setPlaybackSpeed(speeds[index]);}).show();}
    private void detailBanner(TvItem item){LinearLayout banner=new LinearLayout(this);banner.setGravity(Gravity.CENTER_VERTICAL);ImageView image=new ImageView(this);image.setScaleType(ImageView.ScaleType.CENTER_CROP);banner.addView(image,new LinearLayout.LayoutParams(dp(300),dp(169)));loadImage(image,item.image);TextView description=text(item.description,16,FG);description.setMaxLines(7);banner.addView(description,new LinearLayout.LayoutParams(0,dp(180),1));body.addView(banner);}
    private void feature(TvItem item,boolean playable){FrameLayout hero=new FrameLayout(this);ImageView artwork=new ImageView(this);artwork.setScaleType(ImageView.ScaleType.CENTER_CROP);hero.addView(artwork,new FrameLayout.LayoutParams(-1,-1));loadImage(artwork,item.image);View shade=new View(this);shade.setBackground(new GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT,new int[]{0xfa080e12,0xc0080e12,0x30080e12}));hero.addView(shade,new FrameLayout.LayoutParams(-1,-1));LinearLayout labels=new LinearLayout(this);labels.setOrientation(LinearLayout.VERTICAL);labels.setGravity(Gravity.CENTER_VERTICAL);labels.setPadding(dp(22),dp(16),dp(18),dp(16));TextView name=text(item.name,30,FG);name.setTypeface(null,Typeface.BOLD);name.setMaxLines(2);labels.addView(name);TextView description=text(item.description,15,FG);description.setMaxLines(3);labels.addView(description);LinearLayout actions=new LinearLayout(this);if(playable){long resume=prefs.getLong(resumeKey(item),0);actions.addView(button(resume>0?"Resume  ›":"Play  ›",()->play(item)));if(resume>0)actions.addView(button("Start again",()->{prefs.edit().remove(resumeKey(item)).apply();play(item);}));}else actions.addView(button("Explore  ›",()->openItem(item)));labels.addView(actions);FrameLayout.LayoutParams lp=new FrameLayout.LayoutParams(dp(510),-1,Gravity.LEFT);hero.addView(labels,lp);LinearLayout.LayoutParams hp=new LinearLayout.LayoutParams(-1,dp(260));hp.setMargins(0,0,0,dp(18));body.addView(hero,hp);}
    private void showTitle(TvItem item){go(()->{shell(item.name,"vod");((View)heading.getParent()).setVisibility(View.GONE);feature(item,true);focusFirst();},true);}
    private void appendShelves(List<RailEntry> rows,int start){int end=Math.min(start+4,rows.size());for(int i=start;i<end;i++)shelf(rows.get(i));if(end<rows.size()){Button more=button("More collections  ↓",()->{});more.setOnClickListener(v->{body.removeView(more);appendShelves(rows,end);});body.addView(more);}}
    private void shelf(RailEntry entry){LinearLayout title=new LinearLayout(this);title.setGravity(Gravity.CENTER_VERTICAL);TextView label=text(entry.title,21,FG);label.setTypeface(null,Typeface.BOLD);title.addView(label,new LinearLayout.LayoutParams(0,-2,1));title.addView(button("View all  ›",()->showRail(entry,true)));body.addView(title);HorizontalScrollView scroll=new HorizontalScrollView(this);scroll.setHorizontalScrollBarEnabled(false);scroll.setClipToPadding(false);LinearLayout cards=new LinearLayout(this);for(int i=0;i<Math.min(8,entry.items.size());i++)cards.addView(vodCard(entry.items.get(i),210));scroll.addView(cards);body.addView(scroll);}

    private void showInfo(TvItem item){StringBuilder details=new StringBuilder();long now=System.currentTimeMillis();SimpleDateFormat time=new SimpleDateFormat("EEE h:mm a",Locale.getDefault());int count=0;for(Programme p:item.programmes)if(p.end>now&&count++<8){details.append(time.format(new Date(p.start))).append(" · ").append(p.title).append("\n");if(!p.description.isEmpty())details.append(p.description).append("\n");details.append("\n");}if(details.length()==0)details.append(item.description.isEmpty()?"No programme details available.":item.description);new AlertDialog.Builder(this).setTitle(item.name).setMessage(details.toString()).setPositiveButton("Close",null).show();}

    @Override public boolean onKeyDown(int keyCode,KeyEvent event){if(keyCode==KeyEvent.KEYCODE_INFO&&current!=null){showInfo(current);return true;}return super.onKeyDown(keyCode,event);}

    private void showCategory(String category,boolean push){go(()->{shell(category,"vod");task(()->{
        List<RailEntry> rows=new ArrayList<>();List<String> errors=new ArrayList<>();for(Provider p:category.equals("Sport")?Collections.singletonList(kayo):Arrays.asList(binge,kayo)){if(!p.signedIn())continue;try{String group=category.equals("Movies")?"Movie":category.equals("TV")?"Show":"Home";String params="PageType:"+group+";ContentType:None";rows.addAll(resolveRails(p,group,params,false));}catch(Exception error){errors.add(p.brand+": "+message(error));}}if(rows.isEmpty()&&!errors.isEmpty())throw new java.io.IOException(String.join("\n",errors));return rows;
        },rows->{if(rows.isEmpty())note("No catalogue found here. Sign in under Accounts, or try Sport for Kayo.");if(!rows.isEmpty()&&!rows.get(0).items.isEmpty())feature(rows.get(0).items.get(0),false);appendShelves(rows,0);focusFirst();});
    },push);}
    private static String friendly(String s){return s.replaceAll("([a-z])([A-Z])","$1 $2");}
    static class RailEntry{Provider provider;String id,params,service,title="";List<TvItem> items=new ArrayList<>();RailEntry(Provider p,String i,String pa,String s){provider=p;id=i;params=pa;service=s;}}
    private RailEntry resolveRail(RailEntry entry) throws Exception {JSONObject data=entry.provider.rail(entry.id,entry.params,entry.service);if("Hero".equalsIgnoreCase(Provider.string(data,"Type")))return null;entry.items=entry.provider.tiles(data);entry.items.removeIf(item->item.name.isEmpty()||(item.asset.isEmpty()&&item.nav.isEmpty()));if(entry.items.isEmpty())return null;String title=Provider.string(data,"Title");if(entry.id.equals("Episodes")||entry.id.equals("Seasons"))title=entry.id;entry.title=title.isEmpty()?"Browse "+entry.provider.brand:title;return entry;}
    private List<RailEntry> resolveRails(Provider provider,String group,String params,boolean episodes) throws Exception {
        String cacheKey=provider.brand+"|"+group+"|"+params+"|"+episodes;List<RailEntry> cached=catalogueCache.get(cacheKey);if(cached!=null&&System.currentTimeMillis()-catalogueTimes.getOrDefault(cacheKey,0L)<300000)return cached;
        JSONArray metadata=provider.rails(group,params);List<RailEntry> requests=new ArrayList<>();if(episodes)requests.add(new RailEntry(provider,"Episodes",params,"RulesetRail"));
        for(int i=0;i<metadata.length();i++){JSONObject row=metadata.getJSONObject(i);String id=Provider.string(row,"Id");if(id.isEmpty()||id.toLowerCase(Locale.ROOT).contains("continuewatching")||id.equalsIgnoreCase("Hero")||(episodes&&id.equalsIgnoreCase("Episodes")))continue;String railParams=Provider.string(row,"Params"),service=Provider.string(row,"Service");requests.add(new RailEntry(provider,id,railParams.isEmpty()?params:railParams,service.isEmpty()?"Rail":service));}
        ExecutorService workers=Executors.newFixedThreadPool(4);List<Future<RailEntry>> pending=new ArrayList<>();for(RailEntry entry:requests)pending.add(workers.submit(()->resolveRail(entry)));workers.shutdown();List<RailEntry> resolved=new ArrayList<>();String lastError="";
        for(Future<RailEntry> result:pending)try{RailEntry entry=result.get();if(entry!=null)resolved.add(entry);}catch(Exception error){lastError=error.getCause()==null?message(error):String.valueOf(error.getCause().getMessage());}
        if(resolved.isEmpty()&&!lastError.isEmpty())throw new java.io.IOException("Could not load "+provider.brand+" collections: "+lastError);
        catalogueCache.put(cacheKey,resolved);catalogueTimes.put(cacheKey,System.currentTimeMillis());return resolved;
    }
    private void showRail(RailEntry entry,boolean push){go(()->{shell(entry.title.isEmpty()?"Browse titles":entry.title,"vod");task(()->{if(!entry.items.isEmpty())return entry.items;RailEntry resolved=resolveRail(entry);return resolved==null?new ArrayList<TvItem>():resolved.items;},items->{if(items.isEmpty())note("This collection is no longer available. Return to the catalogue to refresh it.");vodGrid(items);focusFirst();});},push);}
    private void openItem(TvItem item){boolean playable=Arrays.asList("Movie","Episode","Live","CatchUp","Video","Highlights","OnDemand","Condensed","Replay","Trailer").contains(item.type);if(!item.nav.isEmpty()&&!playable){showDetail(item,true);return;}if(item.asset.isEmpty()){status.setText("This item is not playable yet.");return;}if(item.live)play(item);else showTitle(item);}
    private void showDetail(TvItem item,boolean push){go(()->{shell(item.name,"vod");detailBanner(item);String group="";for(String part:item.nav.split(";"))if(part.startsWith("PageType:"))group=part.substring(9);final String selectedGroup=group.isEmpty()?"ShowDetail":group;
        task(()->resolveRails(item.provider,selectedGroup,item.nav,item.nav.contains("ContentType:Season")),rows->{for(RailEntry r:rows){body.addView(text(r.title,21,FG));vodGrid(r.items);}if(rows.isEmpty())note("No seasons or episodes currently returned by the service.");focusFirst();});
    },push);}
    private void searchDialog(){EditText input=new EditText(this);input.setSingleLine();input.setHint("Search both services");new AlertDialog.Builder(this).setTitle("Search Movies, TV & Sport").setView(input).setPositiveButton("Search",(d,w)->showSearch(input.getText().toString().trim())).setNegativeButton("Cancel",null).show();}
    private void showSearch(String query){if(query.isEmpty())return;go(()->{shell("Search · "+query,"vod");task(()->{List<TvItem> found=new ArrayList<>();for(Provider p:Arrays.asList(binge,kayo))if(p.signedIn()){p.refresh();JSONObject data=p.call(Provider.url("https://search.discovery.indazn.com/v1/search","searchTerm",query,"langCode","en","country","au","openBrowse","false","brand",p.brand.toLowerCase(Locale.ROOT)),"GET",null,true);JSONArray results=data.optJSONArray("Results");if(results!=null)for(int i=0;i<results.length();i++)found.addAll(p.tiles(results.getJSONObject(i)));}return found;},items->{vodGrid(items);if(items.isEmpty())note("No matching titles returned.");focusFirst();});},true);}

    private void play(TvItem item){stopPlayback();shell("Opening "+item.name,"preparing");note("Connecting to "+(item.freeview()?"Freeview":item.provider.brand)+"…");task(()->{
        if(item.freeview()){Playback p=new Playback();p.manifest=Freeview.stream(item);return p;}return item.provider.playback(item.asset);
        },p->{current=item;playback=p;startPlayer(item,p);});}
    private void startPlayer(TvItem item,Playback p){generation++;screen="player";channelDrawer=null;frame=new FrameLayout(this);frame.setBackgroundColor(Color.BLACK);playerView=new PlayerView(this);playerView.setKeepScreenOn(true);playerView.setShowBuffering(PlayerView.SHOW_BUFFERING_ALWAYS);playerView.setControllerAutoShow(true);playerView.setControllerShowTimeoutMs(5000);playerView.setShowFastForwardButton(!item.live);playerView.setShowRewindButton(!item.live);playerView.setShowNextButton(false);playerView.setShowPreviousButton(false);frame.addView(playerView,new FrameLayout.LayoutParams(-1,-1));
        LinearLayout top=new LinearLayout(this);top.setOrientation(LinearLayout.VERTICAL);top.setPadding(dp(24),dp(16),dp(24),dp(10));top.setBackground(new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,new int[]{0xee101116,0x00101116}));LinearLayout titleRow=new LinearLayout(this);ImageView logo=new ImageView(this);logo.setScaleType(ImageView.ScaleType.FIT_CENTER);titleRow.addView(logo,new LinearLayout.LayoutParams(dp(65),dp(45)));loadImage(logo,item.freeview()?Freeview.logo(item):item.image);TextView title=text((item.number>0?item.number+"  ":"")+item.name,24,FG);title.setTypeface(null,Typeface.BOLD);titleRow.addView(title,new LinearLayout.LayoutParams(0,-2,1));playerClock=text(new SimpleDateFormat("h:mm a",Locale.getDefault()).format(new Date()),15,FG);titleRow.addView(playerClock);top.addView(titleRow);TextView now=text(programmeText(item),15,FG);now.setMaxLines(2);top.addView(now);FrameLayout.LayoutParams tp=new FrameLayout.LayoutParams(-1,-2,Gravity.TOP);frame.addView(top,tp);
        playerActions=new LinearLayout(this);playerActions.setGravity(Gravity.CENTER_VERTICAL);playerActions.setPadding(dp(20),dp(6),dp(20),dp(6));playerActions.setBackgroundColor(0xb3101116);if(item.live)playerActions.addView(button("Channels",()->showChannelDrawer()));playerActions.addView(button("Programme info",()->{if(current!=null)showInfo(current);}));if(item.live)playerActions.addView(button("Go to live",()->{if(player!=null){player.seekToDefaultPosition();player.play();}}));if(!item.live)playerActions.addView(button("Playback speed",()->chooseSpeed()));playerActions.addView(button("Back to browse",()->{stopPlayback();if(page!=null)page.run();}));FrameLayout.LayoutParams actions=new FrameLayout.LayoutParams(-1,dp(64),Gravity.BOTTOM);actions.bottomMargin=dp(100);frame.addView(playerActions,actions);
        final LinearLayout activeActions=playerActions;final int playerGeneration=generation;
        playerView.setControllerVisibilityListener((PlayerView.ControllerVisibilityListener)visibility->{if(generation!=playerGeneration||player==null)return;boolean drawerOpen=channelDrawer!=null&&channelDrawer.getVisibility()==View.VISIBLE;top.setVisibility(drawerOpen?View.GONE:visibility);activeActions.setVisibility(drawerOpen?View.GONE:visibility);});
        tuning=text("",36,ACCENT);tuning.setBackgroundColor(0xcc101116);tuning.setVisibility(View.GONE);FrameLayout.LayoutParams np=new FrameLayout.LayoutParams(-2,-2,Gravity.TOP|Gravity.RIGHT);np.setMargins(0,dp(25),dp(30),0);frame.addView(tuning,np);setContentView(frame);
        DefaultHttpDataSource.Factory http=new DefaultHttpDataSource.Factory().setUserAgent(item.freeview()?Freeview.userAgent(item):Provider.UA).setAllowCrossProtocolRedirects(true).setConnectTimeoutMs(15000).setReadTimeoutMs(25000);
        if(item.freeview())http.setDefaultRequestProperties(item.headers);
        DataSource.Factory data=http;
        if(!p.tokenName.isEmpty())data=new ResolvingDataSource.Factory(http,spec->{Uri uri=spec.uri;if(uri.getQueryParameter(p.tokenName)==null)uri=uri.buildUpon().appendQueryParameter(p.tokenName,p.tokenValue).build();return spec.withUri(uri);});
        androidx.media3.exoplayer.source.DefaultMediaSourceFactory sources=new androidx.media3.exoplayer.source.DefaultMediaSourceFactory(data);
        if(!item.freeview()){
            androidx.media3.exoplayer.drm.HttpMediaDrmCallback callback=new androidx.media3.exoplayer.drm.HttpMediaDrmCallback(p.license,new DefaultHttpDataSource.Factory().setUserAgent(Provider.UA));
            callback.setKeyRequestProperty("X-BRAND",p.provider.brand);callback.setKeyRequestProperty("X-DAZNID",p.provider.user);
            androidx.media3.exoplayer.drm.DefaultDrmSessionManager drm=new androidx.media3.exoplayer.drm.DefaultDrmSessionManager.Builder().setUuidAndExoMediaDrmProvider(C.WIDEVINE_UUID,androidx.media3.exoplayer.drm.FrameworkMediaDrm.DEFAULT_PROVIDER).build(callback);
            sources.setDrmSessionManagerProvider(mediaItem->drm);
        }
        player=new ExoPlayer.Builder(this).setMediaSourceFactory(sources).setSeekBackIncrementMs(10000).setSeekForwardIncrementMs(30000).build();playerView.setPlayer(player);playerView.requestFocus();MediaItem.Builder media=new MediaItem.Builder().setUri(p.manifest).setMediaId(item.asset).setMimeType(item.freeview()?MimeTypes.APPLICATION_M3U8:MimeTypes.APPLICATION_MPD);
        if(!item.freeview())media.setDrmConfiguration(new MediaItem.DrmConfiguration.Builder(C.WIDEVINE_UUID).setLicenseUri(p.license).build());
        player.addListener(new Player.Listener(){@Override public void onPlayerError(PlaybackException e){new AlertDialog.Builder(MainActivity.this).setTitle("Playback failed").setMessage(e.getErrorCodeName()+"\nCheck your subscription, connection and device playback support.").setPositiveButton("Back",(d,w)->{stopPlayback();if(page!=null)page.run();}).show();}});
        player.setTrackSelectionParameters(player.getTrackSelectionParameters().buildUpon().setTrackTypeDisabled(C.TRACK_TYPE_TEXT,true).build());
        playerView.setShowSubtitleButton(false);
        player.setMediaItem(media.build());if(!item.live)player.seekTo(prefs.getLong(resumeKey(item),0));player.prepare();player.play();playingFreeviewStream=p.manifest;
        if(p.provider!=null&&!p.lock.isEmpty())ui.postDelayed(refreshLock,p.interval*1000L);
    }
    private boolean drawerOpen(){return channelDrawer!=null&&channelDrawer.getVisibility()==View.VISIBLE;}
    private void closeChannelDrawer(){if(channelDrawer!=null)channelDrawer.setVisibility(View.GONE);if(playerView!=null){playerView.setLayoutParams(new FrameLayout.LayoutParams(-1,-1));List<View> overlays=new ArrayList<>();for(int i=0;i<frame.getChildCount();i++)if(frame.getChildAt(i)!=playerView)overlays.add(frame.getChildAt(i));for(View overlay:overlays)overlay.bringToFront();playerView.setDescendantFocusability(android.view.ViewGroup.FOCUS_AFTER_DESCENDANTS);playerView.requestFocus();playerView.showController();}}
    private void showChannelDrawer(){
        if(player==null||current==null||!current.live)return;
        if(liveChannels.isEmpty()){Toast.makeText(this,"Open Live TV to load your channel lineup first.",Toast.LENGTH_LONG).show();return;}
        if(drawerOpen())return;
        if(channelDrawer!=null)frame.removeView(channelDrawer);
        channelDrawer=new LinearLayout(this);channelDrawer.setOrientation(LinearLayout.VERTICAL);
        channelDrawer.setPadding(dp(24),dp(14),dp(24),dp(10));channelDrawer.setBackgroundColor(BG);
        frame.addView(channelDrawer,new FrameLayout.LayoutParams(-1,-1));
        LinearLayout header=new LinearLayout(this);header.setOrientation(LinearLayout.VERTICAL);
        TextView heading=text("TV guide",25,FG);heading.setTypeface(null,Typeface.BOLD);header.addView(heading);
        TextView summary=text(programmeText(current),16,FG);summary.setMaxLines(3);
        LinearLayout.LayoutParams summaryParams=new LinearLayout.LayoutParams(-1,0,1);summaryParams.rightMargin=dp(330);header.addView(summary,summaryParams);
        header.addView(button("Return to full screen",()->closeChannelDrawer()));
        channelDrawer.addView(header,new LinearLayout.LayoutParams(-1,dp(180)));
        LinearLayout columns=new LinearLayout(this);columns.addView(text("CHANNEL",12,MUTED),new LinearLayout.LayoutParams(dp(220),-2));
        for(String label:Arrays.asList("NOW","NEXT","LATER"))columns.addView(text(label,12,MUTED),new LinearLayout.LayoutParams(0,-2,1));channelDrawer.addView(columns);
        ScrollView scroll=new ScrollView(this);scroll.setClipToPadding(false);LinearLayout list=new LinearLayout(this);list.setOrientation(LinearLayout.VERTICAL);scroll.addView(list);channelDrawer.addView(scroll,new LinearLayout.LayoutParams(-1,0,1));
        channelDrawer.addView(text("↑ ↓ Browse  ·  OK Tune  ·  Back Full screen  ·  Long-press Programme details",12,MUTED));
        View selected=null;long now=System.currentTimeMillis();
        for(TvItem channel:liveChannels){
            LinearLayout row=new LinearLayout(this);row.setGravity(Gravity.CENTER_VERTICAL);row.setPadding(dp(4),dp(3),dp(4),dp(3));row.setBackground(buttonBackground());row.setFocusable(true);row.setClickable(true);
            LinearLayout.LayoutParams rp=new LinearLayout.LayoutParams(-1,dp(69));rp.setMargins(0,dp(2),0,dp(2));row.setLayoutParams(rp);
            LinearLayout identity=new LinearLayout(this);identity.setGravity(Gravity.CENTER_VERTICAL);
            identity.addView(text(channel.number>0?String.valueOf(channel.number):"—",15,channel==current?ACCENT:MUTED),new LinearLayout.LayoutParams(dp(43),-2));
            ImageView image=new ImageView(this);image.setScaleType(ImageView.ScaleType.FIT_CENTER);identity.addView(image,new LinearLayout.LayoutParams(dp(54),dp(39)));loadImage(image,channel.freeview()?Freeview.logo(channel):channel.image);
            TextView name=text(channel.name+(channel==current?"  •":""),13,FG);name.setMaxLines(2);identity.addView(name,new LinearLayout.LayoutParams(0,-2,1));row.addView(identity,new LinearLayout.LayoutParams(dp(220),-1));
            List<Programme> upcoming=new ArrayList<>();for(Programme programme:channel.programmes)if(programme.end>now)upcoming.add(programme);
            upcoming.sort(Comparator.comparingLong(programme->programme.start));
            Programme present=null;for(Programme programme:upcoming)if(programme.start<=now){present=programme;break;}
            row.addView(programmeCell(present,now,true),new LinearLayout.LayoutParams(0,-1,1));
            int future=0;for(Programme programme:upcoming)if(programme.start>now&&future<2){row.addView(programmeCell(programme,now,false),new LinearLayout.LayoutParams(0,-1,1));future++;}
            while(future++<2)row.addView(programmeCell(null,now,false),new LinearLayout.LayoutParams(0,-1,1));
            row.setOnFocusChangeListener((v,focused)->{if(focused)summary.setText(channel.name+"\n"+programmeText(channel));});
            row.setOnClickListener(v->{if(channel==current)closeChannelDrawer();else play(channel);});row.setOnLongClickListener(v->{showInfo(channel);return true;});
            list.addView(row);if(channel==current)selected=row;
        }
        playerView.hideController();playerActions.setVisibility(View.GONE);
        FrameLayout.LayoutParams preview=new FrameLayout.LayoutParams(dp(300),dp(169),Gravity.TOP|Gravity.RIGHT);preview.setMargins(0,dp(14),dp(24),0);playerView.setLayoutParams(preview);playerView.bringToFront();
        playerView.setDescendantFocusability(android.view.ViewGroup.FOCUS_BLOCK_DESCENDANTS);
        View target=selected==null?list.getChildAt(0):selected;if(target!=null)target.requestFocus();
    }
    private final Runnable refreshLock=new Runnable(){public void run(){Playback active=playback;if(active==null||active.provider==null)return;network.execute(()->{try{active.provider.lock(active,false);}catch(Exception ignored){ui.post(()->Toast.makeText(MainActivity.this,"Session refresh failed. Reopen the channel if playback stops.",Toast.LENGTH_LONG).show());}});ui.postDelayed(this,active.interval*1000L);}};
    private void stopPlayback(){ui.removeCallbacks(refreshLock);if(playerView!=null)playerView.setControllerVisibilityListener((PlayerView.ControllerVisibilityListener)null);if(player!=null){saveResume();player.release();player=null;}channelDrawer=null;playerView=null;playerActions=null;playerClock=null;Playback old=playback;playback=null;current=null;if(old!=null&&old.provider!=null&&!old.lock.isEmpty())network.execute(()->{try{old.provider.lock(old,true);}catch(Exception ignored){}});}
    private final Runnable tick=new Runnable(){public void run(){if(destroyed)return;if(player!=null){saveResume();if(playerClock!=null)playerClock.setText(new SimpleDateFormat("h:mm a",Locale.getDefault()).format(new Date()));}if(current!=null&&current.freeview()&&!current.alternateStream.isEmpty()){String stream=Freeview.stream(current);if(!stream.equals(playingFreeviewStream)){TvItem item=current;play(item);}}ui.postDelayed(this,30000);}};
    private final Runnable tune=new Runnable(){public void run(){String value=digits;digits="";if(tuning!=null)tuning.setVisibility(View.GONE);try{int number=Integer.parseInt(value);for(TvItem item:liveChannels)if(item.number==number){play(item);return;}Toast.makeText(MainActivity.this,"Channel "+number+" is not available in this lineup.",Toast.LENGTH_LONG).show();}catch(NumberFormatException ignored){}}};
    @Override public boolean dispatchKeyEvent(KeyEvent event){if(getCurrentFocus() instanceof EditText)return super.dispatchKeyEvent(event);if(event.getAction()==KeyEvent.ACTION_DOWN){int code=event.getKeyCode();if(screen.equals("player")&&current!=null&&current.live){if(code==KeyEvent.KEYCODE_GUIDE||code==KeyEvent.KEYCODE_MENU){if(drawerOpen())closeChannelDrawer();else showChannelDrawer();return true;}if(drawerOpen()&&code==KeyEvent.KEYCODE_DPAD_RIGHT){closeChannelDrawer();return true;}if(!drawerOpen()&&!playerView.isControllerFullyVisible()&&(code==KeyEvent.KEYCODE_DPAD_LEFT||code==KeyEvent.KEYCODE_DPAD_UP||code==KeyEvent.KEYCODE_DPAD_DOWN)){showChannelDrawer();return true;}}if((screen.equals("live")||(screen.equals("player")&&current!=null&&current.live))&&code>=KeyEvent.KEYCODE_0&&code<=KeyEvent.KEYCODE_9){if(drawerOpen())closeChannelDrawer();digits+=String.valueOf(code-KeyEvent.KEYCODE_0);if(digits.length()>3)digits=digits.substring(digits.length()-3);ui.removeCallbacks(tune);if(tuning!=null&&screen.equals("player")){tuning.setText(digits);tuning.setVisibility(View.VISIBLE);}else if(status!=null)status.setText("Tune to channel "+digits+" · OK to confirm");ui.postDelayed(tune,1800);return true;}if(!digits.isEmpty()&&(code==KeyEvent.KEYCODE_DPAD_CENTER||code==KeyEvent.KEYCODE_ENTER)){ui.removeCallbacks(tune);tune.run();return true;}if(screen.equals("player")&&(code==KeyEvent.KEYCODE_CHANNEL_UP||code==KeyEvent.KEYCODE_CHANNEL_DOWN)){int index=liveChannels.indexOf(current);if(index>=0&&!liveChannels.isEmpty())play(liveChannels.get((index+(code==KeyEvent.KEYCODE_CHANNEL_UP?1:-1)+liveChannels.size())%liveChannels.size()));return true;}}return super.dispatchKeyEvent(event);}
    @Override public void onBackPressed(){if(drawerOpen()){closeChannelDrawer();return;}if(player!=null||screen.equals("preparing")){generation++;stopPlayback();if(page!=null)page.run();return;}if(!history.isEmpty()){page=history.pop();page.run();}else new AlertDialog.Builder(this).setTitle("Exit FauxIQ?").setPositiveButton("Exit",(d,w)->finish()).setNegativeButton("Stay",null).show();}
    @Override protected void onStop(){super.onStop();if(player!=null){stopPlayback();screen="stopped";}}
    @Override protected void onRestart(){super.onRestart();if(screen.equals("stopped")&&page!=null)page.run();}
    @Override protected void onDestroy(){stopPlayback();destroyed=true;ui.removeCallbacksAndMessages(null);network.shutdown();pictures.shutdown();super.onDestroy();}
}
