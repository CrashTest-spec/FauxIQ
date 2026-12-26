package au.local.foxtellive;

import android.app.*;
import android.os.*;
import android.graphics.Color;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.net.Uri;
import android.view.*;
import android.webkit.*;
import android.widget.*;
import androidx.media3.common.*;
import androidx.media3.datasource.DefaultHttpDataSource;
import androidx.media3.datasource.DataSource;
import androidx.media3.datasource.ResolvingDataSource;
import androidx.media3.exoplayer.ExoPlayer;
import androidx.media3.exoplayer.DefaultRenderersFactory;
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory;
import androidx.media3.ui.PlayerView;
import org.json.*;
import java.io.*;
import java.net.*;
import java.util.concurrent.*;

/** Bundled TV web UI, with Media3 video and platform Widevine (no DRM in WebView). */
public class TvWebActivity extends Activity {
    private static final String ORIGIN="https://appassets.androidplatform.net";
    private static final int PLAYER_WIDTH=880;
    private static final int VOD_BAR_HEIGHT=124;
    private static final int LIVE_BAR_HEIGHT=98;
    private static final int PLAYER_BOTTOM_MARGIN=26;
    private static final int PLAYER_BLUE=0xEC0B285F;
    private static final int PLAYER_BORDER=0xFF739AC5;
    private static final int PLAYER_GOLD=0xFFE8CF2B;
    private static final int PLAYER_SECONDARY=0xFFC9DAF0;
    private WebView web;
    private FrameLayout root;
    private PlayerView video;
    private ExoPlayer player;
    private final ExecutorService network=Executors.newFixedThreadPool(2);
    private final ExecutorService appTasks=Executors.newSingleThreadExecutor();
    private final ExecutorService resumeTasks=Executors.newSingleThreadExecutor();
    private final ExecutorService calendarTasks=Executors.newSingleThreadExecutor();
    private static final String APP_SORT="apps-sort";
    private static final String LAST_HOME_TAB="last-home-tab";
    private static final String MINI_PLAYER="live-mini-player";
    private InstalledApps installedApps;
    private AlertDialog appMenu;
    private volatile JSONArray channels=new JSONArray();
    private JSONArray calendarLineup;
    private SportsCalendar.Index calendarIndex;
    private final java.util.Map<JSONObject,ProgrammeLabel> currentTitles=new java.util.IdentityHashMap<>();
    private volatile String gateway;
    private boolean fullscreen=false;
    private volatile boolean destroyed=false;
    private int sbsPairGeneration=0;
    private AlertDialog sbsPairDialog;
    private AlertDialog hubblDialog;
    private AlertDialog stremioDialog;private volatile int stremioLoginGeneration=0;
    private int selected=-1, generation=0;
    private FrameLayout.LayoutParams preview;
    private boolean guideVisible,miniPlayback;
    private record LiveProgramme(long start,long end,String title) {}
    private LiveProgramme pendingProgramme;
    private boolean replayingProgramme;
    private FrameLayout controls,vodControls,liveControls;
    private final java.util.Map<View,int[]> classicLayout=new java.util.LinkedHashMap<>();
    private TextView programmeTitle;
    private boolean controlsShown=false;
    private LinearLayout channelPanel;
    private ListView channelList;
    private boolean channelPanelShown=false;
    private LinearLayout guidePanel;
    private ListView guideList;
    private boolean guidePanelShown=false;
    private TextView guideHeading,guideDescription;
    private ImageView guideLogo;
    private TvCache cache;
    private PlaybackSettings playbackSettings;
    private ParentalControls parental;
    private RemoteControlSettings remoteSettings;
    private UpdateSettings updateSettings;
    private final CompanionCatalogue companionCatalogue=new CompanionCatalogue();
    private final Semaphore companionBrowsing=new Semaphore(1);
    private final java.util.concurrent.atomic.AtomicLong watchRevision=new java.util.concurrent.atomic.AtomicLong();
    private AlertDialog playbackDialog;
    private StandaloneTv standalone;
    private VodCatalogue vod;
    private TvItem vodPlayback;
    private int playbackStremioSession=-1;
    private AlertDialog nextEpisodeDialog;
    private Future<?> pendingNextEpisode;
    private boolean nextEpisodeOffered;
    private record NextEpisodeRequest(TvItem current,StremioClient.SeriesEpisode episode,int tune,int session) {}
    private boolean catalogueVisible=false;
    private int catalogueSection=0;
    private final PaidPlaybackWorker bingeJobs=new PaidPlaybackWorker();
    private final PaidPlaybackWorker kayoJobs=new PaidPlaybackWorker();
    private final ExecutorService sbsJobs=Executors.newSingleThreadExecutor();
    private final ExecutorService loginJobs=Executors.newSingleThreadExecutor();
    private Future<?> pendingTune;
    private Playback nativePlayback;
    private volatile int tuneGeneration=0;
    private long tuneStartedAt;
    private String tuneSource="";
    private boolean announcedBoxOfficeAudio;
    private final Runnable nativeHeartbeat=new Runnable(){
        @Override public void run(){
            Playback playback=nativePlayback;
            if(destroyed||playback==null||playback.provider==null)return;
            PaidPlaybackWorker worker=paidWorker(playback.provider);
            int expected=tuneGeneration;
            worker.jobs.execute(()->{
                if(currentTune(expected)&&worker.owned==playback){
                    try{playback.provider.lock(playback,false);}catch(Exception ignored){}
                }
            });
            controlsHandler.postDelayed(this,playback.interval*1000L);
        }
    };
    private final Runnable backgroundRelease=()->{
        if(this.foreground||!fullscreen)return;
        cancelTune();
        stopPlayer();
    };
    private android.content.SharedPreferences preferences;
    private boolean foreground=false,webReady=false,restoreAttempted=false,resumePlayback=false,backPending=false;
    private AlertDialog exitDialog;
    private long stoppedAt=0;
    private boolean refreshing=false;
    private String lastAbcLogo="";
    private final Runnable refreshArtwork=new Runnable(){@Override public void run(){if(destroyed)return;String slug=abcSlug();if(fullscreen&&vodPlayback==null&&selected>=0&&selected<channels.length()){JSONObject c=channels.optJSONObject(selected);if(c!=null&&"ABC Kids/Family".equalsIgnoreCase(c.optString("name"))){if(!slug.equals(lastAbcLogo)){logo(c);if(guidePanelShown)cache.bind(guideLogo,c,artworkBase());lastAbcLogo=slug;}if(isStandalone()&&foreground&&nativePlayback!=null){TvItem item=standalone.tile(c);if(!nativePlayback.manifest.equals(Freeview.stream(item))){tuneNative(selected);hideControls();}}}}controlsHandler.postDelayed(this,30000);}};
    private TextView playbackTitle, playbackStatus;
    private ImageButton pauseButton,captionsButton,livePauseButton,liveCaptionsButton,liveRestartButton;
    private SeekBar vodSeek;
    private TextView vodTitle,vodSubtitle,vodElapsed,vodDuration;
    private boolean scrubbing=false;
    private long lastResumeSave=0;
    private final Runnable updateVodProgress=new Runnable(){public void run(){
        if(destroyed)return;
        if(vodPlayback!=null){
            if(controlsShown)refreshVodProgress();
            if(player.isPlaying()&&System.currentTimeMillis()-lastResumeSave>15000){
                lastResumeSave=System.currentTimeMillis();
                saveVodResume();
            }
        }
        controlsHandler.postDelayed(this,500);
    }};
    private ImageView playbackLogo;
    private final ExecutorService images=Executors.newFixedThreadPool(2);
    private int logoGeneration=0;
    private TextView channelNumberBox;
    private String channelDigits="";
    private final Runnable tuneDigits=this::commitChannelDigits;
    private final Runnable dismissChannelNumber=this::clearChannelNumber;
    private final Handler controlsHandler=new Handler(Looper.getMainLooper());
    private final Runnable dismissControls=()->hideControls();

    @Override public void onCreate(Bundle saved) {
        super.onCreate(saved);
        getWindow().getDecorView().setSystemUiVisibility(5894);
        preferences=getSharedPreferences("gateway",MODE_PRIVATE);
        gateway=preferences.getString("url","");
        cache=new TvCache(this,images,controlsHandler);standalone=new StandaloneTv(this);vod=new VodCatalogue(standalone,preferences);
        root=new FrameLayout(this);root.setBackgroundColor(0xFF081B43);setContentView(root);
        PlaybackAudio audio=new PlaybackAudio(preferences);
        DefaultRenderersFactory renderers=audio.renderers(this)
            .setEnableDecoderFallback(true)
            .setExtensionRendererMode(DefaultRenderersFactory.EXTENSION_RENDERER_MODE_ON);
        AudioAttributes audioAttributes=new AudioAttributes.Builder().setUsage(C.USAGE_MEDIA)
            .setContentType(C.AUDIO_CONTENT_TYPE_MOVIE).build();
        player=new ExoPlayer.Builder(this,renderers)
            .setAudioAttributes(audioAttributes,true)
            .setMediaSourceFactory(new DefaultMediaSourceFactory(new DefaultHttpDataSource.Factory().setConnectTimeoutMs(15000).setReadTimeoutMs(30000)))
            .build();
        video=new PlayerView(this);video.setPlayer(player);video.setUseController(false);
        video.setBackgroundColor(Color.BLACK);
        playbackSettings=new PlaybackSettings(this,preferences,player,video,()->vodPlayback!=null,this::refreshCaptionIcons,audio);
        parental=new ParentalControls(this);
        installedApps=new InstalledApps(getApplicationContext());
        remoteSettings=new RemoteControlSettings(this,preferences,this::companionRequest);
        updateSettings=new UpdateSettings(this,preferences);
        video.setVisibility(View.INVISIBLE);
        video.setShowBuffering(PlayerView.SHOW_BUFFERING_WHEN_PLAYING);
        video.setFocusable(true);video.setFocusableInTouchMode(true);
        video.setOnClickListener(view->{if(miniPlayback)full(true);else showControls();});
        root.addView(video,new FrameLayout.LayoutParams(-1,-1));
        web=new WebView(this);web.setBackgroundColor(Color.TRANSPARENT);
        web.getSettings().setJavaScriptEnabled(true);
        web.getSettings().setUseWideViewPort(true);
        web.getSettings().setSupportZoom(false);
        web.getSettings().setTextZoom(100);
        web.getSettings().setAllowFileAccess(false);web.getSettings().setAllowContentAccess(false);
        // The bundled document contains no remote code. LAN logos alone may use HTTP.
        web.getSettings().setMixedContentMode(WebSettings.MIXED_CONTENT_ALWAYS_ALLOW);
        web.addJavascriptInterface(new Bridge(),"TV");
        web.setWebViewClient(new WebViewClient(){
            @Override public boolean shouldOverrideUrlLoading(WebView view,WebResourceRequest request){return true;}
            @Override public WebResourceResponse shouldInterceptRequest(WebView view,WebResourceRequest request){
                Uri uri=request.getUrl();
                if(!ORIGIN.equals(uri.getScheme()+"://"+uri.getAuthority()))return null;
                String path=uri.getPath();
                if(path!=null&&path.matches("/app-icons/[0-9a-f-]{36}\\.png")){
                    String id=path.substring("/app-icons/".length(),path.length()-4);
                    byte[] icon=installedApps.icon(id);
                    if(icon!=null)return new WebResourceResponse("image/png",null,new ByteArrayInputStream(icon));
                    return new WebResourceResponse("image/png",null,404,"Not Found",
                        java.util.Collections.emptyMap(),new ByteArrayInputStream(new byte[0]));
                }
                if(!"/tv.html".equals(path)&&!"/tv.js".equals(path)&&!"/vod.js".equals(path)&&!"/tv.css".equals(path)&&!"/guide-model.js".equals(path)&&!"/classic-shell.js".equals(path)&&!"/classic-shell.css".equals(path)&&!"/classic-vod.css".equals(path)&&!path.matches("/logos/[a-z0-9_]+\\.png"))return new WebResourceResponse("text/plain","UTF-8",new ByteArrayInputStream(new byte[0]));
                try{return new WebResourceResponse(path.endsWith(".png")?"image/png":path.endsWith(".js")?"application/javascript":path.endsWith(".css")?"text/css":"text/html",path.endsWith(".png")?null:"UTF-8",getAssets().open(path.substring(1)));}
                catch(IOException error){return new WebResourceResponse("text/plain","UTF-8",new ByteArrayInputStream(new byte[0]));}
            }
        });
        root.addView(web,new FrameLayout.LayoutParams(-1,-1));
        createControls();
        createChannelPanel();
        createGuidePanel();
        createChannelNumberBox();
        player.addListener(new Player.Listener(){
            @Override public void onPlayerError(PlaybackException error){
                if(miniPlayback&&player.getPlayerError()==error){
                    clearPlayback();
                    js("window.stopped();window.message('Live playback ended. Select a channel to reconnect.')");
                    return;
                }
                if(!fullscreen||player.getPlayerError()!=error)return;
                releaseNativePlayback();
                tuneStartedAt=0;
                String message="Playback failed: "+error.getErrorCodeName()+(isStandalone()?". Check Accounts, subscription and device playback support.":". Check the gateway log.");
                setPlaybackStatus(message);showControls();controlsHandler.removeCallbacks(dismissControls);
                js("window.message("+JSONObject.quote(message)+")");
            }
            @Override public void onPlaybackStateChanged(int state){
                if(state==Player.STATE_READY&&fullscreen){
                    if(nextEpisodeOffered){
                        nextEpisodeOffered=false;
                        dismissNextEpisode();
                    }
                    setPlaybackStatus("");
                    if(vodPlayback==null&&selected>=0&&selected<channels.length()){
                        preferences.edit().putString("last-stream:"+sourceKey(),channels.optJSONObject(selected).optString("stream")).apply();
                        if(pendingProgramme!=null){
                            LiveProgramme wanted=pendingProgramme;
                            pendingProgramme=null;
                            seekProgramme(wanted);
                        }
                    }
                }else if(state==Player.STATE_ENDED&&vodPlayback!=null){
                    MediaItem endedMedia=player.getCurrentMediaItem();
                    if(endedMedia==null||!vodPlayback.asset.equals(endedMedia.mediaId))return;
                    preferences.edit().remove(resumeKey(vodPlayback)).apply();
                    if(vodPlayback.stremio){
                        if(standalone.stremio.playbackFinished(vodPlayback,playbackStremioSession)){
                            watchRevision.incrementAndGet();
                            js("window.episodeWatchChanged?.()");
                        }
                    }else vod.saveResume(vodPlayback,0,0);
                    offerNextEpisode();
                }else if(state==Player.STATE_BUFFERING&&fullscreen)setPlaybackStatus("Buffering…");
            }
            @Override public void onRenderedFirstFrame(){
                if(fullscreen&&tuneStartedAt!=0){
                    android.util.Log.i("FauxIQPlayback",tuneSource+" first frame "+(SystemClock.elapsedRealtime()-tuneStartedAt)+" ms");
                    tuneStartedAt=0;
                }
            }
            @Override public void onTracksChanged(Tracks tracks){
                if(fullscreen&&vodPlayback!=null&&!announcedBoxOfficeAudio
                        &&!tracks.isEmpty()&&!tracks.isTypeSelected(C.TRACK_TYPE_AUDIO)){
                    announcedBoxOfficeAudio=true;
                    Toast.makeText(TvWebActivity.this,"No compatible audio track. Try another Box Office source.",Toast.LENGTH_LONG).show();
                }
            }
            @Override public void onEvents(Player source,Player.Events events){
                if(controlsShown&&events.containsAny(Player.EVENT_TIMELINE_CHANGED,Player.EVENT_PLAYBACK_STATE_CHANGED))
                    refreshLiveRestart();
                if(!events.containsAny(Player.EVENT_PLAY_WHEN_READY_CHANGED,Player.EVENT_PLAYBACK_STATE_CHANGED,Player.EVENT_IS_PLAYING_CHANGED))return;
                boolean canPause=source.getPlayWhenReady()&&source.getPlaybackState()!=Player.STATE_ENDED;
                int icon=canPause?R.drawable.player_pause:R.drawable.player_play;
                String label=canPause?"Pause":"Play";
                for(ImageButton button:new ImageButton[]{pauseButton,livePauseButton}){
                    button.setImageResource(icon);
                    button.setContentDescription(label);
                    ((TextView)button.getTag()).setText(label);
                }
                if(controlsShown)armControls();
            }
        });
        web.loadUrl(ORIGIN+"/tv.html");web.requestFocus();
        controlsHandler.postDelayed(refreshArtwork,30000);
        controlsHandler.post(updateVodProgress);
    }
    private int dp(int value){return (int)(value*getResources().getDisplayMetrics().density);}
    private android.graphics.drawable.GradientDrawable playerRectangle(int fill,int border,float scale){
        android.graphics.drawable.GradientDrawable shape=new android.graphics.drawable.GradientDrawable();
        shape.setColor(fill);
        shape.setStroke(Math.max(1,Math.round(scale)),border);
        return shape;
    }
    private android.graphics.drawable.StateListDrawable transportBackground(int fill,float scale){
        android.graphics.drawable.StateListDrawable background=new android.graphics.drawable.StateListDrawable();
        background.addState(new int[]{android.R.attr.state_focused},playerRectangle(fill,PLAYER_GOLD,scale));
        background.addState(new int[]{},new android.graphics.drawable.ColorDrawable(Color.TRANSPARENT));
        return background;
    }
    private ImageButton transportButton(int icon,String title,Runnable action){
        ImageButton button=new ImageButton(this);
        button.setImageResource(icon);
        button.setContentDescription(title);
        button.setScaleType(ImageView.ScaleType.FIT_CENTER);
        button.setFocusable(true);
        button.setId(View.generateViewId());
        button.setOnClickListener(view->{action.run();armControls();});
        return button;
    }
    private TextView classicText(int color,boolean bold){
        TextView text=new TextView(this);
        text.setTextColor(color);
        text.setTypeface(android.graphics.Typeface.create("sans-serif",bold ? android.graphics.Typeface.BOLD : android.graphics.Typeface.NORMAL));
        text.setIncludeFontPadding(false);
        text.setGravity(Gravity.CENTER_VERTICAL);
        text.setSingleLine(true);
        text.setEllipsize(android.text.TextUtils.TruncateAt.END);
        return text;
    }
    private void placeClassic(FrameLayout panel,View view,int x,int y,int width,int height,int size){
        classicLayout.put(view,new int[]{x,y,width,height,size});
        panel.addView(view);
    }
    private ImageButton classicTransport(FrameLayout panel,int x,int y,int icon,int size,String name,Runnable action){
        ImageButton button=transportButton(icon,name,action);
        TextView label=classicText(PLAYER_SECONDARY,false);
        int labelAlignment=x<52?Gravity.START:x>PLAYER_WIDTH-96?Gravity.END:Gravity.CENTER_HORIZONTAL;
        label.setGravity(labelAlignment|Gravity.CENTER_VERTICAL);
        label.setText(name);
        label.setVisibility(View.INVISIBLE);
        placeClassic(panel,button,x,y,42,34,size);
        int labelX=Math.max(12,Math.min(PLAYER_WIDTH-146,x-47));
        placeClassic(panel,label,labelX,y+36,134,13,11);
        button.setOnFocusChangeListener((view,focused)->{
            label.setText(button.getContentDescription());
            label.setVisibility(focused?View.VISIBLE:View.INVISIBLE);
            if(focused)armControls();
        });
        button.setTag(label);
        return button;
    }
    private android.graphics.drawable.Drawable classicSeekTrack(float scale){
        android.graphics.drawable.GradientDrawable track=new android.graphics.drawable.GradientDrawable();
        track.setColor(0xFF3965A1);
        android.graphics.drawable.GradientDrawable fill=new android.graphics.drawable.GradientDrawable();
        fill.setColor(PLAYER_GOLD);
        android.graphics.drawable.ClipDrawable position=new android.graphics.drawable.ClipDrawable(fill,Gravity.LEFT,android.graphics.drawable.ClipDrawable.HORIZONTAL);
        android.graphics.drawable.LayerDrawable layers=new android.graphics.drawable.LayerDrawable(new android.graphics.drawable.Drawable[]{track,position});
        for(int index=0;index<2;index++){
            layers.setLayerHeight(index,Math.max(1,Math.round(3*scale)));
            layers.setLayerGravity(index,Gravity.FILL_HORIZONTAL|Gravity.CENTER_VERTICAL);
        }
        layers.setId(0,android.R.id.background);
        layers.setId(1,android.R.id.progress);
        return layers;
    }
    private void layoutClassicControls(int width,int height){
        float scale=Math.min(width/1024f,height/576f);
        if(scale<=0)return;
        layoutPlayerPanel(vodControls,VOD_BAR_HEIGHT,scale,height);
        layoutPlayerPanel(liveControls,LIVE_BAR_HEIGHT,scale,height);
        for(java.util.Map.Entry<View,int[]> entry:classicLayout.entrySet()){
            View view=entry.getKey();
            int[] slot=entry.getValue();
            FrameLayout.LayoutParams params=new FrameLayout.LayoutParams(Math.round(slot[2]*scale),Math.round(slot[3]*scale),Gravity.TOP|Gravity.LEFT);
            params.leftMargin=Math.round(slot[0]*scale);
            params.topMargin=Math.round(slot[1]*scale);
            view.setLayoutParams(params);
            if(view instanceof TextView)((TextView)view).setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX,slot[4]*scale);
            if(view instanceof ImageButton){
                int horizontal=Math.round((slot[2]-slot[4])*scale/2),vertical=Math.round((slot[3]-slot[4])*scale/2);
                view.setBackground(transportBackground(0xFF175489,scale));
                view.setPadding(horizontal,vertical,horizontal,vertical);
            }
        }
        vodSeek.setBackground(transportBackground(Color.TRANSPARENT,scale));
        vodSeek.setProgressDrawable(classicSeekTrack(scale));
    }
    private void layoutPlayerPanel(FrameLayout view,int panelHeight,float scale,int height){
        FrameLayout.LayoutParams panel=new FrameLayout.LayoutParams(
            Math.round(PLAYER_WIDTH*scale),Math.round(panelHeight*scale),Gravity.BOTTOM|Gravity.CENTER_HORIZONTAL);
        panel.bottomMargin=Math.round((height-576*scale)/2+PLAYER_BOTTOM_MARGIN*scale);
        view.setLayoutParams(panel);
        view.setBackground(playerRectangle(PLAYER_BLUE,PLAYER_BORDER,scale));
    }
    private void toggleTransport(){
        if(player.getPlaybackState()!=Player.STATE_ENDED&&player.getPlayWhenReady())player.pause();
        else playTransport();
    }
    private void playTransport(){
        if(player.getPlaybackState()==Player.STATE_ENDED){
            dismissNextEpisode();
            player.seekToDefaultPosition();
        }
        player.play();
    }
    private boolean episodeEnded(TvItem item){
        MediaItem media=player.getCurrentMediaItem();
        return !destroyed&&foreground&&fullscreen&&item!=null&&item==vodPlayback
            &&player.getPlaybackState()==Player.STATE_ENDED&&media!=null&&item.asset.equals(media.mediaId);
    }
    private boolean nextEpisodeActive(NextEpisodeRequest request){
        return episodeEnded(request.current())&&request.tune()==tuneGeneration
            &&request.session()==standalone.stremio.sessionGeneration();
    }
    private String nextEpisodeTitle(StremioClient.SeriesEpisode episode){
        if(episode.season()<0)return episode.title();
        return (episode.season()==0?"Specials":"Season "+episode.season())+" · "+episode.title();
    }
    private void offerNextEpisode(){
        TvItem item=vodPlayback;
        if(nextEpisodeOffered||!episodeEnded(item))return;
        int session=playbackStremioSession;
        StremioClient.SeriesEpisode episode=standalone.stremio.nextEpisode(item,session);
        if(episode==null)return;
        NextEpisodeRequest request=new NextEpisodeRequest(item,episode,tuneGeneration,session);
        nextEpisodeOffered=true;
        showControls();
        showNextEpisodeDialog(new AlertDialog.Builder(this).setTitle("Next episode")
            .setMessage(nextEpisodeTitle(episode))
            .setPositiveButton("Watch Next Episode",(dialog,which)->requestNextEpisode(request))
            .setNegativeButton("Stay here",null).create());
    }
    private void requestNextEpisode(NextEpisodeRequest request){
        if(!nextEpisodeActive(request))return;
        // The next screen or PIN prompt owns focus after this choice.
        dismissNextEpisode();
        parental.allow(ParentalControls.BOX_OFFICE,()->{
            if(!nextEpisodeActive(request))return;
            AlertDialog waiting=new AlertDialog.Builder(this).setTitle("Next episode")
                .setMessage("Finding sources for "+nextEpisodeTitle(request.episode())+"…")
                .setNegativeButton("Cancel",null).create();
            showNextEpisodeDialog(waiting);
            pendingNextEpisode=network.submit(()->{
                java.util.List<StremioClient.EpisodeSource> sources;
                try{sources=standalone.stremio.episodeSources(request.episode(),request.session());}
                catch(Exception error){
                    if(Thread.currentThread().isInterrupted())return;
                    sources=java.util.Collections.emptyList();
                }
                java.util.List<StremioClient.EpisodeSource> result=sources;
                runOnUiThread(()->{
                    if(nextEpisodeDialog!=waiting)return;
                    pendingNextEpisode=null;
                    dismissNextEpisode();
                    if(nextEpisodeActive(request))showNextEpisodeSources(request,result);
                });
            });
        },()->{});
    }
    private void showNextEpisodeSources(NextEpisodeRequest request,java.util.List<StremioClient.EpisodeSource> sources){
        if(sources.size()==1){
            playNextEpisode(request,sources.get(0).item());
            return;
        }
        AlertDialog.Builder dialog=new AlertDialog.Builder(this).setTitle(nextEpisodeTitle(request.episode()));
        if(sources.isEmpty()){
            dialog.setMessage("No playable sources are available. Check your Box Office add-ons or try again.")
                .setPositiveButton("Try again",(popup,which)->requestNextEpisode(request));
        }else{
            String[] labels=new String[sources.size()];
            for(int index=0;index<sources.size();index++)labels[index]=sources.get(index).label();
            dialog.setItems(labels,(popup,which)->playNextEpisode(request,sources.get(which).item()));
        }
        showNextEpisodeDialog(dialog.setNegativeButton("Cancel",null).create());
    }
    private void playNextEpisode(NextEpisodeRequest request,TvItem item){
        if(!nextEpisodeActive(request))return;
        dismissNextEpisode();
        parental.allow(ParentalControls.BOX_OFFICE,()->{
            if(!nextEpisodeActive(request))return;
            vodPlayback=item;
            playNative(item,-1);
        },()->{});
    }
    private void showNextEpisodeDialog(AlertDialog dialog){
        dismissNextEpisode();
        nextEpisodeDialog=dialog;
        dialog.setOnDismissListener(ignored->{if(nextEpisodeDialog==dialog)dismissNextEpisode();});
        dialog.show();
    }
    private void dismissNextEpisode(){
        if(pendingNextEpisode!=null){
            pendingNextEpisode.cancel(true);
            pendingNextEpisode=null;
        }
        AlertDialog dialog=nextEpisodeDialog;
        nextEpisodeDialog=null;
        if(dialog!=null&&dialog.isShowing())dialog.dismiss();
    }
    private void refreshCaptionIcons(){
        android.content.res.ColorStateList tint=android.content.res.ColorStateList.valueOf(preferences.getBoolean("captions-enabled",false)?0xFFE8CF2B:Color.WHITE);
        captionsButton.setImageTintList(tint);
        liveCaptionsButton.setImageTintList(tint);
    }
    private void syncPlaybackTitle(){
        if(vodPlayback==null)return;
        String title=vodPlayback.name;
        if(vodPlayback.stremio&&!vodPlayback.rootTitle.isEmpty())title=vodPlayback.rootTitle;
        vodTitle.setText(title);
        String prefix=title+" · ";
        String subtitle=vodPlayback.name.startsWith(prefix)?vodPlayback.name.substring(prefix.length()):"";
        CharSequence status=playbackStatus.getText();
        vodSubtitle.setText(status.length()==0?subtitle:status);
    }
    private void setPlaybackStatus(String message){
        playbackStatus.setText(message);
        if(vodPlayback!=null)syncPlaybackTitle();
    }
    private void createChannelNumberBox(){
        channelNumberBox=classicText(PLAYER_GOLD,true);
        channelNumberBox.setGravity(Gravity.CENTER);
        channelNumberBox.setTextSize(26);
        channelNumberBox.setMinWidth(dp(76));
        channelNumberBox.setPadding(dp(12),dp(7),dp(12),dp(7));
        channelNumberBox.setBackground(playerRectangle(PLAYER_BLUE,PLAYER_BORDER,getResources().getDisplayMetrics().density));
        channelNumberBox.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        channelNumberBox.setVisibility(View.GONE);
        FrameLayout.LayoutParams position=new FrameLayout.LayoutParams(-2,-2,Gravity.TOP|Gravity.RIGHT);
        position.topMargin=dp(24);
        position.rightMargin=dp(34);
        root.addView(channelNumberBox,position);
    }

    private boolean clearChannelNumber(){
        if(channelNumberBox==null)return false;
        boolean visible=channelNumberBox.getVisibility()==View.VISIBLE;
        channelDigits="";
        controlsHandler.removeCallbacks(tuneDigits);
        controlsHandler.removeCallbacks(dismissChannelNumber);
        channelNumberBox.setVisibility(View.GONE);
        return visible;
    }

    private void showChannelNumber(String text){
        channelNumberBox.setText(text);
        channelNumberBox.setVisibility(View.VISIBLE);
        channelNumberBox.bringToFront();
    }

    private void enterChannelDigit(int digit){
        controlsHandler.removeCallbacks(tuneDigits);
        controlsHandler.removeCallbacks(dismissChannelNumber);
        channelDigits+=digit;
        if(channelDigits.length()>4)channelDigits=channelDigits.substring(1);
        showChannelNumber(channelDigits);
        controlsHandler.postDelayed(tuneDigits,1200);
    }

    private void commitChannelDigits(){
        if(channelDigits.isEmpty())return;
        int number=Integer.parseInt(channelDigits);
        clearChannelNumber();
        if(!fullscreen||!foreground||vodPlayback!=null)return;
        for(int index=0;index<channels.length();index++){
            JSONObject channel=channels.optJSONObject(index);
            if(channel!=null&&channel.optInt("number",-1)==number){
                tune(index);
                return;
            }
        }
        showChannelNumber("No channel "+number);
        controlsHandler.postDelayed(dismissChannelNumber,1300);
    }

    private int channelDigit(int key){
        if(key>=KeyEvent.KEYCODE_0&&key<=KeyEvent.KEYCODE_9)return key-KeyEvent.KEYCODE_0;
        if(key>=KeyEvent.KEYCODE_NUMPAD_0&&key<=KeyEvent.KEYCODE_NUMPAD_9)return key-KeyEvent.KEYCODE_NUMPAD_0;
        return -1;
    }

    private void createControls(){
        controls=new FrameLayout(this);
        root.addView(controls,new FrameLayout.LayoutParams(-1,-1));
        controls.setVisibility(View.GONE);

        liveControls=new FrameLayout(this);
        controls.addView(liveControls,new FrameLayout.LayoutParams(-1,0,Gravity.BOTTOM));
        playbackLogo=new ImageView(this);
        playbackLogo.setScaleType(ImageView.ScaleType.FIT_CENTER);
        placeClassic(liveControls,playbackLogo,20,22,78,54,0);
        playbackTitle=classicText(PLAYER_SECONDARY,false);
        placeClassic(liveControls,playbackTitle,116,14,525,18,14);
        programmeTitle=classicText(Color.WHITE,true);
        programmeTitle.setSingleLine(false);
        programmeTitle.setMaxLines(2);
        programmeTitle.setGravity(Gravity.TOP);
        programmeTitle.setBreakStrategy(android.text.Layout.BREAK_STRATEGY_HIGH_QUALITY);
        programmeTitle.setHyphenationFrequency(android.text.Layout.HYPHENATION_FREQUENCY_NORMAL);
        placeClassic(liveControls,programmeTitle,116,37,525,41,17);
        playbackStatus=classicText(PLAYER_SECONDARY,false);
        placeClassic(liveControls,playbackStatus,116,79,735,15,12);
        liveRestartButton=classicTransport(liveControls,644,27,R.drawable.player_restart,20,"Start Over",this::startOverOrLive);
        livePauseButton=classicTransport(liveControls,699,27,R.drawable.player_play,24,"Play",this::toggleTransport);
        ImageButton liveAudio=classicTransport(liveControls,754,27,R.drawable.player_audio,20,"Audio",this::chooseAudio);
        liveCaptionsButton=classicTransport(liveControls,809,27,R.drawable.player_captions,20,"Captions",this::captions);
        linkTransport(null,livePauseButton,livePauseButton,liveAudio,liveCaptionsButton);
        liveRestartButton.setNextFocusLeftId(liveRestartButton.getId());
        liveRestartButton.setNextFocusRightId(livePauseButton.getId());
        liveRestartButton.setNextFocusUpId(liveRestartButton.getId());
        liveRestartButton.setNextFocusDownId(liveRestartButton.getId());

        vodControls=new FrameLayout(this);
        controls.addView(vodControls,new FrameLayout.LayoutParams(-1,0,Gravity.BOTTOM));
        vodTitle=classicText(Color.WHITE,true);
        placeClassic(vodControls,vodTitle,20,8,840,23,19);
        vodSubtitle=classicText(PLAYER_SECONDARY,false);
        placeClassic(vodControls,vodSubtitle,20,32,840,15,12);
        vodElapsed=classicText(Color.WHITE,false);
        vodElapsed.setFontFeatureSettings("'tnum'");
        placeClassic(vodControls,vodElapsed,20,48,53,21,13);
        vodDuration=classicText(PLAYER_SECONDARY,false);
        vodDuration.setFontFeatureSettings("'tnum'");
        vodDuration.setGravity(Gravity.END|Gravity.CENTER_VERTICAL);
        placeClassic(vodControls,vodDuration,807,48,53,21,13);
        vodSeek=new SeekBar(this);
        vodSeek.setId(View.generateViewId());
        vodSeek.setMax(1000);
        vodSeek.setKeyProgressIncrement(10);
        vodSeek.setContentDescription("Playback position");
        vodSeek.setSplitTrack(false);
        vodSeek.setThumb(null);
        vodSeek.setFocusable(true);
        placeClassic(vodControls,vodSeek,75,48,730,21,0);
        vodSeek.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener(){
            public void onStartTrackingTouch(SeekBar bar){scrubbing=true;controlsHandler.removeCallbacks(dismissControls);}
            public void onStopTrackingTouch(SeekBar bar){scrubbing=false;armControls();}
            public void onProgressChanged(SeekBar bar,int progress,boolean user){
                if(user&&player.isCurrentMediaItemSeekable()&&player.getDuration()>0){
                    player.seekTo(player.getDuration()*progress/1000);armControls();
                }
            }
        });
        int row=72;
        ImageButton episodes=classicTransport(vodControls,20,row,R.drawable.player_library,20,"Episodes and sources",()->full(false));
        ImageButton restart=classicTransport(vodControls,65,row,R.drawable.player_restart,20,"Start again",()->player.seekToDefaultPosition());
        ImageButton back=classicTransport(vodControls,367,row,R.drawable.player_rewind,21,"Back 30 seconds",()->seek(-30000));
        pauseButton=classicTransport(vodControls,419,row,R.drawable.player_play,24,"Play",this::toggleTransport);
        ImageButton forward=classicTransport(vodControls,471,row,R.drawable.player_forward,21,"Forward 30 seconds",()->seek(30000));
        ImageButton audio=classicTransport(vodControls,723,row,R.drawable.player_audio,20,"Audio",this::chooseAudio);
        captionsButton=classicTransport(vodControls,768,row,R.drawable.player_captions,20,"Captions",this::captions);
        ImageButton stop=classicTransport(vodControls,818,row,R.drawable.player_stop,19,"Stop",()->full(false));
        linkTransport(vodSeek,pauseButton,episodes,restart,back,pauseButton,forward,audio,captionsButton,stop);
        root.addOnLayoutChangeListener((view,left,top,right,bottom,oldLeft,oldTop,oldRight,oldBottom)->{
            if(right-left!=oldRight-oldLeft||bottom-top!=oldBottom-oldTop)layoutClassicControls(right-left,bottom-top);
        });
        refreshCaptionIcons();
    }
    private void linkTransport(SeekBar timeline,ImageButton centre,ImageButton... buttons){
        for(int index=0;index<buttons.length;index++){
            ImageButton button=buttons[index];
            button.setNextFocusLeftId(buttons[Math.max(0,index-1)].getId());
            button.setNextFocusRightId(buttons[Math.min(buttons.length-1,index+1)].getId());
            button.setNextFocusUpId(timeline==null?button.getId():timeline.getId());
            button.setNextFocusDownId(button.getId());
        }
        if(timeline!=null){
            timeline.setNextFocusUpId(timeline.getId());
            timeline.setNextFocusDownId(centre.getId());
        }
    }
    private void refreshVodProgress(){
        long duration=player.getDuration();
        vodSeek.setEnabled(player.isCurrentMediaItemSeekable());
        if(scrubbing)return;
        long position=player.getCurrentPosition();
        vodSeek.setProgress(duration>0?(int)Math.min(1000,position*1000/duration):0);
        vodElapsed.setText(clock(position));
        vodDuration.setText(duration>0?clock(duration):"–:–");
    }
    private static String clock(long ms){long seconds=Math.max(0,ms/1000);return seconds>=3600?String.format(java.util.Locale.ROOT,"%d:%02d:%02d",seconds/3600,(seconds/60)%60,seconds%60):String.format(java.util.Locale.ROOT,"%d:%02d",seconds/60,seconds%60);}
    private void armControls(){
        controlsHandler.removeCallbacks(dismissControls);
        long timeout=RemoteControlSettings.controlsTimeout(preferences);
        if(timeout>0&&fullscreen&&controlsShown&&player.isPlaying()&&!scrubbing)controlsHandler.postDelayed(dismissControls,timeout);
    }
    private void showControls(){
        if(!fullscreen||channelPanelShown||guidePanelShown)return;
        boolean onDemand=vodPlayback!=null;
        View focused=getCurrentFocus();
        View panel=onDemand?vodControls:liveControls;
        liveControls.setVisibility(onDemand?View.GONE:View.VISIBLE);
        vodControls.setVisibility(onDemand?View.VISIBLE:View.GONE);
        if(onDemand){
            syncPlaybackTitle();
            refreshVodProgress();
        }else refreshLiveRestart();
        refreshCaptionIcons();
        if(!controlsShown){
            controls.animate().withEndAction(null).cancel();
            controlsShown=true;
            controls.setVisibility(View.VISIBLE);
            controls.setAlpha(0);
            controls.animate().alpha(1).setDuration(140).start();
            setCaptionInset(onDemand?0.28f:0.24f);
        }
        if(focused==null||focused.getParent()!=panel)(onDemand?pauseButton:livePauseButton).requestFocus();
        armControls();
    }
    private void setCaptionInset(float fraction){
        if(video.getSubtitleView()!=null)video.getSubtitleView().setBottomPaddingFraction(fraction);
    }
    private void chooseAudio(){
        controlsHandler.removeCallbacks(dismissControls);
        java.util.ArrayList<String> labels=new java.util.ArrayList<>();
        java.util.ArrayList<TrackSelectionOverride> choices=new java.util.ArrayList<>();
        labels.add("Automatic");
        int checked=0;
        boolean automatic=player.getTrackSelectionParameters().overrides.values().stream()
            .noneMatch(override->override.getType()==C.TRACK_TYPE_AUDIO);
        for(Tracks.Group group:player.getCurrentTracks().getGroups()){
            if(group.getType()!=C.TRACK_TYPE_AUDIO)continue;
            for(int i=0;i<group.length;i++){
                if(!group.isTrackSupported(i))continue;
                Format format=group.getTrackFormat(i);
                String label=format.label;
                if(label==null||label.isEmpty()){
                    label=format.language==null?"Audio "+(choices.size()+1):java.util.Locale.forLanguageTag(format.language).getDisplayLanguage();
                }
                label=AudioTrackLabels.describe(label,format);
                labels.add(label);
                choices.add(new TrackSelectionOverride(group.getMediaTrackGroup(),i));
                if(!automatic&&group.isTrackSelected(i))checked=choices.size();
            }
        }
        AlertDialog.Builder dialog=new AlertDialog.Builder(this).setTitle("Audio");
        if(choices.isEmpty())dialog.setMessage("This source has no compatible audio track. Try another source.");
        else dialog.setSingleChoiceItems(labels.toArray(new String[0]),checked,(window,index)->{
            TrackSelectionParameters.Builder selection=player.getTrackSelectionParameters().buildUpon()
                .clearOverridesOfType(C.TRACK_TYPE_AUDIO).setTrackTypeDisabled(C.TRACK_TYPE_AUDIO,false);
            if(index>0)selection.setOverrideForType(choices.get(index-1));
            player.setTrackSelectionParameters(selection.build());
            window.dismiss();
        });
        playbackDialog=dialog.setNeutralButton("Audio Timing",(window,index)->playbackSettings.audioTiming())
            .setNegativeButton("Close",null).setOnDismissListener(window->armControls()).show();
    }
    private void captions(){
        controlsHandler.removeCallbacks(dismissControls);
        java.util.ArrayList<String> labels=new java.util.ArrayList<>();labels.add("Off");java.util.ArrayList<TrackSelectionOverride> choices=new java.util.ArrayList<>();java.util.ArrayList<String> languages=new java.util.ArrayList<>();int checked=0;
        for(Tracks.Group group:player.getCurrentTracks().getGroups())if(group.getType()==C.TRACK_TYPE_TEXT)for(int i=0;i<group.length;i++)if(group.isTrackSupported(i)){
            Format format=group.getTrackFormat(i);String language=format.language==null?"":format.language;String label=format.label;
            if(label==null||label.isEmpty())label=language.isEmpty()?"Captions":java.util.Locale.forLanguageTag(language).getDisplayLanguage();
            labels.add(label);languages.add(language);choices.add(new TrackSelectionOverride(group.getMediaTrackGroup(),i));if(group.isTrackSelected(i)&&!player.getTrackSelectionParameters().disabledTrackTypes.contains(C.TRACK_TYPE_TEXT))checked=choices.size();
        }
        playbackDialog=new AlertDialog.Builder(this).setTitle(choices.isEmpty()?"Captions · no tracks available":"Captions").setSingleChoiceItems(labels.toArray(new String[0]),checked,(dialog,index)->{
            TrackSelectionParameters.Builder selection=player.getTrackSelectionParameters().buildUpon().clearOverridesOfType(C.TRACK_TYPE_TEXT).setTrackTypeDisabled(C.TRACK_TYPE_TEXT,index==0);
            if(index>0){String language=languages.get(index-1);selection.setOverrideForType(choices.get(index-1)).setPreferredTextLanguage(language.isEmpty()?null:language);preferences.edit().putString("captions-language",language).apply();}
            player.setTrackSelectionParameters(selection.build());preferences.edit().putBoolean("captions-enabled",index>0).apply();refreshCaptionIcons();dialog.dismiss();
        }).setNeutralButton("Subtitle Timing",(d,w)->playbackSettings.subtitleTiming())
            .setNegativeButton("Cancel",null).setOnDismissListener(d->armControls()).show();
    }
    private void hideControls(){
        controlsHandler.removeCallbacks(dismissControls);
        boolean wasShown=controlsShown;
        controlsShown=false;
        controls.animate().withEndAction(null).cancel();
        setCaptionInset(0.08f);
        if(fullscreen&&wasShown){
            video.requestFocus();
            controls.animate().alpha(0).setDuration(140).withEndAction(()->{if(!controlsShown)controls.setVisibility(View.GONE);}).start();
        }else controls.setVisibility(View.GONE);
    }
    private void seek(long delta){if(player.isCurrentMediaItemSeekable()){player.seekTo(Math.max(0,Math.min(player.getDuration()==C.TIME_UNSET?Long.MAX_VALUE:player.getDuration(),player.getCurrentPosition()+delta)));armControls();}else{setPlaybackStatus("Seeking is unavailable for this stream.");showControls();}}
    private String resumeKey(TvItem item){return "vod-resume:"+(item.stremio?"STREMIO":item.provider.brand)+":"+item.asset;}
    private long resumePosition(TvItem item){return item.stremio?standalone.stremio.resume(item):preferences.getLong(resumeKey(item),0);}
    private void saveVodResume(){
        int state=player.getPlaybackState();
        MediaItem media=player.getCurrentMediaItem();
        if(vodPlayback==null||vodPlayback.live||state==Player.STATE_IDLE||state==Player.STATE_ENDED
            ||media==null||!vodPlayback.asset.equals(media.mediaId)||!player.isCurrentMediaItemSeekable())return;
        long position=player.getCurrentPosition(),duration=player.getDuration();
        if(vodPlayback.stremio){
            standalone.stremio.record(vodPlayback,position,duration,playbackStremioSession);
            return;
        }
        if(position<10000||(duration>0&&position>=duration-30000))preferences.edit().remove(resumeKey(vodPlayback)).apply();
        else preferences.edit().putLong(resumeKey(vodPlayback),position).apply();
        vod.saveResume(vodPlayback,position,duration);
    }
    private void changeChannel(int delta){if(vodPlayback!=null)return;if(channels.length()>0)tune((Math.max(selected,0)+delta+channels.length())%channels.length());}
    private static final class ProgrammeLabel {
        final String title;
        final long validUntil;

        ProgrammeLabel(String title,long validUntil){this.title=title;this.validUntil=validUntil;}
    }
    private String nowTitle(JSONObject channel){
        long now=System.currentTimeMillis();
        ProgrammeLabel cached=currentTitles.get(channel);
        if(cached!=null&&now<cached.validUntil)return cached.title;
        String title="Live TV · Programme information unavailable";
        long expires=now+30000;
        JSONArray schedule=channel.optJSONArray("schedule");
        if(schedule!=null)for(int i=0;i<schedule.length();i++){
            try{
                JSONObject programme=schedule.getJSONObject(i);
                long start=java.time.Instant.parse(programme.getString("start")).toEpochMilli();
                long end=java.time.Instant.parse(programme.getString("end")).toEpochMilli();
                if(start<=now&&end>now){
                    title=programme.optString("title");
                    expires=end;
                    break;
                }
                if(start>now)expires=Math.min(expires,start);
            }catch(Exception ignored){}
        }
        currentTitles.put(channel,new ProgrammeLabel(title,expires));
        return title;
    }
    private LiveProgramme guideProgramme(int index,long at,boolean exactStart){
        JSONObject channel=channels.optJSONObject(index);
        JSONArray schedule=channel==null?null:channel.optJSONArray("schedule");
        if(schedule==null)return null;
        for(int i=0;i<schedule.length();i++){
            JSONObject event=schedule.optJSONObject(i);
            if(event==null)continue;
            try{
                long start=java.time.Instant.parse(event.getString("start")).toEpochMilli();
                long end=java.time.Instant.parse(event.getString("end")).toEpochMilli();
                if(end>start&&(exactStart?at==start:start<=at&&at<end))
                    return new LiveProgramme(start,end,event.optString("title","Programme"));
            }catch(java.time.DateTimeException|JSONException ignored){}
        }
        return null;
    }
    private long programmePosition(LiveProgramme programme){
        if(programme==null||vodPlayback!=null||!player.isCurrentMediaItemLive()||!player.isCurrentMediaItemSeekable())
            return -1;
        Timeline timeline=player.getCurrentTimeline();
        if(timeline.isEmpty())return -1;
        Timeline.Window window=timeline.getWindow(player.getCurrentMediaItemIndex(),new Timeline.Window());
        return LiveProgrammeWindow.position(programme.start(),programme.end(),System.currentTimeMillis(),
            window.windowStartTimeMs,window.getDurationMs());
    }
    private void refreshLiveRestart(){
        boolean available=vodPlayback==null&&(replayingProgramme
            ||programmePosition(guideProgramme(selected,System.currentTimeMillis(),false))>=0);
        liveRestartButton.setVisibility(available?View.VISIBLE:View.GONE);
        if(!available)((TextView)liveRestartButton.getTag()).setVisibility(View.INVISIBLE);
        String label=replayingProgramme?"Go Live":"Start Over";
        liveRestartButton.setContentDescription(label);
        ((TextView)liveRestartButton.getTag()).setText(label);
        livePauseButton.setNextFocusLeftId(available?liveRestartButton.getId():livePauseButton.getId());
    }
    private void seekProgramme(LiveProgramme programme){
        long position=programmePosition(programme);
        if(position<0){
            setPlaybackStatus("This programme is outside the channel’s available replay window.");
            showControls();
            return;
        }
        replayingProgramme=true;
        player.seekTo(position);
        player.play();
        programmeTitle.setText(programme.title());
        setPlaybackStatus("");
        refreshLiveRestart();
        armControls();
    }
    private void startOverOrLive(){
        if(!replayingProgramme){
            LiveProgramme current=guideProgramme(selected,System.currentTimeMillis(),false);
            if(current!=null)seekProgramme(current);
            return;
        }
        replayingProgramme=false;
        player.seekToDefaultPosition();
        player.play();
        JSONObject channel=channels.optJSONObject(selected);
        if(channel!=null)programmeTitle.setText(nowTitle(channel));
        refreshLiveRestart();
        if(liveRestartButton.getVisibility()!=View.VISIBLE)livePauseButton.requestFocus();
    }
    private void openGuideProgramme(int index,long start){
        LiveProgramme programme=guideProgramme(index,start,true);
        if(programme==null)return;
        long now=System.currentTimeMillis();
        AlertDialog.Builder dialog=new AlertDialog.Builder(this).setTitle(programme.title())
            .setNegativeButton("Close",null);
        if(start>now){
            dialog.setMessage(java.time.Instant.ofEpochMilli(start).atZone(java.time.ZoneId.systemDefault())
                .format(java.time.format.DateTimeFormatter.ofPattern("EEE d MMM · h:mm a")));
        }else{
            boolean alreadyPlaying=selected==index&&vodPlayback==null&&player.getMediaItemCount()>0;
            boolean available=!alreadyPlaying||programmePosition(programme)>=0;
            if(available)dialog.setPositiveButton(programme.end()<=now?"Watch from Start":"Start Over",(d,w)->{
                if(alreadyPlaying&&selected==index&&vodPlayback==null){
                    full(true);
                    seekProgramme(programme);
                }else tune(index,programme);
            });
            else dialog.setMessage("This programme is outside the channel’s available replay window.");
            dialog.setNeutralButton("Watch Live",(d,w)->{
                if(alreadyPlaying&&selected==index&&vodPlayback==null){
                    full(true);
                    if(replayingProgramme)startOverOrLive();
                }else tune(index);
            });
        }
        playbackDialog=dialog.show();
    }
    private void createChannelPanel(){
        channelPanel=new LinearLayout(this);channelPanel.setOrientation(LinearLayout.VERTICAL);channelPanel.setPadding(dp(18),dp(24),dp(18),dp(18));channelPanel.setBackgroundColor(0xF50A245F);
        TextView title=new TextView(this);title.setText("Channels  ·  On now");title.setTextSize(23);title.setTextColor(Color.WHITE);title.setPadding(dp(10),0,0,dp(8));channelPanel.addView(title);
        TextView hint=new TextView(this);hint.setText("↑ ↓ Browse   OK Watch   Back Close");hint.setTextSize(12);hint.setTextColor(0xFF8D9FB7);hint.setPadding(dp(10),0,0,dp(16));channelPanel.addView(hint);
        channelList=new ListView(this);channelList.setDivider(null);channelList.setCacheColorHint(Color.TRANSPARENT);channelList.setSelector(new android.graphics.drawable.ColorDrawable(0xFF2B5F9E));channelList.setItemsCanFocus(false);
        channelPanel.addView(channelList,new LinearLayout.LayoutParams(-1,0,1));
        channelList.setOnItemClickListener((parent,view,index,id)->{hideChannelPanel();tune(index);hideControls();});
        FrameLayout.LayoutParams params=new FrameLayout.LayoutParams(dp(410),-1,Gravity.LEFT);root.addView(channelPanel,params);channelPanel.setVisibility(View.GONE);
    }
    private void showChannelPanel(){
        if(!fullscreen||channels.length()==0)return;
        hideGuidePanel();hideControls();channelPanel.animate().withEndAction(null).cancel();channelPanelShown=true;
        channelList.setAdapter(new BaseAdapter(){
            public int getCount(){return channels.length();}public Object getItem(int position){return channels.optJSONObject(position);}public long getItemId(int position){return position;}
            public View getView(int position,View recycled,android.view.ViewGroup parent){
                LinearLayout row;TextView station,programme;ImageView artwork;
                if(recycled instanceof LinearLayout){row=(LinearLayout)recycled;artwork=(ImageView)row.getChildAt(0);LinearLayout text=(LinearLayout)row.getChildAt(1);station=(TextView)text.getChildAt(0);programme=(TextView)text.getChildAt(1);}
                else{row=new LinearLayout(TvWebActivity.this);row.setGravity(Gravity.CENTER_VERTICAL);row.setPadding(dp(12),dp(11),dp(12),dp(11));
                    artwork=new ImageView(TvWebActivity.this);artwork.setScaleType(ImageView.ScaleType.FIT_CENTER);LinearLayout.LayoutParams artParams=new LinearLayout.LayoutParams(dp(54),dp(38));artParams.rightMargin=dp(12);row.addView(artwork,artParams);
                    LinearLayout text=new LinearLayout(TvWebActivity.this);text.setOrientation(LinearLayout.VERTICAL);row.addView(text,new LinearLayout.LayoutParams(0,-2,1));
                    station=new TextView(TvWebActivity.this);station.setTextSize(16);station.setTextColor(Color.WHITE);station.setMaxLines(1);station.setEllipsize(android.text.TextUtils.TruncateAt.END);text.addView(station);
                    programme=new TextView(TvWebActivity.this);programme.setTextSize(13);programme.setTextColor(0xFFB3C1D4);programme.setPadding(0,dp(5),0,0);programme.setMaxLines(2);programme.setEllipsize(android.text.TextUtils.TruncateAt.END);programme.setBreakStrategy(android.text.Layout.BREAK_STRATEGY_HIGH_QUALITY);text.addView(programme);}
                JSONObject c=channels.optJSONObject(position);String number=c.isNull("number")?"":c.optString("number")+"  ·  ";
                cache.bind(artwork,c,artworkBase());
                station.setText((position==selected?"▶  ":"")+number+c.optString("name"));station.setTextColor(position==selected?0xFFF2DA47:Color.WHITE);programme.setText(nowTitle(c));return row;
            }
        });
        channelPanel.setVisibility(View.VISIBLE);channelPanel.setAlpha(0);channelPanel.setTranslationX(-dp(24));channelPanel.animate().alpha(1).translationX(0).setDuration(180).start();channelList.requestFocus();channelList.setSelection(Math.max(0,selected));
    }
    private void hideChannelPanel(){channelPanelShown=false;channelPanel.animate().withEndAction(null).cancel();channelPanel.setVisibility(View.GONE);if(fullscreen)video.requestFocus();}
    private void playingGuide(){if(!fullscreen)return;showGuidePanel();}
    private void createGuidePanel(){
        guidePanel=new LinearLayout(this);guidePanel.setOrientation(LinearLayout.VERTICAL);guidePanel.setPadding(dp(22),dp(24),dp(22),dp(18));guidePanel.setBackgroundColor(0xF50A245F);
        LinearLayout station=new LinearLayout(this);station.setGravity(Gravity.CENTER_VERTICAL);guidePanel.addView(station);
        guideLogo=new ImageView(this);guideLogo.setScaleType(ImageView.ScaleType.FIT_CENTER);station.addView(guideLogo,new LinearLayout.LayoutParams(dp(64),dp(40)));
        guideHeading=new TextView(this);guideHeading.setTextSize(20);guideHeading.setTextColor(Color.WHITE);guideHeading.setPadding(dp(12),0,0,0);guideHeading.setMaxLines(2);station.addView(guideHeading,new LinearLayout.LayoutParams(0,-2,1));
        TextView hint=new TextView(this);hint.setText("PROGRAMME GUIDE   ·   ↑ ↓ Browse   OK Options   Back Close");hint.setTextSize(11);hint.setTextColor(0xFF8D9FB7);hint.setPadding(0,dp(18),0,dp(12));guidePanel.addView(hint);
        guideList=new ListView(this);guideList.setDivider(null);guideList.setCacheColorHint(Color.TRANSPARENT);guideList.setSelector(new android.graphics.drawable.ColorDrawable(0xFF2B5F9E));guidePanel.addView(guideList,new LinearLayout.LayoutParams(-1,0,1));
        guideDescription=new TextView(this);guideDescription.setTextSize(14);guideDescription.setTextColor(0xFFB3C1D4);guideDescription.setPadding(dp(8),dp(14),dp(8),0);guideDescription.setMaxLines(5);guideDescription.setMinLines(3);guideDescription.setEllipsize(android.text.TextUtils.TruncateAt.END);guideDescription.setBreakStrategy(android.text.Layout.BREAK_STRATEGY_HIGH_QUALITY);guideDescription.setHyphenationFrequency(android.text.Layout.HYPHENATION_FREQUENCY_NORMAL);guidePanel.addView(guideDescription);
        root.addView(guidePanel,new FrameLayout.LayoutParams(dp(440),-1,Gravity.RIGHT));guidePanel.setVisibility(View.GONE);
    }
    private String programmeTime(JSONObject row){try{java.time.format.DateTimeFormatter format=java.time.format.DateTimeFormatter.ofPattern("h:mm a",java.util.Locale.getDefault()).withZone(java.time.ZoneId.systemDefault());long start=java.time.Instant.parse(row.getString("start")).toEpochMilli(),end=java.time.Instant.parse(row.getString("end")).toEpochMilli();return (start<=System.currentTimeMillis()&&end>System.currentTimeMillis()?"ON NOW  ·  ":"")+format.format(java.time.Instant.ofEpochMilli(start))+" – "+format.format(java.time.Instant.ofEpochMilli(end));}catch(Exception ignored){return "";}}
    private void showGuidePanel(){
        if(guidePanelShown){hideGuidePanel();return;}if(!fullscreen||selected<0||selected>=channels.length())return;
        hideChannelPanel();hideControls();JSONObject channel=channels.optJSONObject(selected);
        guideHeading.setText((channel.isNull("number")?"":channel.optString("number")+" · ")+channel.optString("name"));cache.bind(guideLogo,channel,artworkBase());
        java.util.ArrayList<JSONObject> programmes=new java.util.ArrayList<>();JSONArray schedule=channel.optJSONArray("schedule");
        long now=System.currentTimeMillis();
        if(schedule!=null)for(int i=0;i<schedule.length();i++)try{
            JSONObject row=schedule.getJSONObject(i);
            long start=java.time.Instant.parse(row.getString("start")).toEpochMilli();
            long end=java.time.Instant.parse(row.getString("end")).toEpochMilli();
            if(end>now||programmePosition(new LiveProgramme(start,end,""))>=0)programmes.add(row);
        }catch(java.time.DateTimeException|JSONException ignored){}
        programmes.sort((a,b)->a.optString("start").compareTo(b.optString("start")));
        int currentRow=0;
        for(int i=0;i<programmes.size();i++){
            if(java.time.Instant.parse(programmes.get(i).optString("end")).toEpochMilli()>now){currentRow=i;break;}
        }
        guideDescription.setText(programmes.isEmpty()?"No upcoming programme information is available. Refresh the main guide to request updated schedules.":programmes.get(currentRow).optString("description","No description available."));
        guideList.setAdapter(new BaseAdapter(){public int getCount(){return programmes.size();}public Object getItem(int p){return programmes.get(p);}public long getItemId(int p){return p;}
            public View getView(int p,View recycled,android.view.ViewGroup parent){LinearLayout row;TextView time,title;
                if(recycled instanceof LinearLayout){row=(LinearLayout)recycled;time=(TextView)row.getChildAt(0);title=(TextView)row.getChildAt(1);}
                else{row=new LinearLayout(TvWebActivity.this);row.setOrientation(LinearLayout.VERTICAL);row.setPadding(dp(12),dp(12),dp(12),dp(12));time=new TextView(TvWebActivity.this);time.setTextSize(12);time.setTextColor(0xFFF2DA47);row.addView(time);title=new TextView(TvWebActivity.this);title.setTextSize(16);title.setTextColor(Color.WHITE);title.setPadding(0,dp(5),0,0);title.setMaxLines(2);title.setEllipsize(android.text.TextUtils.TruncateAt.END);title.setBreakStrategy(android.text.Layout.BREAK_STRATEGY_HIGH_QUALITY);row.addView(title);}
                time.setText(programmeTime(programmes.get(p)));title.setText(programmes.get(p).optString("title"));return row;}
        });
        guideList.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener(){public void onNothingSelected(AdapterView<?> parent){}public void onItemSelected(AdapterView<?> parent,View view,int p,long id){guideDescription.setText(programmes.get(p).optString("description","No description available."));}});
        guideList.setOnItemClickListener((parent,view,p,id)->openSelectedGuideProgramme(programmes.get(p)));
        guidePanel.animate().withEndAction(null).cancel();guidePanelShown=true;guidePanel.setVisibility(View.VISIBLE);guidePanel.setAlpha(0);guidePanel.setTranslationX(dp(24));guidePanel.animate().alpha(1).translationX(0).setDuration(180).start();guideList.requestFocus();guideList.setSelection(currentRow);
    }
    private void openSelectedGuideProgramme(JSONObject programme){
        hideGuidePanel();
        openGuideProgramme(selected,java.time.Instant.parse(programme.optString("start")).toEpochMilli());
    }
    private void hideGuidePanel(){if(guidePanel==null)return;guidePanelShown=false;guidePanel.animate().withEndAction(null).cancel();guidePanel.setVisibility(View.GONE);if(fullscreen)video.requestFocus();}
    private static LanRemote.Reply companionError(int code,String message){
        return LanRemote.Reply.json(code,"{\"error\":"+JSONObject.quote(message)+"}");
    }

    private static LanRemote.Reply companionMessage(String message){
        return LanRemote.Reply.json(200,"{\"message\":"+JSONObject.quote(message)+"}");
    }

    private LanRemote.Reply companionRequest(String method,String path,java.util.Map<String,String> query,String body){
        if(destroyed)return companionError(503,"Open FauxIQ on the TV.");
        try{
            switch(path){
                case "/api/guide": {
                    if(parental.protectedSection(ParentalControls.LIVE_TV))
                        return companionError(403,"Live TV is PIN-protected. Use FauxIQ on the TV.");
                    int offset=Integer.parseInt(query.getOrDefault("offset","0"));
                    long at=Long.parseLong(query.getOrDefault("at","0"));
                    if(offset<0||offset>5000)return companionError(400,"Choose a valid guide page.");
                    boolean sportsLocked=parental.protectedSection(ParentalControls.SPORTS);
                    JSONObject page=CompanionGuide.page(channels,at,offset,
                        channel->!sportsLocked||!CompanionGuide.sports(channel),this::companionLogo);
                    return LanRemote.Reply.json(200,page.toString());
                }
                case "/api/box-office": return companionBrowse(query);
                case "/api/player": return companionOnTv(this::companionPlayer);
                case "/api/action": {
                    JSONObject value=new JSONObject(body);
                    String action=value.getString("action");
                    String id=value.optString("id");
                    if(action.equals("remote-key")&&id.length()<=16)
                        return companionOnTv(()->companionRemoteKey(id));
                    if(id.length()>64||!(action.equals("play")||action.equals("tune")||action.equals("toggle")
                            ||action.equals("stop")||action.equals("remove-resume")||action.equals("mark-season-watched")))
                        return companionError(400,"Choose a valid companion action.");
                    if(action.equals("remove-resume"))return companionRemoveResume(id);
                    if(action.equals("mark-season-watched"))return companionMarkSeasonWatched(id);
                    return companionOnTv(()->companionPlayback(action,id));
                }
                default: {
                    if(!path.startsWith("/logos/"))return companionError(404,"This page is unavailable.");
                    try(InputStream input=getAssets().open(path.substring(1))){
                        ByteArrayOutputStream bytes=new ByteArrayOutputStream();
                        byte[] buffer=new byte[8192];
                        int length;
                        while((length=input.read(buffer))!=-1){
                            if(bytes.size()+length>2*1024*1024)return companionError(404,"Artwork is unavailable.");
                            bytes.write(buffer,0,length);
                        }
                        return new LanRemote.Reply(200,"image/png",bytes.toByteArray());
                    }catch(IOException missing){return companionError(404,"Artwork is unavailable.");}
                }
            }
        }catch(JSONException|NumberFormatException invalid){return companionError(400,"The companion request was invalid.");}
    }

    private String companionLogo(JSONObject channel){
        String bundled=cache.asset(channel);
        return bundled.isEmpty()?CompanionCatalogue.channelArtwork(channel.optString("logo")):bundled;
    }

    private String companionSportsAccount(){
        return standalone.kayo.signedIn()?"signed-in:"+standalone.kayo.user:"signed-out";
    }

    private LanRemote.Reply companionBrowse(java.util.Map<String,String> query){
        String section=query.getOrDefault("section","movies");
        String handle=query.getOrDefault("parent","");
        String search=query.getOrDefault("q","").trim();
        if(!CompanionCatalogue.SECTIONS.contains(section)||handle.length()>64||search.length()>160)
            return companionError(400,"Choose a valid catalogue or search.");
        boolean sports=section.startsWith("sports-");
        int lock=sports?ParentalControls.SPORTS:ParentalControls.BOX_OFFICE;
        if(parental.protectedSection(lock))return companionError(403,"This section is PIN-protected. Use FauxIQ on the TV.");
        if(!(sports?standalone.kayo.signedIn():standalone.stremio.signedIn()))
            return companionError(409,sports?"Connect your Hubbl sports subscription on the TV.":"Connect your Stremio account in Box Office on the TV.");
        int session=standalone.stremio.sessionGeneration();
        String sportsAccount=companionSportsAccount();
        String parent=handle.isEmpty()?"":companionCatalogue.resolve(section,handle,false,false,session,sportsAccount);
        if(!handle.isEmpty()&&parent.isEmpty())return companionError(409,"This selection expired. Open the catalogue again.");
        if(section.equals("search")&&parent.isEmpty()&&search.isEmpty())return companionError(400,"Enter a movie or show title.");
        if(!companionBrowsing.tryAcquire())return companionError(429,"Box Office is still loading. Try again in a moment.");
        try{
            JSONObject page=section.equals("search")&&parent.isEmpty()?standalone.stremio.search(search):vod.browse(section,parent,false);
            if(session!=standalone.stremio.sessionGeneration()||!sportsAccount.equals(companionSportsAccount()))
                return companionError(409,"The TV account changed. Open the catalogue again.");
            if(parental.protectedSection(lock))return companionError(403,"This section is PIN-protected. Use FauxIQ on the TV.");
            if(section.equals("continue")&&parent.isEmpty())vod.refreshContinue(false,null);
            return LanRemote.Reply.json(200,companionCatalogue.page(page,section,session,sportsAccount).toString());
        }catch(Exception error){
            return companionError(502,sports?"Sports could not load. Check your connection and subscription on the TV.":"Box Office could not load. Try another title or check your add-ons on the TV.");
        }finally{companionBrowsing.release();}
    }

    private LanRemote.Reply companionOnTv(Callable<LanRemote.Reply> operation){
        FutureTask<LanRemote.Reply> task=new FutureTask<>(operation);
        runOnUiThread(task);
        try{return task.get(2,TimeUnit.SECONDS);}
        catch(InterruptedException interrupted){
            task.cancel(false);
            Thread.currentThread().interrupt();
            return companionError(503,"FauxIQ is unavailable right now.");
        }catch(TimeoutException timeout){
            task.cancel(false);
            return companionError(504,"The TV did not respond. Try again.");
        }catch(ExecutionException failed){return companionError(500,"The TV could not complete that action.");}
    }

    private LanRemote.Reply companionPlayer()throws JSONException{
        boolean active=!destroyed&&foreground&&(fullscreen||miniPlayback);
        int section=vodPlayback!=null?vodSection(vodPlayback):channelSection(selected);
        boolean locked=active&&parental.protectedSection(section);
        String title=active&&!locked?CompanionCatalogue.text(playbackTitle.getText().toString(),200):"";
        JSONObject channel=active&&!locked&&vodPlayback==null?channels.optJSONObject(selected):null;
        String logo=channel==null?"":companionLogo(channel);
        String state=!foreground||destroyed?"away":!active?"idle":locked?"locked":
            player.getPlayerError()!=null?"error":player.isPlaying()?"playing":
            player.getPlaybackState()==Player.STATE_ENDED?"ended":
            player.getPlaybackState()==Player.STATE_READY&&!player.getPlayWhenReady()?"paused":"connecting";
        return LanRemote.Reply.json(200,Provider.obj("title",title,"logo",logo,"state",state,
            "canControl",active&&!locked&&hasWindowFocus(),
            "watchRevision",parental.protectedSection(ParentalControls.BOX_OFFICE)?0:watchRevision.get()).toString());
    }

    private LanRemote.Reply companionPlayback(String action,String id){
        if(destroyed||!foreground||!hasWindowFocus())
            return companionError(409,"Return to the main FauxIQ screen on the TV.");
        if(action.equals("tune")){
            JSONArray lineup=channels;
            for(int index=0;index<lineup.length();index++){
                JSONObject channel=lineup.optJSONObject(index);
                if(channel==null||!CompanionGuide.channelId(channel).equals(id))continue;
                if(parental.protectedSection(channelSection(index)))
                    return companionError(403,"This channel is PIN-protected. Use FauxIQ on the TV.");
                tune(index);
                return companionMessage("Opening "+CompanionCatalogue.text(channel.optString("name","channel"),120)+" on the TV.");
            }
            return companionError(404,"This channel is no longer in the guide. Refresh the page.");
        }
        if(action.equals("play")){
            String selection=companionCatalogue.resolve(null,id,true,false,standalone.stremio.sessionGeneration(),companionSportsAccount());
            TvItem item=selection.isEmpty()?null:vod.item(selection);
            if(item==null)return companionError(404,"This source expired. Reopen the title.");
            if(parental.protectedSection(vodSection(item)))return companionError(403,"This title is PIN-protected. Use FauxIQ on the TV.");
            if(item.stremio?!standalone.stremio.signedIn():item.provider==null||!item.provider.signedIn())
                return companionError(409,"Connect the account on the TV first.");
            saveVodResume();
            vodPlayback=item;
            playNative(item,-1);
            return companionMessage("Opening "+CompanionCatalogue.text(item.name,120)+" on the TV.");
        }
        return companionTransport(action);
    }

    private LanRemote.Reply companionRemoteKey(String key){
        if(destroyed||!foreground)
            return companionError(409,"Open FauxIQ on the TV to use the remote.");
        if(!hasWindowFocus())
            return companionError(409,"Finish the prompt on the TV to use the browser remote.");
        if((fullscreen||miniPlayback)&&parental.protectedSection(vodPlayback!=null?vodSection(vodPlayback):channelSection(selected)))
            return companionError(403,"Playback is PIN-protected. Use FauxIQ on the TV.");
        int code=switch(key){
            case "up" -> KeyEvent.KEYCODE_DPAD_UP;
            case "down" -> KeyEvent.KEYCODE_DPAD_DOWN;
            case "left" -> KeyEvent.KEYCODE_DPAD_LEFT;
            case "right" -> KeyEvent.KEYCODE_DPAD_RIGHT;
            case "ok" -> KeyEvent.KEYCODE_DPAD_CENTER;
            case "back" -> KeyEvent.KEYCODE_BACK;
            case "enter" -> KeyEvent.KEYCODE_ENTER;
            case "0","1","2","3","4","5","6","7","8","9" -> KeyEvent.KEYCODE_0+key.charAt(0)-'0';
            default -> KeyEvent.KEYCODE_UNKNOWN;
        };
        if(code==KeyEvent.KEYCODE_UNKNOWN)return switch(key){
            case "play","pause","stop","rewind","fast-forward" -> companionTransport(key);
            case "play-pause" -> companionTransport("toggle");
            default -> companionError(400,"Choose a valid remote button.");
        };
        long now=SystemClock.uptimeMillis();
        dispatchKeyEvent(new KeyEvent(now,now,KeyEvent.ACTION_DOWN,code,0));
        dispatchKeyEvent(new KeyEvent(now,now,KeyEvent.ACTION_UP,code,0));
        return LanRemote.Reply.json(200,"{}");
    }

    private LanRemote.Reply companionTransport(String action){
        if(!fullscreen&&!miniPlayback)return companionError(409,"There is no active playback on the TV.");
        if(parental.protectedSection(vodPlayback!=null?vodSection(vodPlayback):channelSection(selected)))
            return companionError(403,"Playback is PIN-protected. Use FauxIQ on the TV.");
        if(action.equals("stop")){
            full(false);
            return companionMessage("Playback stopped.");
        }
        if(player.getMediaItemCount()==0)return companionError(409,"The TV is still connecting to this source.");
        switch(action){
            case "play" -> playTransport();
            case "pause" -> player.pause();
            case "rewind","fast-forward" -> {
                if(vodPlayback==null||!player.isCurrentMediaItemSeekable())
                    return companionError(409,"30-second skips are available for seekable on-demand video.");
                seek(action.equals("rewind")?-30000:30000);
                return LanRemote.Reply.json(200,"{}");
            }
            default -> toggleTransport();
        }
        return companionMessage(player.getPlayWhenReady()?"Playing on the TV.":"Paused on the TV.");
    }

    private LanRemote.Reply companionRemoveResume(String id){
        if(parental.protectedSection(ParentalControls.BOX_OFFICE))
            return companionError(403,"Box Office is PIN-protected. Use FauxIQ on the TV.");
        String selection=companionCatalogue.resolve(null,id,false,true,standalone.stremio.sessionGeneration(),companionSportsAccount());
        if(!selection.startsWith("stremio:")||!standalone.stremio.signedIn())
            return companionError(404,"This bookmark expired. Reopen Continue Watching.");
        try{
            standalone.stremio.removeFromContinue(selection);
            js("window.resumeRemoved?.("+JSONObject.quote(selection)+",'')");
            return companionMessage("Removed from Continue Watching.");
        }catch(Exception failure){return companionError(409,"This bookmark could not be removed. Reopen Continue Watching.");}
    }

    private LanRemote.Reply companionMarkSeasonWatched(String id){
        if(parental.protectedSection(ParentalControls.BOX_OFFICE))
            return companionError(403,"Box Office is PIN-protected. Use FauxIQ on the TV.");
        int session=standalone.stremio.sessionGeneration();
        String selection=companionCatalogue.resolve(null,id,false,false,session,companionSportsAccount());
        if(!selection.startsWith("stremio:")||!standalone.stremio.signedIn())
            return companionError(404,"This season expired. Reopen TV Shows.");
        try{
            int count=standalone.stremio.markSeasonWatched(selection,session);
            long revision=watchRevision.incrementAndGet();
            js("window.seasonWatchResult?.("+JSONObject.quote(selection)+","+count+",'')");
            String message="Marked "+count+(count==1?" episode":" episodes")+" as watched.";
            return LanRemote.Reply.json(200,Provider.obj("message",message,"count",count,"watchRevision",revision).toString());
        }catch(Exception failure){
            return companionError(409,"Could not update this season. Reopen it and try again.");
        }
    }

    private void js(String script){runOnUiThread(()->{if(!destroyed)web.evaluateJavascript(script,null);});}
    private Uri resource(String path,String prefix){
        if(!path.startsWith(prefix)||path.startsWith("//")||path.contains("\\"))throw new IllegalArgumentException("Invalid channel URL");
        Uri result=Uri.parse(gateway+path);
        if(!Uri.parse(gateway).getAuthority().equals(result.getAuthority()))throw new IllegalArgumentException("Invalid gateway URL");
        return result;
    }
    private void refresh(){
        if(refreshing)return;refreshing=true;
        final int expected=++generation;final String base=sourceKey();final boolean direct=isStandalone();final String region=region();
        if(channels.length()==0)js("window.message('Loading guide…')");
        network.execute(()->{
            try{
                if(direct){
                    StandaloneTv.Guide guide=standalone.channels(region);
                    JSONArray lineup=numberedLineup(guide.channels);
                    String displayLineup=encodeDisplayLineup(lineup);
                    cache.saveCatalogue(base,lineup);
                    runOnUiThread(()->{
                        if(destroyed||expected!=generation)return;
                        refreshing=false;
                        applyLineup(lineup,displayLineup);
                        restoreLast();
                        if(!guide.warning.isEmpty())js("window.message("+JSONObject.quote(guide.warning)+")");
                    });
                    return;
                }
                HttpURLConnection connection=(HttpURLConnection)new URL(base+"/api/channels").openConnection();
                connection.setConnectTimeout(15000);connection.setReadTimeout(60000);
                JSONArray data;
                try{
                    if(connection.getResponseCode()!=200)throw new IOException("HTTP "+connection.getResponseCode());
                    ByteArrayOutputStream bytes=new ByteArrayOutputStream();
                    try(InputStream input=connection.getInputStream()){byte[] buffer=new byte[8192];int n;while((n=input.read(buffer))!=-1){bytes.write(buffer,0,n);if(bytes.size()>12000000)throw new IOException("Guide too large");}}
                    data=new JSONArray(bytes.toString("UTF-8"));
                }finally{connection.disconnect();}
                JSONArray lineup=numberedLineup(data);
                String displayLineup=encodeDisplayLineup(lineup);
                cache.saveCatalogue(base,lineup);
                runOnUiThread(()->{
                    if(destroyed||expected!=generation)return;
                    refreshing=false;applyLineup(lineup,displayLineup);restoreLast();
                });
            }catch(Exception error){runOnUiThread(()->{if(destroyed||expected!=generation)return;refreshing=false;String message=direct?"Guide refresh unavailable. Check your internet connection and Accounts; cached channels remain available.":"Guide refresh unavailable. Check the gateway address and connection; cached channels remain available.";js("window.message("+JSONObject.quote(message)+")");});}
        });
    }
    private void startup(){
        if(webReady)return;webReady=true;loadSource();
        if(LauncherActions.isHomeIntent(getIntent()))showLauncherHome();
        else if(isStandalone()&&!standalone.signedIn())controlsHandler.postDelayed(()->{
            if(!destroyed&&foreground&&!LauncherActions.isHomeIntent(getIntent()))loginDialog();
        },500);
    }
    private void showLauncherHome(){
        showLauncherHome(preferences.getString(LAST_HOME_TAB,"apps"));
    }
    private void showLauncherHome(String tab){
        updateSettings.dismiss();
        resumePlayback=false;
        if(fullscreen||miniPlayback)full(false);
        if(exitDialog!=null)exitDialog.dismiss();
        if(playbackDialog!=null)playbackDialog.dismiss();
        if(hubblDialog!=null)hubblDialog.dismiss();
        if(stremioDialog!=null)stremioDialog.dismiss();
        if(sbsPairDialog!=null)sbsPairDialog.dismiss();
        if(appMenu!=null)appMenu.dismiss();
        web.requestFocus();
        js("window.cancelChannelDigits?.();window.openLauncherHome?.("+JSONObject.quote(tab)+")");
    }
    private boolean isStandalone(){return !"gateway".equals(preferences.getString("mode","standalone"));}
    private String region(){return preferences.getString("region","Melbourne");}
    private String sourceKey(){return isStandalone()?"standalone:"+region():gateway;}
    private String artworkBase(){return isStandalone()?ORIGIN:gateway;}
    private void loadSource(){
        String base=sourceKey();
        int expected=generation;
        network.execute(()->{
            JSONArray loaded=null;
            String encoded="";
            try{
                JSONArray saved=cache.catalogue(base);
                if(saved!=null){
                    loaded=numberedLineup(saved);
                    encoded=encodeDisplayLineup(loaded);
                }
            }catch(Exception ignored){}
            final JSONArray cachedLineup=loaded;
            final String displayLineup=encoded;
            runOnUiThread(()->{
                if(destroyed||expected!=generation||!sourceKey().equals(base))return;
                if(cachedLineup!=null&&channels.length()==0){
                    applyLineup(cachedLineup,displayLineup);
                    restoreLast();
                }
                refresh();
            });
        });
    }
    private String encodeDisplayLineup(JSONArray lineup)throws JSONException{
        JSONArray display=new JSONArray();
        String[] fields={"name","provider","number","logo","stream","schedule"};
        for(int i=0;i<lineup.length();i++){
            JSONObject channel=lineup.getJSONObject(i),entry=new JSONObject();
            for(String field:fields)if(channel.has(field))entry.put(field,channel.get(field));
            entry.put("app_logo",cache.asset(channel));
            display.put(entry);
        }
        return display.toString();
    }
    private void resetSource(){full(false);vod.clear();generation++;refreshing=false;restoreAttempted=false;channels=new JSONArray();currentTitles.clear();js("window.clearChannels()");loadSource();}
    private void applyLineup(JSONArray lineup,String displayLineup){
        String current=selected>=0&&selected<channels.length()?channels.optJSONObject(selected).optString("stream"):"";
        channels=lineup;currentTitles.clear();selected=-1;for(int i=0;i<channels.length();i++)if(channels.optJSONObject(i).optString("stream").equals(current))selected=i;
        calendarTasks.execute(()->{
            if(destroyed||channels!=lineup)return;
            sportsIndex(lineup);
            runOnUiThread(()->{
                if(!destroyed&&foreground&&catalogueVisible&&channels==lineup
                        &&!parental.locked(ParentalControls.SPORTS|ParentalControls.LIVE_TV))
                    js("window.refreshSportsCalendar?.()");
            });
        });
        js("window.setChannels("+displayLineup+","+JSONObject.quote(artworkBase())+")");if(selected>=0&&vodPlayback==null&&player.getPlaybackState()!=Player.STATE_IDLE)js("window.playing("+selected+")");
        // Close stale adapter indices without interrupting video during a refresh.
        if(channelPanelShown)hideChannelPanel();if(guidePanelShown)hideGuidePanel();
    }
    // Called on calendarTasks. applyLineup publishes a new snapshot for each refresh.
    private SportsCalendar.Index sportsIndex(JSONArray lineup){
        if(calendarLineup!=lineup){
            calendarIndex=SportsCalendar.index(lineup);
            calendarLineup=lineup;
        }
        return calendarIndex;
    }
    private void restoreLast(){
        if(restoreAttempted||channels.length()==0)return;
        String last=preferences.getString("last-stream:"+sourceKey(),"");
        if(last.isEmpty()){restoreAttempted=true;return;}
        for(int i=0;i<channels.length();i++)if(last.equals(channels.optJSONObject(i).optString("stream"))){restoreAttempted=true;js("window.rememberChannel?.("+JSONObject.quote(last)+")");return;}
    }
    private JSONArray numberedLineup(JSONArray source)throws Exception{
        JSONObject numbers;
        try(BufferedReader reader=new BufferedReader(new InputStreamReader(getAssets().open("channel-numbers.json"),java.nio.charset.StandardCharsets.UTF_8))){StringBuilder json=new StringBuilder();String line;while((line=reader.readLine())!=null)json.append(line);numbers=new JSONObject(json.toString());}
        java.util.ArrayList<JSONObject> result=new java.util.ArrayList<>();boolean sportsNews=false;
        for(int i=0;i<source.length();i++){
            JSONObject channel=source.getJSONObject(i);String name=Numbers.channelKey(channel.optString("name"));
            if(isStandalone()&&!"freeview".equals(channel.optString("provider"))){Provider p=standalone.provider(channel.optString("provider"));if(p==null||!p.signedIn())continue;}
            if(name.replaceAll("[^a-z0-9]","").equals("csichannel"))continue;
            if(name.replaceAll("[^a-z0-9]","").equals("foxsportsnews")){if(sportsNews)continue;sportsNews=true;}
            if(!"freeview".equals(channel.optString("provider"))&&numbers.has(name))channel.put("number",numbers.getInt(name));
            channel.put("app_logo",cache.asset(channel));
            result.add(channel);
        }
        result.sort((a,b)->Integer.compare(a.optInt("number",9999),b.optInt("number",9999)));
        JSONArray sorted=new JSONArray();for(JSONObject channel:result)sorted.put(channel);return sorted;
    }
    private void logo(JSONObject channel){cache.bind(playbackLogo,channel,artworkBase());}
    // All requests and lock operations for one subscription stay ordered. The other
    // subscription and broadcast channels can connect independently.
    private static final class PaidPlaybackWorker {
        final ExecutorService jobs=Executors.newSingleThreadExecutor();
        Playback owned;

        void release(Playback playback){
            if(playback==null||owned!=playback)return;
            owned=null;
            try{playback.provider.lock(playback,true);}catch(Exception ignored){}
        }

        void shutdown(){
            jobs.execute(()->release(owned));
            jobs.shutdown();
        }
    }
    private PaidPlaybackWorker paidWorker(Provider provider){return provider==standalone.kayo?kayoJobs:bingeJobs;}
    private boolean currentTune(int expected){return !destroyed&&expected==tuneGeneration;}

    private void releaseNativePlayback(){
        controlsHandler.removeCallbacks(nativeHeartbeat);
        Playback previous=nativePlayback;
        nativePlayback=null;
        if(previous!=null&&previous.provider!=null){
            PaidPlaybackWorker worker=paidWorker(previous.provider);
            worker.jobs.execute(()->worker.release(previous));
        }
    }

    private int cancelTune(){
        pendingProgramme=null;
        replayingProgramme=false;
        dismissNextEpisode();
        nextEpisodeOffered=false;
        int expected=++tuneGeneration;
        tuneStartedAt=0;
        if(pendingTune!=null){
            // Let an in-flight request finish so that any lock it acquired can be released.
            pendingTune.cancel(false);
            pendingTune=null;
        }
        return expected;
    }

    private void stopPlayer(){
        releaseNativePlayback();
        player.setPlayWhenReady(false);
        if(player.getPlaybackState()!=Player.STATE_IDLE||player.getMediaItemCount()!=0){
            player.stop();
            player.clearMediaItems();
        }
    }

    private void clearPlayback(){
        clearMiniPlayer();
        saveVodResume();
        cancelTune();
        clearChannelNumber();
        resumePlayback=false;
        scrubbing=false;
        stopPlayer();
        vodPlayback=null;
        selected=-1;
    }

    private void beginTune(String source,boolean onDemand){
        tuneStartedAt=SystemClock.elapsedRealtime();
        tuneSource=source;
        announcedBoxOfficeAudio=false;
        TrackSelectionParameters.Builder selection=player.getTrackSelectionParameters().buildUpon()
            .clearOverridesOfType(C.TRACK_TYPE_AUDIO).setTrackTypeDisabled(C.TRACK_TYPE_AUDIO,false);
        playbackSettings.audioSelection(selection,onDemand);
        player.setTrackSelectionParameters(selection.build());
        player.setVolume(1f);
    }

    private void tuneNative(int index){
        tuneNative(index,null);
    }
    private void tuneNative(int index,LiveProgramme startFrom){
        if(index<0||index>=channels.length())return;
        TvItem item=standalone.tile(channels.optJSONObject(index));
        saveVodResume();
        vodPlayback=null;
        playNative(item,index,startFrom);
    }

    private void playNative(TvItem item,int index){
        playNative(item,index,null);
    }
    private void playNative(TvItem item,int index,LiveProgramme startFrom){
        int accountSession=standalone.stremio.sessionGeneration();
        if(item.stremio&&!standalone.stremio.signedIn()){stremioLogin();return;}
        if(!item.stremio&&!item.freeview()&&!item.provider.signedIn()){loginDialog();return;}
        if(Sbs.channel(item)&&!standalone.sbs.signedIn()){
            int expected=tuneGeneration;
            sbsLogin(()->{if(currentTune(expected)&&foreground)playNative(item,index,startFrom);});
            return;
        }
        int expected=cancelTune();
        pendingProgramme=startFrom;
        playbackStremioSession=item.stremio?accountSession:-1;
        stopPlayer();
        restoreAttempted=true;
        boolean sbs=Sbs.channel(item);
        beginTune(item.stremio?"Box Office":sbs?"SBS":item.freeview()?"Freeview":item.provider.brand,index<0);
        if(index>=0){
            JSONObject channel=channels.optJSONObject(index);
            selected=index;
            playbackTitle.setText((channel.isNull("number")?"":channel.optString("number")+" · ")+item.name);
            programmeTitle.setText(nowTitle(channel));
            logo(channel);
        }else{
            playbackTitle.setText(item.name);
            programmeTitle.setText(item.description);
            playbackLogo.setImageDrawable(null);
        }
        setPlaybackStatus(item.provider!=null?"Connecting to "+item.provider.brand+"…":"Connecting…");
        full(true);

        if(item.stremio||(item.freeview()&&!sbs)){
            Playback direct=new Playback();
            direct.manifest=item.stremio?item.stream:Freeview.stream(item);
            prepareNative(item,direct,index,expected);
        }else if(sbs){
            pendingTune=sbsJobs.submit(()->{
                if(!currentTune(expected))return;
                try{
                    Playback playback=new Playback();
                    playback.manifest=standalone.sbs.stream(item);
                    item.headers.clear();
                    item.headers.put("User-Agent",Sbs.UA);
                    runOnUiThread(()->prepareNative(item,playback,index,expected));
                }catch(Exception error){runOnUiThread(()->showTuneError(expected,error.getMessage()));}
            });
        }else{
            PaidPlaybackWorker worker=paidWorker(item.provider);
            pendingTune=worker.jobs.submit(()->{
                if(!currentTune(expected))return;
                worker.release(worker.owned);
                if(!currentTune(expected))return;
                try{
                    Playback playback=item.provider.playback(item.asset);
                    worker.owned=playback;
                    if(!currentTune(expected)){worker.release(playback);return;}
                    runOnUiThread(()->{
                        if(currentTune(expected))prepareNative(item,playback,index,expected);
                        else if(!worker.jobs.isShutdown())worker.jobs.execute(()->worker.release(playback));
                    });
                }catch(Exception error){runOnUiThread(()->showTuneError(expected,error.getMessage()));}
            });
        }
    }

    private void prepareNative(TvItem item,Playback playback,int index,int expected){
        if(!currentTune(expected)||!fullscreen)return;
        pendingTune=null;
        if(tuneStartedAt!=0){
            android.util.Log.i("FauxIQPlayback",tuneSource+" source ready "+(SystemClock.elapsedRealtime()-tuneStartedAt)+" ms");
        }
        nativePlayback=playback;
        try{
            DefaultHttpDataSource.Factory http=new DefaultHttpDataSource.Factory()
                .setUserAgent(item.freeview()||item.stremio?Freeview.userAgent(item):Provider.UA)
                .setConnectTimeoutMs(15000).setReadTimeoutMs(25000);
            if(item.freeview()||item.stremio)http.setDefaultRequestProperties(item.headers);
            DataSource.Factory source=http;
            if(!playback.tokenName.isEmpty()){
                source=new ResolvingDataSource.Factory(http,spec->{
                    Uri uri=spec.uri;
                    if(uri.getQueryParameter(playback.tokenName)==null){
                        uri=uri.buildUpon().appendQueryParameter(playback.tokenName,playback.tokenValue).build();
                    }
                    return spec.withUri(uri);
                });
            }
            DefaultMediaSourceFactory factory=new DefaultMediaSourceFactory(source);
            MediaItem.Builder media=new MediaItem.Builder().setUri(playback.manifest).setMediaId(item.asset);
            if(!item.stremio)media.setMimeType(item.freeview()?MimeTypes.APPLICATION_M3U8:MimeTypes.APPLICATION_MPD);
            if(playback.provider!=null){
                androidx.media3.exoplayer.drm.HttpMediaDrmCallback callback=new androidx.media3.exoplayer.drm.HttpMediaDrmCallback(
                    playback.license,new DefaultHttpDataSource.Factory().setUserAgent(Provider.UA));
                callback.setKeyRequestProperty("X-BRAND",item.provider.brand);
                callback.setKeyRequestProperty("X-DAZNID",item.provider.user);
                androidx.media3.exoplayer.drm.DefaultDrmSessionManager drm=new androidx.media3.exoplayer.drm.DefaultDrmSessionManager.Builder()
                    .setUuidAndExoMediaDrmProvider(C.WIDEVINE_UUID,androidx.media3.exoplayer.drm.FrameworkMediaDrm.DEFAULT_PROVIDER).build(callback);
                factory.setDrmSessionManagerProvider(ignored->drm);
                media.setDrmConfiguration(new MediaItem.DrmConfiguration.Builder(C.WIDEVINE_UUID).setLicenseUri(playback.license).build());
            }
            player.setMediaSource(factory.createMediaSource(media.build()));
            if(index<0&&!item.live)player.seekTo(resumePosition(item));
            player.setPlayWhenReady(foreground);
            player.prepare();
            if(!foreground)resumePlayback=true;
            if(playback.provider!=null&&!playback.lock.isEmpty())controlsHandler.postDelayed(nativeHeartbeat,playback.interval*1000L);
        }catch(Exception error){
            stopPlayer();
            showTuneError(expected,"Could not start the player. Check account and stream compatibility.");
        }
    }

    private void showTuneError(int expected,String message){
        if(!currentTune(expected)||!fullscreen)return;
        pendingTune=null;
        tuneStartedAt=0;
        setPlaybackStatus(message==null?"Could not connect to this channel. Try again.":message);
        showControls();
        controlsHandler.removeCallbacks(dismissControls);
    }

    private int channelSection(int index){
        JSONObject channel=channels.optJSONObject(index);
        if(channel==null)return ParentalControls.LIVE_TV;
        return ParentalControls.LIVE_TV|(CompanionGuide.sports(channel)?ParentalControls.SPORTS:0);
    }

    private int vodSection(TvItem item){return item.stremio?ParentalControls.BOX_OFFICE:ParentalControls.SPORTS;}

    private void tune(int index){
        tune(index,null);
    }
    private void tune(int index,LiveProgramme startFrom){
        if(index<0||index>=channels.length())return;
        clearChannelNumber();
        int section=channelSection(index);
        if(parental.locked(section)){
            parental.allow(section,()->tune(index,startFrom),()->{});
            return;
        }
        if(isStandalone()){tuneNative(index,startFrom);return;}
        saveVodResume();
        try{
            JSONObject channel=channels.getJSONObject(index);
            String stream=channel.getString("stream");
            boolean free="freeview".equals(channel.getString("provider"));
            MediaItem.Builder item=new MediaItem.Builder().setUri(resource(stream,free?"/freeview/channel/":"/stream/"))
                .setMimeType(free?MimeTypes.APPLICATION_M3U8:MimeTypes.APPLICATION_MPD);
            if(!free)item.setDrmConfiguration(new MediaItem.DrmConfiguration.Builder(C.WIDEVINE_UUID)
                .setLicenseUri(resource(channel.getString("license"),"/license/")).build());
            cancelTune();
            pendingProgramme=startFrom;
            stopPlayer();
            vodPlayback=null;
            selected=index;
            restoreAttempted=true;
            beginTune("Gateway",false);
            playbackTitle.setText((channel.isNull("number")?"":channel.optString("number")+" · ")+channel.optString("name","Live TV"));
            setPlaybackStatus("Connecting…");
            programmeTitle.setText(nowTitle(channel));
            logo(channel);
            full(true);
            player.setMediaItem(item.build());
            player.setPlayWhenReady(foreground);
            player.prepare();
        }catch(Exception error){js("window.message('Cannot open this channel. Refresh the guide and try again.')");}
    }
    private void full(boolean enabled){
        if(enabled&&selected<0&&vodPlayback==null)return;
        if(!enabled){
            String last=preferences.getString("last-stream:"+sourceKey(),"");
            boolean wasFullscreen=fullscreen,wasMini=miniPlayback;
            clearPlayback();
            if(!wasFullscreen){if(wasMini)js("window.stopped()");return;}
            android.util.Log.i("FauxIQPlayback","player stopped on return to menu");
            hideChannelPanel();
            hideGuidePanel();
            fullscreen=false;
            getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
            hideControls();
            video.setVisibility(View.INVISIBLE);
            web.setVisibility(View.VISIBLE);
            web.requestFocus();
            js("window.rememberChannel?.("+JSONObject.quote(last)+");window.stopped();window.restoreFocus();");
            return;
        }
        if(channelPanelShown)hideChannelPanel();
        if(guidePanelShown)hideGuidePanel();
        if(!fullscreen){
            clearMiniPlayer();
            fullscreen=true;
            getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
            web.setVisibility(View.GONE);
            video.setLayoutParams(new FrameLayout.LayoutParams(-1,-1));
            video.setVisibility(View.VISIBLE);
        }
        showControls();
    }
    private boolean showMiniPlayer(){
        if(!preferences.getBoolean(MINI_PLAYER,false)||vodPlayback!=null||selected<0
                ||player.getMediaItemCount()==0||player.getPlayerError()!=null)return false;
        hideControls();
        fullscreen=false;
        miniPlayback=true;
        video.setVisibility(View.INVISIBLE);
        video.setFocusableInTouchMode(false);
        video.setFocusable(false);
        web.setVisibility(View.VISIBLE);
        root.bringChildToFront(video);
        web.requestFocus();
        if(!guideVisible)js("window.openPlayingGuide()");
        js("window.playing("+selected+");window.setMiniPlayer?.(true);window.restoreFocus()");
        return true;
    }
    private void clearMiniPlayer(){
        if(!miniPlayback)return;
        miniPlayback=false;
        video.setVisibility(View.INVISIBLE);
        video.setFocusableInTouchMode(true);
        root.bringChildToFront(web);
        for(View layer:new View[]{controls,channelPanel,guidePanel,channelNumberBox})root.bringChildToFront(layer);
        if(!fullscreen)getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        js("window.setMiniPlayer?.(false)");
    }
    private void miniPlayerSettings(){
        String[] labels={"Off","On while browsing the TV guide"};
        new AlertDialog.Builder(this).setTitle("Mini Player")
            .setSingleChoiceItems(labels,preferences.getBoolean(MINI_PLAYER,false)?1:0,(dialog,index)->{
                preferences.edit().putBoolean(MINI_PLAYER,index==1).apply();
                if(index==0&&miniPlayback)full(false);
                dialog.dismiss();
            }).setNegativeButton("Close",null).show();
    }
    private void settings(){
        String[] choices={"Hubbl sign-in / accounts","Freeview region · "+region(),"Connection · "+(isStandalone()?"standalone on this TV":"gateway server"),"Refresh channels & guide","SBS On Demand · "+(standalone.sbs.signedIn()?"connected":"connect"),"Movies & TV account · Stremio","Picture Settings","Audio & Language","Remote Control","Mini Player","App Updates"};
        new AlertDialog.Builder(this).setTitle(getString(R.string.app_name)+" settings").setItems(choices,(dialog,which)->{
            switch(which){
                case 0: accounts();break;
                case 1: new AlertDialog.Builder(this).setTitle("Freeview region").setItems(Freeview.REGIONS,(d,n)->{
                    if(!region().equals(Freeview.REGIONS[n])){
                        preferences.edit().putString("region",Freeview.REGIONS[n]).apply();
                        if(isStandalone())resetSource();
                    }
                }).setNegativeButton("Cancel",null).show();break;
                case 2: connectionSettings();break;
                case 3: refresh();break;
                case 4: sbsAccount();break;
                case 5: stremioAccount();break;
                case 6: playbackSettings.picture();break;
                case 7: playbackSettings.audioAndLanguage();break;
                case 8: remoteSettings.show();break;
                case 9: miniPlayerSettings();break;
                case 10: updateSettings.show();break;
            }
        }).setNegativeButton("Close",null).show();
    }
    private void homeButtonSettings(){
        if(LauncherActions.isDefaultHome(this)){
            new AlertDialog.Builder(this).setTitle("Home Button")
                .setMessage("Android’s Home button is set to open FauxIQ.")
                .setPositiveButton("Done",null)
                .setNeutralButton("Choose Home App",(dialog,choice)->LauncherActions.chooseHome(this)).show();
            return;
        }
        boolean selected=LauncherActions.holdsHomeRole(this);
        boolean shortcutEnabled=HomeButtonService.isEnabled(this);
        String launcherStatus=selected
            ?"FauxIQ is selected as the Home app. This TV still routes Home through its own launcher."
            :"Choose FauxIQ as the Home app in Android Settings.";
        String shortcutStatus=shortcutEnabled
            ?"FauxIQ Home Button is enabled in Accessibility. Press Home to test it."
            :"To redirect Home to FauxIQ, enable FauxIQ Home Button in Accessibility. If Android blocks the switch, look for Allow restricted settings in App Info.";
        android.content.DialogInterface.OnClickListener chooseHome=(dialog,choice)->LauncherActions.chooseHome(this);
        android.content.DialogInterface.OnClickListener accessibility=(dialog,choice)->{
            if(!LauncherActions.open(this,new android.content.Intent(android.provider.Settings.ACTION_ACCESSIBILITY_SETTINGS)))
                Toast.makeText(this,"Open Accessibility in Android Settings.",Toast.LENGTH_LONG).show();
        };
        AlertDialog.Builder dialog=new AlertDialog.Builder(this).setTitle("Home Button")
            .setMessage(launcherStatus+"\n\n"+shortcutStatus)
            .setNeutralButton("App Info",(view,choice)->{
                android.content.Intent info=new android.content.Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                    Uri.fromParts("package",getPackageName(),null));
                if(!LauncherActions.open(this,info))
                    Toast.makeText(this,"Open FauxIQ under Apps in Android Settings.",Toast.LENGTH_LONG).show();
            });
        if(selected||shortcutEnabled)dialog.setPositiveButton("Open Accessibility",accessibility)
            .setNegativeButton("Choose Home App",chooseHome);
        else dialog.setPositiveButton("Choose Home App",chooseHome).setNegativeButton("Open Accessibility",accessibility);
        dialog.show();
    }

    private void appUsageSettings(){
        new AlertDialog.Builder(this).setTitle("Use TV history")
            .setMessage("Allow usage access for FauxIQ in Android Settings to sort by apps used anywhere on this TV. Recent apps opened through FauxIQ are sorted locally.")
            .setPositiveButton("Open Settings",(dialog,choice)->{
                if(!LauncherActions.open(this,new android.content.Intent(android.provider.Settings.ACTION_USAGE_ACCESS_SETTINGS)))
                    Toast.makeText(this,"Usage access is unavailable on this TV.",Toast.LENGTH_LONG).show();
            }).setNegativeButton("Close",null).show();
    }

    private void connectionSettings(){
        new AlertDialog.Builder(this).setTitle("Connection")
            .setSingleChoiceItems(new String[]{"Standalone · on this TV","Gateway server"},isStandalone()?0:1,(dialog,index)->{
                dialog.dismiss();
                if(isStandalone()!=(index==0)){
                    preferences.edit().putString("mode",index==0?"standalone":"gateway").apply();
                    resetSource();
                }
                if(index==1)gatewaySettings();
                else if(!standalone.signedIn())loginDialog();
            }).setNegativeButton("Close",null).show();
    }
    private void systemDetails(){
        String version="";
        try{version=getPackageManager().getPackageInfo(getPackageName(),0).versionName;}
        catch(android.content.pm.PackageManager.NameNotFoundException ignored){}
        String details="FauxIQ "+version+"\n"+Build.MANUFACTURER+" "+Build.MODEL+" · Android "+Build.VERSION.RELEASE
            +"\n\nFreeview region: "+region()+"\nChannels: "+channels.length()
            +"\nConnection: "+(isStandalone()?"Standalone":"Gateway server")
            +"\nDefault launcher: "+(LauncherActions.isDefaultHome(this)?"FauxIQ":"TV-selected launcher");
        new AlertDialog.Builder(this).setTitle("System Details").setMessage(details)
            .setPositiveButton("Close",null)
            .setNeutralButton("About this TV",(d,w)->PlaybackSettings.deviceSettings(this,android.provider.Settings.ACTION_DEVICE_INFO_SETTINGS))
            .setNegativeButton("Network",(d,w)->PlaybackSettings.deviceSettings(this,android.provider.Settings.ACTION_WIFI_SETTINGS)).show();
    }
    private void storageSettings(){
        network.execute(()->{
            long cached=cache.diskSize(),free=new StatFs(getFilesDir().getAbsolutePath()).getAvailableBytes();
            runOnUiThread(()->{
                if(destroyed||!foreground)return;
                String details="Guide and artwork cache: "+android.text.format.Formatter.formatFileSize(this,cached)
                    +"\nAvailable TV storage: "+android.text.format.Formatter.formatFileSize(this,free);
                new AlertDialog.Builder(this).setTitle("Storage").setMessage(details)
                    .setPositiveButton("Close",null)
                    .setNeutralButton("TV storage",(d,w)->PlaybackSettings.deviceSettings(this,android.provider.Settings.ACTION_INTERNAL_STORAGE_SETTINGS))
                    .setNegativeButton("Clear cache",(d,w)->new AlertDialog.Builder(this).setTitle("Clear guide and artwork cache?")
                        .setMessage("FauxIQ will download the guide and artwork again when needed.")
                        .setPositiveButton("Clear",(confirm,button)->{
                            cache.clearMemory();
                            network.execute(()->{
                                boolean cleared=cache.clearDisk();
                                runOnUiThread(()->{
                                    if(!destroyed&&foreground)Toast.makeText(this,cleared?"FauxIQ cache cleared":"Some cache files could not be removed",Toast.LENGTH_SHORT).show();
                                });
                            });
                        }).setNegativeButton("Cancel",null).show()).show();
            });
        });
    }
    private void stremioAccount(){new AlertDialog.Builder(this).setTitle("Movies & TV · Stremio").setMessage(standalone.stremio.status()+"\n\nMovies and TV shows use your configured Stremio add-ons and library. Live TV and sports keep their existing accounts.").setPositiveButton("Sign in",(d,w)->stremioLogin()).setNeutralButton("Manage",(d,w)->new AlertDialog.Builder(this).setTitle("Stremio account").setItems(new String[]{"Sync add-ons & library","Sign out of Stremio"},(a,which)->{
        if(which==0)network.execute(()->{try{standalone.stremio.sync();vod.clear();js("window.reloadVod()");runOnUiThread(()->{if(!destroyed)Toast.makeText(this,"Stremio library synced",Toast.LENGTH_SHORT).show();});}catch(Exception error){runOnUiThread(()->{if(!destroyed)new AlertDialog.Builder(this).setMessage("Stremio could not sync. Check your connection and sign-in.").setPositiveButton("Close",null).show();});}});
        else {if(vodPlayback!=null&&vodPlayback.stremio){full(false);}standalone.stremio.logout();vod.clear();js("window.reloadVod()");}
    }).setNegativeButton("Cancel",null).show()).setNegativeButton("Close",null).show();}
    private void stremioLogin(){
        if(stremioDialog!=null&&stremioDialog.isShowing())return;final int expected=++stremioLoginGeneration;
        LinearLayout form=new LinearLayout(this);form.setOrientation(LinearLayout.VERTICAL);form.setPadding(dp(24),dp(12),dp(24),dp(12));
        TextView note=new TextView(this);note.setText("Sign in with your Stremio account to load your add-ons and library. Your password is not saved.");note.setTextSize(16);form.addView(note);
        EditText email=new EditText(this);email.setId(View.generateViewId());email.setHint("Stremio email");email.setSingleLine();email.setInputType(android.text.InputType.TYPE_CLASS_TEXT|android.text.InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS);email.setImeOptions(android.view.inputmethod.EditorInfo.IME_ACTION_NEXT|android.view.inputmethod.EditorInfo.IME_FLAG_NO_EXTRACT_UI);email.setSaveEnabled(false);form.addView(email);
        EditText password=new EditText(this);password.setId(View.generateViewId());password.setHint("Stremio password");password.setSingleLine();password.setInputType(android.text.InputType.TYPE_CLASS_TEXT|android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD);password.setImeOptions(android.view.inputmethod.EditorInfo.IME_ACTION_DONE|android.view.inputmethod.EditorInfo.IME_FLAG_NO_EXTRACT_UI);password.setSaveEnabled(false);form.addView(password);
        TextView status=new TextView(this);status.setTextSize(14);form.addView(status);
        email.setNextFocusDownId(password.getId());email.setNextFocusForwardId(password.getId());password.setNextFocusUpId(email.getId());password.setNextFocusDownId(android.R.id.button1);password.setNextFocusForwardId(android.R.id.button1);
        ScrollView fields=new ScrollView(this);fields.addView(form);
        AlertDialog dialog=new AlertDialog.Builder(this).setTitle("Connect Stremio").setView(fields).setPositiveButton("Sign in",null).setNegativeButton("Cancel",null).create();stremioDialog=dialog;
        dialog.setOnDismissListener(d->{password.setText("");stremioLoginGeneration++;stremioDialog=null;});
        dialog.setOnShowListener(d->{Button submit=dialog.getButton(AlertDialog.BUTTON_POSITIVE);submit.setOnClickListener(v->{String e=email.getText().toString().trim(),p=password.getText().toString();if(!e.matches("[^\\s@]+@[^\\s@]+\\.[^\\s@.]+")){email.setError("Enter your full email address");email.requestFocus();return;}if(p.isEmpty()){password.setError("Enter your password");password.requestFocus();return;}password.setText("");submit.setEnabled(false);status.setText("Connecting and loading your add-ons…");network.execute(()->{try{standalone.stremio.login(e,p,()->!destroyed&&expected==stremioLoginGeneration);runOnUiThread(()->{if(destroyed||expected!=stremioLoginGeneration)return;dialog.dismiss();vod.clear();js("window.reloadVod()");Toast.makeText(this,"Stremio connected",Toast.LENGTH_SHORT).show();});}catch(Exception error){runOnUiThread(()->{if(destroyed||expected!=stremioLoginGeneration)return;submit.setEnabled(true);status.setText("Could not complete sign-in. Check your Stremio account details and connection, then try again.");password.requestFocus();});}});});});
        password.setOnEditorActionListener((v,action,event)->{if(action==android.view.inputmethod.EditorInfo.IME_ACTION_DONE){dialog.getButton(AlertDialog.BUTTON_POSITIVE).performClick();return true;}return false;});
        email.setOnEditorActionListener((v,action,event)->{if(action==android.view.inputmethod.EditorInfo.IME_ACTION_NEXT){focusPassword(password);return true;}return false;});
        email.setOnKeyListener((v,key,event)->{if(key==KeyEvent.KEYCODE_DPAD_DOWN){if(event.getAction()==KeyEvent.ACTION_DOWN)focusPassword(password);return true;}return false;});
        dialog.getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
        dialog.show();if(dialog.getWindow()!=null)dialog.getWindow().setLayout(Math.min(dp(720),getResources().getDisplayMetrics().widthPixels-dp(48)),WindowManager.LayoutParams.WRAP_CONTENT);email.requestFocus();
    }
    private void focusPassword(EditText password){
        password.requestFocus();
        password.post(()->{
            password.requestRectangleOnScreen(new android.graphics.Rect(0,0,password.getWidth(),password.getHeight()),true);
            android.view.inputmethod.InputMethodManager ime=(android.view.inputmethod.InputMethodManager)getSystemService(INPUT_METHOD_SERVICE);
            ime.showSoftInput(password,android.view.inputmethod.InputMethodManager.SHOW_IMPLICIT);
        });
    }
    private void sbsAccount(){new AlertDialog.Builder(this).setTitle("SBS On Demand").setMessage((standalone.sbs.signedIn()?"Connected":"Not connected")+"\n\nSBS requires its own account approval for fresh live streams. Your Hubbl subscriptions are separate. Sign in on your phone; FauxIQ opens the provider’s approval page.").setPositiveButton(standalone.sbs.signedIn()?"Reconnect":"Connect",(d,w)->sbsLogin(null)).setNeutralButton("Sign out",(d,w)->{standalone.sbs.logout();if(selected>=0&&Sbs.channel(standalone.tile(channels.optJSONObject(selected))))player.stop();}).setNegativeButton("Close",null).show();}
    private static String sbsError(Exception error){return error instanceof Provider.RequestFailure?"SBS request failed (HTTP "+((Provider.RequestFailure)error).status+"). Try again.":"SBS could not connect. Check the network and try again.";}
    private void sbsLogin(Runnable approved){
        if(sbsPairDialog!=null&&sbsPairDialog.isShowing())return;
        final int pairing=++sbsPairGeneration;
        LinearLayout box=new LinearLayout(this);box.setOrientation(LinearLayout.HORIZONTAL);box.setPadding(dp(20),dp(12),dp(20),dp(12));
        ImageView qr=new ImageView(this);qr.setScaleType(ImageView.ScaleType.FIT_CENTER);qr.setBackgroundColor(Color.WHITE);box.addView(qr,new LinearLayout.LayoutParams(dp(220),dp(220)));
        LinearLayout details=new LinearLayout(this);details.setOrientation(LinearLayout.VERTICAL);details.setPadding(dp(20),0,0,0);box.addView(details,new LinearLayout.LayoutParams(0,-2,1));
        TextView instructions=new TextView(this);instructions.setTextSize(20);instructions.setText("Creating your SBS activation code…");details.addView(instructions);
        TextView status=new TextView(this);status.setTextSize(14);status.setPadding(0,dp(16),0,0);details.addView(status);
        AlertDialog dialog=new AlertDialog.Builder(this).setTitle("Connect SBS On Demand").setView(box).setNegativeButton("Cancel",null).create();sbsPairDialog=dialog;
        dialog.setOnDismissListener(d->{if(pairing==sbsPairGeneration)++sbsPairGeneration;sbsPairDialog=null;qr.setImageDrawable(null);});dialog.show();
        if(dialog.getWindow()!=null)dialog.getWindow().setLayout(Math.min(dp(820),getResources().getDisplayMetrics().widthPixels-dp(48)),WindowManager.LayoutParams.WRAP_CONTENT);
        network.execute(()->{try{
            Sbs.Link link=standalone.sbs.link();
            runOnUiThread(()->{if(destroyed||pairing!=sbsPairGeneration)return;instructions.setText("Scan the QR code, or visit:\n"+link.verifyUri+"\n\nCode: "+link.userCode);status.setText("Complete sign-in on your phone. Waiting for approval…");pollSbs(link,pairing,SystemClock.elapsedRealtime()+link.expires*1000L,dialog,status,approved);});
            if(!link.qrUri.isEmpty())try{byte[] bytes=Provider.bytes(link.qrUri,"GET",java.util.Collections.singletonMap("User-Agent",Sbs.UA),null);if(bytes.length<2*1024*1024){Bitmap image=BitmapFactory.decodeByteArray(bytes,0,bytes.length);runOnUiThread(()->{if(!destroyed&&pairing==sbsPairGeneration&&image!=null)qr.setImageBitmap(image);});}}catch(Exception ignored){}
        }catch(Exception error){runOnUiThread(()->{if(!destroyed&&pairing==sbsPairGeneration){instructions.setText(sbsError(error));status.setText("Close this screen and choose Connect to retry.");}});}});
    }
    private void pollSbs(Sbs.Link link,int pairing,long expires,AlertDialog dialog,TextView status,Runnable approved){
        if(destroyed||pairing!=sbsPairGeneration)return;
        if(SystemClock.elapsedRealtime()>=expires){status.setText("Code expired. Close this screen and choose Connect for a new code.");return;}
        network.execute(()->{try{
            JSONObject result=standalone.sbs.poll(link);
            runOnUiThread(()->{if(destroyed||pairing!=sbsPairGeneration)return;
                if(!result.optString("accessToken").isEmpty())try{standalone.sbs.accept(result);dialog.dismiss();if(approved!=null)approved.run();else new AlertDialog.Builder(this).setTitle("SBS connected").setMessage("SBS live channels now request a fresh stream when selected.").setPositiveButton("Done",null).show();}catch(Exception error){status.setText("The SBS session could not be saved. Close this screen and retry.");}
                else controlsHandler.postDelayed(()->pollSbs(link,pairing,expires,dialog,status,approved),link.interval*1000L);
            });
        }catch(Exception error){runOnUiThread(()->{if(!destroyed&&pairing==sbsPairGeneration)status.setText(sbsError(error)+" Close this screen to retry.");});}});
    }
    private void accounts(){new AlertDialog.Builder(this).setTitle("Hubbl account · Binge & Kayo").setMessage(standalone.accounts()+"\n\nUse the same Hubbl email and password you use for Binge/Kayo. Both subscriptions are needed for the full lineup. Passwords are not saved; account tokens are encrypted on this TV.").setPositiveButton("Sign in",(d,w)->loginDialog()).setNeutralButton("Sign out",(d,w)->new AlertDialog.Builder(this).setTitle("Sign out of both services?").setPositiveButton("Sign out",(a,b)->{standalone.logout();if(isStandalone())resetSource();}).setNegativeButton("Cancel",null).show()).setNegativeButton("Close",null).show();}
    private void loginDialog(){
        if(hubblDialog!=null&&hubblDialog.isShowing())return;
        LinearLayout form=new LinearLayout(this);form.setOrientation(LinearLayout.VERTICAL);form.setPadding(dp(24),dp(12),dp(24),0);
        TextView note=new TextView(this);note.setText("Use your shared Hubbl email and password. Both subscriptions are needed for the full lineup. Passwords are never saved.");note.setTextSize(14);form.addView(note);
        EditText email=new EditText(this);email.setId(View.generateViewId());email.setHint("Hubbl email address");email.setSingleLine();email.setInputType(android.text.InputType.TYPE_CLASS_TEXT|android.text.InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS);email.setImeOptions(android.view.inputmethod.EditorInfo.IME_ACTION_NEXT|android.view.inputmethod.EditorInfo.IME_FLAG_NO_EXTRACT_UI);form.addView(email);
        EditText password=new EditText(this);password.setId(View.generateViewId());password.setHint("Password");password.setSingleLine();password.setInputType(android.text.InputType.TYPE_CLASS_TEXT|android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD);password.setImeOptions(android.view.inputmethod.EditorInfo.IME_ACTION_DONE|android.view.inputmethod.EditorInfo.IME_FLAG_NO_EXTRACT_UI);form.addView(password);
        email.setNextFocusDownId(password.getId());email.setNextFocusForwardId(password.getId());password.setNextFocusUpId(email.getId());password.setNextFocusDownId(android.R.id.button1);password.setNextFocusForwardId(android.R.id.button1);
        ScrollView fields=new ScrollView(this);fields.setFillViewport(false);fields.addView(form);
        AlertDialog dialog=new AlertDialog.Builder(this).setTitle("Sign in to "+getString(R.string.app_name)).setView(fields).setPositiveButton("Sign in",null).setNegativeButton("Freeview only",null).create();
        hubblDialog=dialog;
        dialog.setOnDismissListener(d->{if(hubblDialog==dialog)hubblDialog=null;});
        Runnable nextField=()->focusPassword(password);
        Runnable focusSignIn=()->{android.view.inputmethod.InputMethodManager ime=(android.view.inputmethod.InputMethodManager)getSystemService(INPUT_METHOD_SERVICE);ime.hideSoftInputFromWindow(password.getWindowToken(),0);dialog.getButton(-1).requestFocus();};
        email.setOnEditorActionListener((v,action,event)->{if(action==android.view.inputmethod.EditorInfo.IME_ACTION_NEXT||action==android.view.inputmethod.EditorInfo.IME_ACTION_DONE){nextField.run();return true;}return false;});
        password.setOnEditorActionListener((v,action,event)->{if(action==android.view.inputmethod.EditorInfo.IME_ACTION_DONE||action==android.view.inputmethod.EditorInfo.IME_ACTION_GO){focusSignIn.run();return true;}return false;});
        email.setOnKeyListener((v,key,event)->{if(key==KeyEvent.KEYCODE_DPAD_DOWN){if(event.getAction()==KeyEvent.ACTION_DOWN)nextField.run();return true;}return false;});
        password.setOnKeyListener((v,key,event)->{if(key==KeyEvent.KEYCODE_DPAD_DOWN){if(event.getAction()==KeyEvent.ACTION_DOWN)focusSignIn.run();return true;}if(key==KeyEvent.KEYCODE_DPAD_UP){if(event.getAction()==KeyEvent.ACTION_DOWN)email.requestFocus();return true;}return false;});
        dialog.setOnShowListener(d->dialog.getButton(-1).setOnClickListener(v->{String e=email.getText().toString().trim(),p=password.getText().toString();if(e.isEmpty()||p.isEmpty()){email.setError("Enter email and password");return;}password.setText("");dialog.getButton(-1).setEnabled(false);dialog.getButton(-1).setText("Signing in…");
            if(isStandalone())full(false);
            loginJobs.execute(()->{String result=standalone.login(e,p);runOnUiThread(()->{
                if(destroyed)return;
                boolean showResults=dialog.isShowing()&&foreground;
                dialog.dismiss();
                if(isStandalone())resetSource();
                if(showResults){
                    AlertDialog results=new AlertDialog.Builder(this).setTitle("Account results").setMessage(result).setPositiveButton("Continue",null).show();
                    hubblDialog=results;
                    results.setOnDismissListener(dismissed->{if(hubblDialog==results)hubblDialog=null;});
                }
            });});
        }));dialog.getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);dialog.show();email.requestFocus();
    }
    private void gatewaySettings(){
        EditText address=new EditText(this);address.setSingleLine();address.setText(gateway);address.setInputType(17);
        AlertDialog dialog=new AlertDialog.Builder(this).setTitle("Gateway address").setMessage("Enter your Mac/Windows gateway URL. Both devices must be on the same network. Login remains on the gateway; no provider password is stored here.").setView(address).setPositiveButton("Connect",null).setNegativeButton("Cancel",null).create();
        dialog.setOnShowListener(d->dialog.getButton(-1).setOnClickListener(v->{
            String value=address.getText().toString().trim().replaceAll("/+$","");
            try{
                URI uri=new URI(value);
                if(!("http".equals(uri.getScheme())||"https".equals(uri.getScheme()))||uri.getHost()==null||uri.getUserInfo()!=null||uri.getQuery()!=null||uri.getFragment()!=null||!(uri.getPath()==null||uri.getPath().isEmpty()))throw new Exception();
                full(false);gateway=value;channels=new JSONArray();
                preferences.edit().putString("url",value).putString("mode","gateway").apply();restoreAttempted=false;refreshing=false;generation++;
                js("window.clearChannels()");dialog.dismiss();refresh();
            }catch(Exception error){address.setError("Use http://192.168.x.x:8787 or an HTTPS gateway URL");}
        }));dialog.show();
    }
    private final class Bridge {
        private int contextGeneration;
        @JavascriptInterface public void catalogueVisible(boolean enabled){runOnUiThread(()->{
            catalogueVisible=enabled;
            if(!enabled){
                catalogueSection=0;
                contextGeneration++;
            }
            if(fullscreen)return;
            clearPlayback();
            js("window.stopped()");
        });}
        @JavascriptInterface public void searchDialog(){runOnUiThread(()->{EditText input=new EditText(TvWebActivity.this);input.setSingleLine();input.setHint("Title, team or sport");input.setInputType(android.text.InputType.TYPE_CLASS_TEXT);AlertDialog dialog=new AlertDialog.Builder(TvWebActivity.this).setTitle("Search movies, shows & sport").setView(input).setPositiveButton("Search",(d,w)->{String query=input.getText().toString().trim();if(!query.isEmpty())js("window.openSearch("+JSONObject.quote(query.length()>200?query.substring(0,200):query)+")");}).setNegativeButton("Cancel",null).create();dialog.getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_VISIBLE);dialog.show();input.requestFocus();});}
        private void catalogueLocked(int request){js("window.setVod("+request+",null,'This section is locked.')");}
        @JavascriptInterface public void search(String query,int request){runOnUiThread(()->{
            if(destroyed||!foreground)return;
            catalogueSection=ParentalControls.BOX_OFFICE|ParentalControls.SPORTS;
            parental.allow(catalogueSection,()->network.execute(()->{
                try{js("window.setVod("+request+","+vod.search(query).toString()+",null)");}
                catch(Exception error){js("window.setVod("+request+",null,'Search unavailable')");}
            }),()->catalogueLocked(request));
        });}
        @JavascriptInterface public void browse(String category,String parent,int request,boolean force){runOnUiThread(()->{
            if(destroyed||!foreground||category==null)return;
            boolean calendar="sports-calendar".equals(category);
            int section=calendar?ParentalControls.SPORTS|ParentalControls.LIVE_TV:
                category.startsWith("sports-")?ParentalControls.SPORTS:ParentalControls.BOX_OFFICE;
            catalogueSection=section;
            parental.allow(section,()->{
                if(section==ParentalControls.BOX_OFFICE&&!standalone.stremio.signedIn()){
                    js("window.setVod("+request+",null,'Connect your Stremio account to browse movies and TV shows.')");
                    stremioLogin();
                    return;
                }
                String selection=parent==null?"":parent;
                boolean resumeShelf="continue".equals(category)&&selection.isEmpty();
                int accountSession=standalone.stremio.sessionGeneration();
                ExecutorService worker=calendar?calendarTasks:resumeShelf?resumeTasks:network;
                worker.execute(()->{
                    try{
                        String page=(calendar?sportsIndex(channels).page(selection,System.currentTimeMillis(),
                            java.time.ZoneId.systemDefault()):vod.browse(category,selection,force)).toString();
                        if(resumeShelf&&accountSession!=standalone.stremio.sessionGeneration())return;
                        js("window.setVod("+request+","+page+",null)");
                        if(resumeShelf)refreshResumeShelf(request,force,accountSession,page);
                    }
                    catch(Exception error){
                        String message=error.getMessage()==null?"Library could not load. Choose Refresh to retry.":error.getMessage();
                        js("window.setVod("+request+",null,"+JSONObject.quote(message)+")");
                    }
                });
            },()->catalogueLocked(request));
        });}
        private void refreshResumeShelf(int request,boolean force,int accountSession,String previousPage){
            vod.refreshContinue(force,()->{
                if(destroyed||accountSession!=standalone.stremio.sessionGeneration())return;
                try{
                    String updated=vod.browse("continue","",false).toString();
                    if(updated.equals(previousPage))return;
                    runOnUiThread(()->{
                        if(!destroyed&&foreground&&catalogueVisible
                                &&accountSession==standalone.stremio.sessionGeneration()
                                &&!parental.locked(ParentalControls.BOX_OFFICE))
                            js("window.updateContinueWatching("+request+","+updated+")");
                    });
                }catch(Exception ignored){}
            });
        }
        @JavascriptInterface public void watchTrailer(String videoId){runOnUiThread(()->{
            if(!destroyed&&foreground&&catalogueVisible&&videoId!=null&&StremioModel.validTrailerId(videoId)){
                parental.allow(ParentalControls.BOX_OFFICE,()->startActivity(new android.content.Intent(TvWebActivity.this,TrailerActivity.class)
                    .putExtra(TrailerActivity.EXTRA_VIDEO_ID,videoId)),()->{});
            }
        });}
        private void chooseSeasonContext(String id,JSONObject season,int accountSession){
            int episodes=season.optInt("episodeCount");
            String title=season.optString("title","Season")+" · "+episodes+(episodes==1?" episode":" episodes");
            playbackDialog=new AlertDialog.Builder(TvWebActivity.this).setTitle(title)
                .setItems(new String[]{"View Episodes","Mark All Episodes as Watched"},(dialog,choice)->{
                    if(choice==0){vodContextAction("episodes");return;}
                    parental.allow(ParentalControls.BOX_OFFICE,()->network.execute(()->{
                        int count=0;
                        String error="";
                        try{
                            count=standalone.stremio.markSeasonWatched(id,accountSession);
                            watchRevision.incrementAndGet();
                        }catch(Exception failure){error="Could not update this season. Reopen it and try again.";}
                        js("window.seasonWatchResult?.("+JSONObject.quote(id)+","+count+","+JSONObject.quote(error)+")");
                    }),()->{});
                }).setNegativeButton("Close",null).show();
        }

        private void chooseVodContext(String id,JSONObject request,JSONObject options,int accountSession){
            if("season".equals(options.optString("kind"))){
                chooseSeasonContext(id,options,accountSession);
                return;
            }
            String kind=request.optString("pageKind");
            String type=options.optString("type");
            String libraryId=options.optString("libraryId");
            String libraryState=options.optString("libraryState");
            String watchId=options.optString("watchId");
            String trailer=options.optString("trailer");
            boolean hasResume=options.optBoolean("hasResume");
            java.util.List<String> labels=new java.util.ArrayList<>();
            java.util.List<Runnable> actions=new java.util.ArrayList<>();
            if("source".equals(kind)){
                labels.add("Play on this TV");actions.add(()->vodContextAction("play"));
            }else{
                if(!request.optString("detailId").isEmpty()){
                    labels.add("View details");actions.add(()->vodContextAction("details"));
                }
                if(hasResume){
                    labels.add("Resume");actions.add(()->vodContextAction("resume"));
                }
                if("movie".equals(type)||"episode".equals(kind)){
                    labels.add("episode".equals(kind)?"Play Episode":"Play Movie");
                    actions.add(()->vodContextAction("play"));
                }
                if("series".equals(type)&&!"episode".equals(kind)){
                    labels.add("View Episodes");actions.add(()->vodContextAction("episodes"));
                }
                if(StremioModel.validTrailerId(trailer)){
                    labels.add("Watch Trailer");actions.add(()->watchTrailer(trailer));
                }
                if(!libraryId.isEmpty()&&!"imported".equals(libraryState)){
                    labels.add("saved".equals(libraryState)?"Remove from My Library":"Add to My Library");
                    actions.add(()->js("window.selectVodContext?.('library',"+JSONObject.quote(libraryId)+","+JSONObject.quote(libraryState)+")"));
                }
                if(!watchId.isEmpty()){
                    labels.add("Watch Status");actions.add(()->watchOptions(watchId));
                }
                if(hasResume){
                    labels.add("Remove from Continue Watching");
                    actions.add(()->network.execute(()->{
                        String error="";
                        try{standalone.stremio.removeFromContinue(id);}
                        catch(Exception failure){error="The bookmark could not be removed. Reopen Continue Watching and try again.";}
                        js("window.resumeRemoved?.("+JSONObject.quote(id)+","+JSONObject.quote(error)+")");
                    }));
                }
            }
            String title=options.optString("title",request.optString("title","Box Office"));
            playbackDialog=new AlertDialog.Builder(TvWebActivity.this).setTitle(title)
                .setItems(labels.toArray(new String[0]),(dialog,index)->actions.get(index).run())
                .setNegativeButton("Close",null).show();
        }
        private void vodContextAction(String action){js("window.selectVodContext?.("+JSONObject.quote(action)+")");}
        @JavascriptInterface public void vodContext(String value){runOnUiThread(()->{
            if(destroyed||!foreground||!catalogueVisible||value==null||value.length()>4096)return;
            try{
                JSONObject request=new JSONObject(value);
                String id=request.optString("id");
                if(id.isEmpty()||id.length()>200)return;
                parental.allow(ParentalControls.BOX_OFFICE,()->{
                    int accountSession=standalone.stremio.sessionGeneration();
                    int expected=++contextGeneration;
                    if("source".equals(request.optString("pageKind"))){
                        if(vod.item(id)!=null)chooseVodContext(id,request,new JSONObject(),accountSession);
                        return;
                    }
                    network.execute(()->{
                        try{
                            JSONObject options=standalone.stremio.contextOptions(id);
                            runOnUiThread(()->{
                                if(!destroyed&&foreground&&catalogueVisible&&!fullscreen&&expected==contextGeneration
                                    &&accountSession==standalone.stremio.sessionGeneration()){
                                    chooseVodContext(id,request,options,accountSession);
                                }
                            });
                        }catch(Exception failure){
                            js("window.message('This title page expired. Open it again.')");
                        }
                    });
                },()->{});
            }catch(JSONException ignored){}
        });}
        @JavascriptInterface public void watchOptions(String id){runOnUiThread(()->{
            if(destroyed||!foreground||id==null||id.isEmpty()||id.length()>200)return;
            String[] choices={"Mark as Watched","Mark as Finished","Clear Watch Status"};
            String[] states={"watched","finished",""};
            parental.allow(ParentalControls.BOX_OFFICE,()->playbackDialog=new AlertDialog.Builder(TvWebActivity.this)
                .setTitle("Watch Status").setItems(choices,(d,index)->network.execute(()->{
                    String state=states[index],error="";
                    try{
                        standalone.stremio.setWatchStatus(id,state);
                        watchRevision.incrementAndGet();
                    }catch(Exception failure){error="Watch status could not be updated. Try again.";}
                    js("window.setWatchStatus("+JSONObject.quote(id)+","+JSONObject.quote(state)+","+JSONObject.quote(error)+")");
                })).setNegativeButton("Cancel",null).show(),()->{});
        });}
        @JavascriptInterface public void setLibrary(String libraryId,boolean save,int request){runOnUiThread(()->{
            if(destroyed||!foreground||libraryId==null)return;
            parental.allow(ParentalControls.BOX_OFFICE,()->network.execute(()->{
                String state="",message="";
                try{state=standalone.stremio.setLibrary(libraryId,save);}
                catch(Exception error){message="My Library could not be updated. Try again.";}
                js("window.setLibraryResult("+request+","+JSONObject.quote(libraryId)+","+JSONObject.quote(state)+","+JSONObject.quote(message)+")");
            }),()->js("window.setLibraryResult("+request+","+JSONObject.quote(libraryId)+",'','This section is locked.')"));
        });}
        @JavascriptInterface public void vodPlay(String id){runOnUiThread(()->{
            TvItem item=vod.item(id);if(item==null){js("window.message('Open the library again to refresh this title.')");return;}
            parental.allow(vodSection(item),()->{
            long resume=resumePosition(item);
            AlertDialog.Builder dialog=new AlertDialog.Builder(TvWebActivity.this).setTitle(item.name).setMessage(item.description.isEmpty()?"Watch this title":item.description).setPositiveButton(resume>0?"Resume":"Play",(d,w)->{saveVodResume();vodPlayback=item;playNative(item,-1);}).setNegativeButton("Cancel",null);
            if(resume>0)dialog.setNeutralButton("Start again",(d,w)->{saveVodResume();preferences.edit().remove(resumeKey(item)).apply();vod.saveResume(item,0,0);vodPlayback=item;playNative(item,-1);});
            playbackDialog=dialog.show();
            },()->{});
        });}
        @JavascriptInterface public void classicSetup(String section){runOnUiThread(()->{
            if(destroyed||!foreground)return;
            switch(section){
                case "picture": playbackSettings.picture();break;
                case "audio": playbackSettings.audioAndLanguage();break;
                case "parental": parental.settings();break;
                case "system": systemDetails();break;
                case "remote": remoteSettings.show();break;
                case "storage": storageSettings();break;
                case "home":
                    if(LauncherActions.holdsHomeRole(TvWebActivity.this)&&!LauncherActions.isDefaultHome(TvWebActivity.this))
                        homeButtonSettings();
                    else LauncherActions.chooseHome(TvWebActivity.this);
                    break;
                case "home-button": homeButtonSettings();break;
                case "connection": connectionSettings();break;
                case "mini-player": miniPlayerSettings();break;
                case "app-updates": updateSettings.show();break;
            }
        });}
        @JavascriptInterface public void rememberHomeTab(String tab){runOnUiThread(()->{
            if(destroyed||tab==null||tab.equals(preferences.getString(LAST_HOME_TAB,"")))return;
            switch(tab){
                case "all","box-office","active","classic-sport","apps" ->
                    preferences.edit().putString(LAST_HOME_TAB,tab).apply();
            }
        });}
        @JavascriptInterface public void apps(String sort,int request,boolean showHidden){runOnUiThread(()->{
            if(destroyed||!foreground)return;
            parental.allow(ParentalControls.APPS,()->{
                boolean valid="name".equals(sort)||"recent".equals(sort)||"newest".equals(sort);
                String selectedSort=valid?sort:preferences.getString(APP_SORT,"name");
                if(valid)preferences.edit().putString(APP_SORT,sort).apply();
                appTasks.execute(()->{
                    try{js("window.setInstalledApps("+request+","+installedApps.snapshot(selectedSort,showHidden)+",null)");}
                    catch(Exception error){js("window.setInstalledApps("+request+",null,'Could not load apps. Try again.')");}
                });
            },()->js("window.setInstalledApps("+request+",null,'Apps is PIN-protected.')"));
        });}
        private void appError(String id,String message){
            js("window.installedAppFailed("+JSONObject.quote(id)+","+JSONObject.quote(message)+")");
        }
        private void appAction(String id,Runnable action){
            if(destroyed||!foreground||fullscreen||id==null||id.length()!=36)return;
            parental.allow(ParentalControls.APPS,action,()->appError(id,"Apps is PIN-protected."));
        }
        private void openInstalledApp(String id){
            if(!installedApps.launch(TvWebActivity.this,id))
                appError(id,"Could not open this app. It may have been removed.");
        }
        @JavascriptInterface public void launchApp(String id){
            runOnUiThread(()->appAction(id,()->openInstalledApp(id)));
        }
        @JavascriptInterface public void appContext(String id){runOnUiThread(()->appAction(id,()->{
            if(appMenu!=null&&appMenu.isShowing())return;
            String label=installedApps.label(id);
            if(label==null){appError(id,"This app is no longer available.");return;}
            boolean hidden=installedApps.isHidden(id);
            boolean pinned=installedApps.isPinned(id);
            String pinLabel=pinned?"Unpin":"Pin to First Row";
            String[] choices=hidden?new String[]{"App Info","Show in Apps"}:
                new String[]{"Open","App Info",pinLabel,"Move to Folder","Hide from Apps"};
            showAppMenu(new AlertDialog.Builder(TvWebActivity.this).setTitle(label)
                .setItems(choices,(dialog,index)->appAction(id,()->{
                    switch(choices[index]){
                        case "Open" -> openInstalledApp(id);
                        case "App Info" -> {
                            if(!installedApps.openInfo(TvWebActivity.this,id))
                                appError(id,"Could not open Android’s App Info for this app.");
                        }
                        case "Move to Folder" -> moveAppDialog(id);
                        case "Unpin","Pin to First Row" -> {
                            if(installedApps.setPinned(id,!pinned))appsChanged(id);
                            else appError(id,"The first row holds up to seven pinned apps.");
                        }
                        default -> {
                            if(installedApps.setHidden(id,!hidden))appsChanged(id);
                            else appError(id,"This app is no longer available.");
                        }
                    }
                })).setNegativeButton("Cancel",null).create());
        }));}
        private void showAppMenu(AlertDialog dialog){
            appMenu=dialog;
            dialog.setOnDismissListener(closed->{if(appMenu==closed)appMenu=null;});
            dialog.show();
        }
        private void appsChanged(String id){js("window.installedAppVisibilityChanged("+JSONObject.quote(id)+")");}
        private void moveAppDialog(String appId){
            java.util.List<InstalledApps.Folder> folders=installedApps.folders();
            String original=installedApps.folderFor(appId);
            String[] names=new String[folders.size()+2];
            names[0]="Main Apps Grid";
            names[1]="New Folder…";
            int selected=original.isEmpty()?0:-1;
            for(int index=0;index<folders.size();index++){
                InstalledApps.Folder folder=folders.get(index);
                names[index+2]=folder.name();
                if(folder.id().equals(original))selected=index+2;
            }
            showAppMenu(new AlertDialog.Builder(TvWebActivity.this).setTitle("Move to Folder")
                .setSingleChoiceItems(names,selected,(dialog,index)->{
                    dialog.dismiss();
                    appAction(appId,()->{
                        if(index==1){folderEditor("","",appId);return;}
                        if(installedApps.moveToFolder(appId,index==0?"":folders.get(index-2).id()))appsChanged(appId);
                        else appError(appId,"This app or folder is no longer available.");
                    });
                }).setNegativeButton("Cancel",null).create());
        }
        private void folderEditor(String folderId,String name,String appId){
            EditText input=new EditText(TvWebActivity.this);
            input.setSingleLine();
            input.setHint("Folder name");
            input.setText(name);
            input.setFilters(new android.text.InputFilter[]{new android.text.InputFilter.LengthFilter(36)});
            AlertDialog dialog=new AlertDialog.Builder(TvWebActivity.this)
                .setTitle(folderId.isEmpty()?"New Folder":"Rename Folder").setView(input)
                .setPositiveButton("Save",null).setNegativeButton("Cancel",null).create();
            showAppMenu(dialog);
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(view->{
                if(destroyed||!foreground||parental.locked(ParentalControls.APPS))return;
                String typed=input.getText().toString();
                String affected=folderId;
                if(folderId.isEmpty())affected=installedApps.createFolder(typed);
                else if(!installedApps.renameFolder(folderId,typed))affected="";
                if(affected.isEmpty()){input.setError("Enter a unique folder name.");return;}
                if(!appId.isEmpty()){
                    if(!installedApps.moveToFolder(appId,affected))appError(appId,"This app is no longer available.");
                    affected=appId;
                }
                dialog.dismiss();
                appsChanged(affected);
            });
        }
        @JavascriptInterface public void createAppFolder(){runOnUiThread(()->{
            if(destroyed||!foreground||fullscreen||appMenu!=null&&appMenu.isShowing())return;
            parental.allow(ParentalControls.APPS,()->folderEditor("","",""),()->{});
        });}
        @JavascriptInterface public void appFolderContext(String id){runOnUiThread(()->appAction(id,()->{
            if(appMenu!=null&&appMenu.isShowing())return;
            String folder=installedApps.folderLabel(id);
            if(folder==null)return;
            showAppMenu(new AlertDialog.Builder(TvWebActivity.this).setTitle(folder)
                .setItems(new String[]{"Rename Folder","Delete Folder"},(dialog,index)->appAction(id,()->{
                    if(index==0){folderEditor(id,folder,"");return;}
                    showAppMenu(new AlertDialog.Builder(TvWebActivity.this).setTitle("Delete Folder?")
                        .setMessage("Apps in this folder will return to the main grid.")
                        .setPositiveButton("Delete",(d,w)->appAction(id,()->{
                            if(installedApps.deleteFolder(id))appsChanged(id);
                        })).setNegativeButton("Cancel",null).create());
                })).setNegativeButton("Cancel",null).create());
        }));}
        @JavascriptInterface public void appUsageSettings(){runOnUiThread(()->{
            if(!destroyed&&foreground)parental.allow(ParentalControls.APPS,TvWebActivity.this::appUsageSettings,()->{});
        });}
        @JavascriptInterface public void openExtra(String page){runOnUiThread(()->{
            if(destroyed||!foreground)return;
            switch(page){
                case "play-store":
                    parental.allow(ParentalControls.APPS,()->LauncherActions.openPlayStore(TvWebActivity.this),()->{});
                    break;
                case ExtraFeedsActivity.NEWS:
                case ExtraFeedsActivity.WEATHER:
                case ExtraFeedsActivity.FOX_SPORTS:
                    startActivity(new android.content.Intent(TvWebActivity.this,ExtraFeedsActivity.class).putExtra(ExtraFeedsActivity.EXTRA_PAGE,page));
                    break;
            }
        });}
        @JavascriptInterface public void ready(){runOnUiThread(()->startup());}
        @JavascriptInterface public void settings(){runOnUiThread(()->TvWebActivity.this.settings());}
        @JavascriptInterface public void classicRegion(String value){runOnUiThread(()->{
            if(!java.util.Arrays.asList(Freeview.REGIONS).contains(value)||value.equals(region()))return;
            preferences.edit().putString("region",value).apply();
            if(isStandalone())resetSource();
        });}
        @JavascriptInterface public void classicAccount(int action){runOnUiThread(()->{
            if(action==0)stremioLogin();
            else if(action==1)loginDialog();
            else if(action==2)network.execute(()->{
                try{standalone.stremio.sync();vod.clear();js("window.message('Box Office add-ons synced.')");}
                catch(Exception error){js("window.message('Could not sync. Check your Box Office account.')");}
            });
            else if(action==3)new AlertDialog.Builder(TvWebActivity.this).setTitle("Sign out of Box Office?")
                .setPositiveButton("Sign out",(dialog,which)->{standalone.stremio.logout();vod.clear();}).setNegativeButton("Cancel",null).show();
            else if(action==4)new AlertDialog.Builder(TvWebActivity.this).setTitle("Sign out of Hubbl?")
                .setPositiveButton("Sign out",(dialog,which)->{standalone.logout();if(isStandalone())resetSource();}).setNegativeButton("Cancel",null).show();
            else if(action==5)sbsAccount();
        });}
        @JavascriptInterface public void refresh(){runOnUiThread(()->TvWebActivity.this.refresh());}
        @JavascriptInterface public void play(int index){runOnUiThread(()->tune(index));}
        @JavascriptInterface public void fullscreen(){runOnUiThread(()->{if(miniPlayback)full(true);else if(fullscreen)showControls();});}
        @JavascriptInterface public void guideSurface(boolean shown){runOnUiThread(()->{
            if(destroyed)return;
            guideVisible=shown;
            if(!shown&&miniPlayback){clearPlayback();js("window.stopped()");}
        });}
        @JavascriptInterface public void programme(int index,long start){runOnUiThread(()->{
            if(!destroyed&&foreground&&!fullscreen&&index>=0&&index<channels.length())
                parental.allow(channelSection(index),()->openGuideProgramme(index,start),()->{});
        });}
        @JavascriptInterface public void pause(){runOnUiThread(()->{if(fullscreen)toggleTransport();});}
        @JavascriptInterface public void rect(float x,float y,float width,float height){runOnUiThread(()->{
            if(!miniPlayback||!guideVisible||width<=0||height<=0||x<0||y<0||x+width>1.01||y+height>1.01)return;
            preview=new FrameLayout.LayoutParams((int)(width*root.getWidth()),(int)(height*root.getHeight()));
            preview.leftMargin=(int)(x*root.getWidth());preview.topMargin=(int)(y*root.getHeight());
            video.setLayoutParams(preview);
            video.setVisibility(View.VISIBLE);
        });}
    }
    @Override public boolean dispatchKeyEvent(KeyEvent event){
        if(event.getKeyCode()==KeyEvent.KEYCODE_BACK){
            if(event.getAction()==KeyEvent.ACTION_UP)onBackPressed();
            return true;
        }
        if(event.getAction()==KeyEvent.ACTION_DOWN){
            if(event.getKeyCode()==KeyEvent.KEYCODE_MENU){settings();return true;}
            if(event.getKeyCode()==KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE){if(fullscreen)toggleTransport();return true;}
            if(event.getKeyCode()==KeyEvent.KEYCODE_CHANNEL_UP||event.getKeyCode()==KeyEvent.KEYCODE_CHANNEL_DOWN){
                changeChannel(event.getKeyCode()==KeyEvent.KEYCODE_CHANNEL_UP?1:-1);return true;
            }
            if(fullscreen){
                int key=event.getKeyCode();
                if(vodPlayback==null){
                    int digit=channelDigit(key);
                    if(digit>=0){
                        if(event.getRepeatCount()==0)enterChannelDigit(digit);
                        return true;
                    }
                    if(!channelDigits.isEmpty()&&(key==KeyEvent.KEYCODE_DPAD_CENTER||key==KeyEvent.KEYCODE_ENTER||key==KeyEvent.KEYCODE_NUMPAD_ENTER)){
                        if(event.getRepeatCount()==0)commitChannelDigits();
                        return true;
                    }
                }
                if(controlsShown)armControls();
                if(vodPlayback==null&&controlsShown&&(key==KeyEvent.KEYCODE_DPAD_LEFT||key==KeyEvent.KEYCODE_DPAD_RIGHT))return super.dispatchKeyEvent(event);
                if(vodPlayback!=null){
                    if(key==KeyEvent.KEYCODE_DPAD_LEFT||key==KeyEvent.KEYCODE_DPAD_RIGHT){if(!controlsShown){if(event.getRepeatCount()==0)seek(key==KeyEvent.KEYCODE_DPAD_LEFT?-30000:30000);return true;}return super.dispatchKeyEvent(event);}
                    if(key==KeyEvent.KEYCODE_DPAD_UP||key==KeyEvent.KEYCODE_DPAD_DOWN){if(!controlsShown){showControls();return true;}return super.dispatchKeyEvent(event);}
                }
                if(vodPlayback==null&&key==KeyEvent.KEYCODE_DPAD_RIGHT){if(event.getRepeatCount()==0)playingGuide();return true;}
                if(guidePanelShown){
                    if(key==KeyEvent.KEYCODE_DPAD_LEFT){showChannelPanel();return true;}
                    if(key==KeyEvent.KEYCODE_DPAD_CENTER||key==KeyEvent.KEYCODE_ENTER||key==KeyEvent.KEYCODE_NUMPAD_ENTER){
                        if(event.getRepeatCount()==0&&guideList.getSelectedItem() instanceof JSONObject programme)
                            openSelectedGuideProgramme(programme);
                        return true;
                    }
                    return super.dispatchKeyEvent(event);
                }
                if(channelPanelShown){
                    if(key==KeyEvent.KEYCODE_DPAD_LEFT){hideChannelPanel();return true;}
                    if(key==KeyEvent.KEYCODE_DPAD_CENTER||key==KeyEvent.KEYCODE_ENTER||key==KeyEvent.KEYCODE_NUMPAD_ENTER){if(event.getRepeatCount()==0){int index=channelList.getSelectedItemPosition();if(index>=0){hideChannelPanel();tune(index);hideControls();}}return true;}
                    return super.dispatchKeyEvent(event);
                }
                if(vodPlayback==null&&key==KeyEvent.KEYCODE_DPAD_LEFT){if(event.getRepeatCount()==0)showChannelPanel();return true;}
                if(key==KeyEvent.KEYCODE_DPAD_UP||key==KeyEvent.KEYCODE_DPAD_DOWN){if(event.getRepeatCount()==0)changeChannel(key==KeyEvent.KEYCODE_DPAD_UP?1:-1);return true;}
                if(key==KeyEvent.KEYCODE_DPAD_CENTER||key==KeyEvent.KEYCODE_ENTER||key==KeyEvent.KEYCODE_NUMPAD_ENTER){
                    if(event.getRepeatCount()==0){if(!controlsShown)showControls();else {View focused=getCurrentFocus();if(focused instanceof Button||focused instanceof ImageButton)focused.performClick();else (vodPlayback!=null?pauseButton:livePauseButton).requestFocus();}}
                    return true;
                }
            }
        }
        if(fullscreen&&event.getAction()==KeyEvent.ACTION_UP&&(event.getKeyCode()==KeyEvent.KEYCODE_DPAD_CENTER||event.getKeyCode()==KeyEvent.KEYCODE_ENTER||event.getKeyCode()==KeyEvent.KEYCODE_NUMPAD_ENTER))return true;
        return super.dispatchKeyEvent(event);
    }
    private String abcSlug(){java.time.ZonedDateTime now=java.time.ZonedDateTime.now(java.time.ZoneId.of("Australia/Melbourne"));int minutes=now.getHour()*60+now.getMinute();return minutes>=240&&minutes<1170?"abc_kids":"abc_family";}
    @Override public void onBackPressed(){
        if(fullscreen&&clearChannelNumber())return;
        if(fullscreen){if(channelPanelShown)hideChannelPanel();else if(guidePanelShown)hideGuidePanel();else if(controlsShown)hideControls();else if(!showMiniPlayer())full(false);return;}
        if(backPending||destroyed||(exitDialog!=null&&exitDialog.isShowing()))return;
        backPending=true;
        web.evaluateJavascript("window.cancelChannelDigits?.() || (typeof window.backToMenu==='function' && window.backToMenu())",handled->{
            backPending=false;if(destroyed||fullscreen||"true".equals(handled))return;
            if(LauncherActions.isDefaultHome(this)||HomeButtonService.isEnabled(this)){showLauncherHome("apps");return;}
            exitDialog=new AlertDialog.Builder(this).setTitle("Exit "+getString(R.string.app_name)+"?").setPositiveButton("Exit",(d,w)->finish()).setNegativeButton("Stay",null).show();
        });
    }
    @Override protected void onNewIntent(android.content.Intent intent){
        super.onNewIntent(intent);
        setIntent(intent);
        if(webReady&&LauncherActions.isHomeIntent(intent))showLauncherHome();
    }
    @Override protected void onStart(){
        super.onStart();
        foreground=true;
        controlsHandler.removeCallbacks(backgroundRelease);
        if(web!=null)web.onResume();
    }
    @Override protected void onPostResume(){
        super.onPostResume();
        updateSettings.onPostResume();
        if(webReady&&!fullscreen)js("window.refreshInstalledApps?.()");
        if(fullscreen&&player.getPlaybackState()==Player.STATE_ENDED){
            resumePlayback=false;
            offerNextEpisode();
            return;
        }
        if(!fullscreen||!resumePlayback)return;
        resumePlayback=false;
        if(System.currentTimeMillis()-stoppedAt>120000||player.getPlayerError()!=null
                ||(player.getPlaybackState()==Player.STATE_IDLE&&pendingTune==null)){
            if(vodPlayback!=null)playNative(vodPlayback,-1);
            else if(selected>=0)tune(selected);
        }else if(player.getMediaItemCount()>0)player.play();
    }
    @Override protected void onStop(){
        super.onStop();
        saveVodResume();
        foreground=false;
        if(miniPlayback){clearPlayback();js("window.stopped()");}
        if(appMenu!=null)appMenu.dismiss();
        // An interrupted prompt can be offered on return without loading sources.
        if(nextEpisodeDialog!=null&&nextEpisodeDialog.isShowing())nextEpisodeOffered=false;
        dismissNextEpisode();
        stoppedAt=System.currentTimeMillis();
        parental.lockAgain();
        if(parental.locked(ParentalControls.APPS))js("window.lockInstalledApps?.()");
        if(fullscreen&&parental.locked(vodPlayback!=null?vodSection(vodPlayback):channelSection(selected)))full(false);
        if(catalogueVisible&&parental.locked(catalogueSection)){
            catalogueVisible=false;
            if(playbackDialog!=null)playbackDialog.dismiss();
            js("window.closeLockedCatalogue?.()");
        }
        resumePlayback=fullscreen&&(player.getPlayWhenReady()||pendingTune!=null);
        controlsHandler.removeCallbacks(dismissControls);
        if(fullscreen)controlsHandler.postDelayed(backgroundRelease,120000);
        player.pause();
        web.onPause();
    }
    @Override protected void onDestroy(){
        saveVodResume();
        destroyed=true;
        if(appMenu!=null)appMenu.dismiss();
        remoteSettings.close();
        updateSettings.close();
        cancelTune();
        controlsHandler.removeCallbacksAndMessages(null);
        releaseNativePlayback();
        generation++;
        network.shutdownNow();
        appTasks.shutdownNow();
        resumeTasks.shutdownNow();
        calendarTasks.shutdownNow();
        sbsJobs.shutdownNow();
        loginJobs.shutdownNow();
        bingeJobs.shutdown();
        kayoJobs.shutdown();
        standalone.close();vod.close();cache.close();images.shutdownNow();
        web.removeJavascriptInterface("TV");
        web.destroy();
        player.release();
        super.onDestroy();
    }
}
