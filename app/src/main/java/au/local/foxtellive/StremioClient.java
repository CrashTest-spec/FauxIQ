package au.local.foxtellive;

import android.content.SharedPreferences;
import org.json.*;
import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.*;

/** Read-only Stremio account/add-on integration; native playback URLs never enter WebView JSON. */
final class StremioClient {
    private static final int SOURCE_SEARCH_MS=8000;
    private static final int TORRENTIO_SEARCH_MS=30000;
    private static final int SOURCE_GRACE_MS=1200;
    private static final long SOURCE_CACHE_NANOS=TimeUnit.SECONDS.toNanos(15);
    private static final long LIBRARY_FRESH_NANOS=TimeUnit.MINUTES.toNanos(5);
    private static final long LIBRARY_RETRY_NANOS=TimeUnit.SECONDS.toNanos(15);
    private final TokenStore store;private final SharedPreferences prefs;
    private volatile String key="",user="";private volatile int session=0;
    private volatile JSONArray addons=new JSONArray(),library=new JSONArray();private volatile boolean synced=false;
    private long libraryRequest,appliedLibraryRequest,librarySyncNanos,libraryFailureNanos;
    private CompletableFuture<Boolean> continueSync;
    private final Map<String,JSONObject> nodes=new ConcurrentHashMap<>();private final Map<String,TvItem> streams=new ConcurrentHashMap<>();
    private final Map<String,JSONObject> cached=new ConcurrentHashMap<>();private final Map<String,Long> cacheTimes=new ConcurrentHashMap<>();
    private final ExecutorService workers=Executors.newFixedThreadPool(4);
    private final ExecutorService sourceWorkers=Executors.newFixedThreadPool(6);
    private final ExecutorService continueWorker=Executors.newSingleThreadExecutor();
    private final Map<String,CachedSources> sourcePages=new LinkedHashMap<>();
    private final Map<String,List<SeriesEpisode>> episodeOrders=new LinkedHashMap<>();
    record SeriesEpisode(String id,String video,String title,int season,int episode,long releasedAt) {}
    record EpisodeSource(TvItem item,String label) {}
    private static final class CachedSources {
        final JSONObject page;
        final long expires=System.nanoTime()+SOURCE_CACHE_NANOS;
        CachedSources(JSONObject page){this.page=page;}
    }
    StremioClient(TokenStore store,SharedPreferences prefs){
        this.store=store;this.prefs=prefs;
        try{
            JSONObject saved=new JSONObject(store.load("STREMIO"));
            key=saved.optString("authKey");user=saved.optString("userId");
            if(signedIn())library=cachedLibrary();
        }catch(JSONException ignored){}
    }
    boolean signedIn(){return !key.isEmpty();}
    int sessionGeneration(){return session;}
    String status(){return signedIn()?"Connected"+(synced?" · "+addons.length()+" configured add-ons":" · add-ons load when browsing"):"Not connected";}
    private void resetSession(String token,String userId){
        session++;
        key=token;user=userId;addons=new JSONArray();library=signedIn()?cachedLibrary():new JSONArray();synced=false;
        librarySyncNanos=0;libraryFailureNanos=0;continueSync=null;
        nodes.clear();streams.clear();cached.clear();cacheTimes.clear();sourcePages.clear();episodeOrders.clear();
    }
    synchronized void logout(){resetSession("","");store.clear("STREMIO");}
    private static JSONObject request(String url,JSONObject body)throws Exception{
        return request(url,body,Long.MAX_VALUE);
    }
    private static int timeout(long deadline,int maximum)throws IOException{
        if(deadline==Long.MAX_VALUE)return maximum;
        long remaining=deadline-System.nanoTime();
        if(remaining<=0||Thread.currentThread().isInterrupted())throw new SocketTimeoutException("Add-on timed out.");
        return (int)Math.max(1,Math.min(maximum,TimeUnit.NANOSECONDS.toMillis(remaining)));
    }
    private static JSONObject request(String url,JSONObject body,long deadline)throws Exception{
        return request(url,body,deadline,15000);
    }
    private static JSONObject request(String url,JSONObject body,long deadline,int readTimeout)throws Exception{
        for(int redirects=0;redirects<4;redirects++){
            if(!StremioModel.https(url))throw new IOException("This add-on address is unsupported.");
            HttpURLConnection c=(HttpURLConnection)new URL(url).openConnection();c.setConnectTimeout(deadline==Long.MAX_VALUE?10000:timeout(deadline,3500));c.setReadTimeout(timeout(deadline,readTimeout));c.setInstanceFollowRedirects(false);c.setRequestProperty("User-Agent","Fauxtel/2.2 Android TV");c.setRequestProperty("Accept","application/json");
            try{
                if(body!=null){c.setRequestMethod("POST");c.setRequestProperty("Content-Type","application/json");c.setDoOutput(true);try(OutputStream output=c.getOutputStream()){output.write(body.toString().getBytes(StandardCharsets.UTF_8));}}
                int status=c.getResponseCode();if(body==null&&status>=300&&status<400){String location=c.getHeaderField("Location");if(location==null)throw new IOException("Add-on redirect is invalid.");url=new URL(new URL(url),location).toString();continue;}
                if(status<200||status>=300)throw new IOException("The service returned HTTP "+status+". Try again.");
                try(InputStream input=c.getInputStream();ByteArrayOutputStream output=new ByteArrayOutputStream()){
                    byte[] buffer=new byte[16384];
                    while(true){
                        c.setReadTimeout(timeout(deadline,readTimeout));
                        int size=input.read(buffer);
                        if(size<0)break;
                        if(output.size()+size>12*1024*1024)throw new IOException("The add-on response is too large.");
                        output.write(buffer,0,size);
                    }
                    return new JSONObject(output.toString("UTF-8"));
                }
            }finally{c.disconnect();}
        }throw new IOException("The add-on redirected too many times.");
    }
    private static JSONObject api(String name,JSONObject body)throws Exception{return api(name,body,Long.MAX_VALUE);}
    private static JSONObject api(String name,JSONObject body,long deadline)throws Exception{JSONObject data=request("https://api.strem.io/api/"+name,body,deadline);if(data.has("error"))throw new IOException("Stremio account access was declined. Check your sign-in.");return data;}
    void login(String email,String password,java.util.function.BooleanSupplier active)throws Exception{
        if(!email.trim().matches("[^\\s@]+@[^\\s@]+\\.[^\\s@.]+")||password.isEmpty())throw new IOException("Enter your full Stremio email and password.");
        int expected=session;JSONObject result=api("login",Provider.obj("type","Login","email",email.trim(),"password",password,"facebook",false)).getJSONObject("result");String token=result.optString("authKey");if(token.isEmpty())throw new IOException("Stremio did not return an account session.");
        String userId=result.optJSONObject("user")==null?"":result.getJSONObject("user").optString("_id");
        synchronized(this){if(expected!=session||!active.getAsBoolean())throw new IOException("Sign-in was cancelled.");store.save("STREMIO",Provider.obj("authKey",token,"userId",userId).toString());resetSession(token,userId);}
        sync();
    }
    void sync()throws Exception{
        String token;
        int expected;
        long request;
        synchronized(this){
            token=key;
            expected=session;
            request=++libraryRequest;
        }
        if(token.isEmpty())throw new IOException("Connect your Stremio account in Settings → Movies & TV account.");
        JSONObject result=api("addonCollectionGet",Provider.obj("type","AddonCollectionGet","authKey",token,"update",false)).getJSONObject("result");JSONArray list=result.optJSONArray("addons");if(list==null)throw new IOException("Your add-on configuration could not be read.");
        JSONArray saved=null;
        try{saved=fetchLibrary(token,Long.MAX_VALUE);}catch(Exception ignored){}
        synchronized(this){
            if(expected!=session)throw new IOException("The account changed. Open the library again.");
            applyLibrary(request,saved);
            addons=list;synced=true;cached.clear();cacheTimes.clear();sourcePages.clear();
        }
    }
    private static JSONArray fetchLibrary(String token,long deadline)throws Exception{
        return api("datastoreGet",Provider.obj("authKey",token,"collection","libraryItem","ids",new JSONArray(),"all",true),deadline)
            .getJSONArray("result");
    }
    private static boolean recent(long at,long interval){return at!=0&&System.nanoTime()-at<interval;}
    synchronized void refreshContinue(boolean force,Runnable onUpdated){
        if(!signedIn()||continueWorker.isShutdown())return;
        int expected=session;
        if(continueSync==null||continueSync.isDone()){
            if(!force&&(recent(librarySyncNanos,LIBRARY_FRESH_NANOS)||recent(libraryFailureNanos,LIBRARY_RETRY_NANOS)))return;
            String token=key;
            long request=++libraryRequest;
            continueSync=CompletableFuture.supplyAsync(()->{
                JSONArray saved=null;
                try{saved=fetchLibrary(token,System.nanoTime()+TimeUnit.SECONDS.toNanos(8));}catch(Exception ignored){}
                synchronized(this){
                    if(expected!=session)return false;
                    applyLibrary(request,saved);
                    return true;
                }
            },continueWorker);
        }
        if(onUpdated!=null)continueSync.thenAccept(current->{if(current&&expected==session)onUpdated.run();});
    }
    private void applyLibrary(long request,JSONArray saved){
        if(request<appliedLibraryRequest)return;
        if(saved==null){libraryFailureNanos=System.nanoTime();return;}
        appliedLibraryRequest=request;
        library=saved;
        librarySyncNanos=System.nanoTime();
        libraryFailureNanos=0;
        saveLibrarySnapshot(saved);
    }
    private void ensure()throws Exception{if(!signedIn())throw new IOException("Connect Stremio under Settings → Movies & TV account.");if(!synced)sync();}
    private static JSONObject page(String title,String description,JSONArray shelves,String warning)throws Exception{return Provider.obj("title",title,"description",description,"shelves",shelves,"warning",warning);}
    private static JSONObject shelf(String title,JSONArray items)throws Exception{return Provider.obj("title",title,"items",items);}
    private static String nodeId(String kind,String type,String root,String video,String manifest,String catalogue){
        String identity=String.join("|",kind,type,root,video,manifest,catalogue);
        return "stremio:"+UUID.nameUUIDFromBytes(identity.getBytes(StandardCharsets.UTF_8));
    }
    private JSONObject node(JSONObject value)throws Exception{
        String id=nodeId(value.optString("kind"),value.optString("type"),value.optString("root"),
            value.optString("video"),value.optString("manifest"),value.optString("catalogue"));
        nodes.put(id,value);
        JSONObject tile=Provider.obj("id",id,"title",value.optString("title"),"description",value.optString("description"),"image",value.optString("image"),"type",value.optString("type"),"playable",false);
        String kind=value.optString("kind");
        if(kind.equals("season")||kind.equals("episode"))tile.put("kind",kind);
        if(value.optLong("position")>0){tile.put("position",value.optLong("position"));tile.put("duration",value.optLong("duration"));}return tile;
    }
    private JSONObject metaNode(JSONObject meta,String type)throws Exception{
        String id=meta.optString("id",meta.optString("_id")),name=meta.optString("name");if(id.isEmpty()||name.isEmpty())return null;
        return node(Provider.obj("kind","meta","type",meta.optString("type",type),"root",id,"title",name,
            "image",meta.optString("poster"),"description",meta.optString("description"),"trailer",StremioModel.trailerId(meta)));
    }
    private List<JSONObject> catalogues(String type,boolean search)throws Exception{
        List<JSONObject> rows=new ArrayList<>();Set<String> seen=new HashSet<>();JSONArray configuration=addons;
        for(int i=0;i<configuration.length();i++){JSONObject addon=configuration.optJSONObject(i);if(addon==null)continue;String manifest=addon.optString("transportUrl");JSONObject m=addon.optJSONObject("manifest");if(m==null||!StremioModel.https(manifest))continue;JSONArray cs=m.optJSONArray("catalogs");if(cs==null)continue;
            for(int j=0;j<cs.length();j++){JSONObject c=cs.optJSONObject(j);if(c==null||!StremioModel.catalogue(c,type,search)||!seen.add(manifest+"|"+type+"|"+c.optString("id")))continue;rows.add(Provider.obj("manifest",manifest,"catalogue",c.optString("id"),"type",type,"title",c.optString("name",m.optString("name","Browse titles"))));if(rows.size()>=12)return rows;}}
        return rows;
    }
    private JSONObject catalogue(JSONObject cat,String query,int expected)throws Exception{
        JSONObject data=request(StremioModel.resource(cat.getString("manifest"),"catalog",cat.getString("type"),
            cat.getString("catalogue"),query.isEmpty()?"":"search="+StremioModel.encode(query)),null);
        JSONArray metas=data.optJSONArray("metas"),entries=new JSONArray();
        Set<String> seen=new HashSet<>();
        synchronized(this){
            if(expected!=session)throw new IOException("The account changed. Open the library again.");
            if(metas!=null)for(int i=0;i<metas.length()&&entries.length()<100;i++){
                JSONObject meta=metas.optJSONObject(i);
                if(meta==null||!seen.add(meta.optString("id")))continue;
                JSONObject entry=metaNode(meta,cat.getString("type"));
                if(entry!=null)entries.put(entry);
            }
        }
        return entries.length()==0?null:shelf(cat.getString("title"),entries);
    }
    JSONObject search(String query)throws Exception{if(query.trim().isEmpty())throw new IOException("Enter a title.");return root("all",query.trim().substring(0,Math.min(160,query.trim().length())));}
    private JSONObject root(String type,String query)throws Exception{
        ensure();int expected=session;List<JSONObject> plans=new ArrayList<>();
        if(type.equals("all")){List<JSONObject> movies=catalogues("movie",true),series=catalogues("series",true);for(int i=0;i<Math.max(movies.size(),series.size());i++){if(i<movies.size())plans.add(movies.get(i));if(i<series.size())plans.add(series.get(i));}}else plans=catalogues(type,!query.isEmpty());
        List<Future<JSONObject>> pending=new ArrayList<>();for(JSONObject plan:plans)pending.add(workers.submit(()->catalogue(plan,query,expected)));JSONArray shelves=new JSONArray();int failed=0;
        if(query.isEmpty()){JSONObject resume=libraryShelf(type,true),saved=libraryShelf(type,false);if(resume!=null)shelves.put(resume);if(saved!=null)shelves.put(saved);}
        for(Future<JSONObject> f:pending)try{JSONObject row=f.get();if(row!=null)shelves.put(row);}catch(Exception error){failed++;}
        if(expected!=session)throw new IOException("The account changed. Open the library again.");String title=query.isEmpty()?(type.equals("movie")?"Movies":"TV Shows"):"Search: "+query;
        return page(title,"",shelves,shelves.length()==0?(failed>0?"Add-ons could not load. Choose Refresh to retry.":"No titles returned by your configured add-ons."):failed>0?"Some add-ons could not load.":"");
    }
    JSONObject browse(String category,String parent,boolean force)throws Exception{
        if(parent.isEmpty()&&category.equals("continue"))return continuePage(force);
        ensure();
        if(force)sync();
        int expected=session;
        if(parent.isEmpty()){
            if(category.equals("library")){
                JSONObject shelf=libraryShelf("",false);
                return page("My Library","",shelf==null?new JSONArray():new JSONArray().put(shelf),shelf==null?"No titles available.":"");
            }
            String type=category.equals("movies")?"movie":"series",cache=type;
            synchronized(this){
                JSONObject page=cached.get(cache);
                if(!force&&page!=null&&System.currentTimeMillis()-cacheTimes.getOrDefault(cache,0L)<300000)
                    return withCurrentLibrary(page,type);
            }
            JSONObject result=root(type,"");
            synchronized(this){
                if(expected!=session)throw new IOException("The account changed. Open the library again.");
                cached.put(cache,result);
                cacheTimes.put(cache,System.currentTimeMillis());
            }
            return result;
        }
        JSONObject n;
        synchronized(this){expected=session;n=nodes.get(parent);}
        if(n==null)throw new IOException("This page expired. Reopen Movies or TV Shows.");String kind=n.optString("kind");if(kind.equals("unsupported"))throw new IOException(n.optString("description"));
        if(kind.equals("meta")||kind.equals("continue-series")||kind.equals("continue-movie")||kind.equals("library-detail"))return detail(n,expected);
        if(kind.equals("season"))return episodePage(parent,n);
        if(kind.equals("episode")||kind.equals("continue")||kind.equals("watch"))return streamPage(parent,n);
        throw new IOException("This title is unavailable.");
    }
    private synchronized JSONObject continuePage(boolean force)throws Exception{
        if(!signedIn())throw new IOException("Connect Stremio under Settings → Movies & TV account.");
        JSONObject shelf=libraryShelf("",true);
        if(shelf!=null)return page("Continue Watching","",new JSONArray().put(shelf),"");
        String warning="Checking Stremio watch history…";
        if(!force&&recent(libraryFailureNanos,LIBRARY_RETRY_NANOS))warning="Stremio watch history could not sync.";
        else if(!force&&recent(librarySyncNanos,LIBRARY_FRESH_NANOS))warning="No titles available.";
        return page("Continue Watching","",new JSONArray(),warning);
    }
    private synchronized JSONObject episodePage(String parent,JSONObject season)throws Exception{
        if(!signedIn()||nodes.get(parent)!=season)throw new IOException("This page expired. Reopen TV Shows.");
        JSONArray episodes=season.getJSONArray("episodes"),display=new JSONArray();
        JSONObject history=watchHistory();
        for(int i=0;i<episodes.length();i++){
            JSONObject tile=new JSONObject(episodes.getJSONObject(i).toString());
            String id=tile.getString("id");
            JSONObject episode=nodes.get(id);
            if(episode!=null){
                tile.put("watchId",id).put("watchState",
                    history.optString(watchKey("series",episode.getString("root"),episode.getString("video"))));
            }
            display.put(tile);
        }
        JSONObject result=page(season.getString("title"),season.optString("description"),
            new JSONArray().put(shelf("Episodes",display)),"");
        return "series".equals(season.optString("type"))
            ?withSeasonProgress(result,availableSeasonWatchTargets(season),history):result;
    }
    private JSONObject metadata(String type,String id)throws Exception{
        if(type.equals("movie"))return movieMetadata(id);
        JSONObject merged=new JSONObject();int attempts=0;JSONArray configuration=addons;
        for(int i=0;i<configuration.length()&&attempts<6;i++){JSONObject a=configuration.optJSONObject(i);if(a==null||a.optJSONObject("manifest")==null||!StremioModel.supports(a.getJSONObject("manifest"),"meta",type,id))continue;attempts++;
            try{JSONObject result=request(StremioModel.resource(a.optString("transportUrl"),"meta",type,id,""),null).optJSONObject("meta");if(result!=null)merged=StremioModel.mergeMeta(merged,result);}catch(Exception ignored){}
        }return merged;
    }
    private JSONObject movieMetadata(String id)throws Exception{
        JSONArray configuration=addons;
        List<Callable<JSONObject>> jobs=new ArrayList<>();
        long deadline=System.nanoTime()+TimeUnit.SECONDS.toNanos(4);
        for(int i=0;i<configuration.length()&&jobs.size()<6;i++){
            JSONObject addon=configuration.optJSONObject(i);
            if(addon==null||addon.optJSONObject("manifest")==null
                    ||!StremioModel.supports(addon.getJSONObject("manifest"),"meta","movie",id))continue;
            String manifest=addon.optString("transportUrl");
            jobs.add(()->request(StremioModel.resource(manifest,"meta","movie",id,""),null,deadline).optJSONObject("meta"));
        }
        JSONObject merged=new JSONObject();
        StremioModel.Replies<JSONObject> replies=StremioModel.collectReplies(sourceWorkers,jobs,deadline,550,
            result->!result.optString("name").isEmpty());
        for(JSONObject result:replies.values){
            if(StremioModel.trailerId(merged).isEmpty()){
                String trailer=StremioModel.trailerId(result);
                if(!trailer.isEmpty())merged.put("trailerStreams",new JSONArray().put(Provider.obj("ytId",trailer)));
            }
            merged=StremioModel.mergeMeta(merged,result);
        }
        return merged;
    }
    private JSONObject detail(JSONObject original,int expected)throws Exception{
        if(expected!=session)throw new IOException("The account changed. Open the library again.");
        String type=original.getString("type"),id=original.getString("root");
        JSONObject meta=metadata(type,id);
        synchronized(this){
            if(expected!=session)throw new IOException("The account changed. Open the library again.");
            String title=meta.optString("name",original.optString("title")),description=meta.optString("description",original.optString("description")),image=meta.optString("poster",original.optString("image"));JSONArray shelves=new JSONArray();
            String trailer=StremioModel.trailerId(meta);
            if(trailer.isEmpty()&&StremioModel.validTrailerId(original.optString("trailer")))trailer=original.optString("trailer");
            JSONObject history=watchHistory();
            JSONObject resumeAction=null;
            if(type.equals("movie")){
                JSONObject state=state(type,id);
                long position=state.optLong("timeOffset");
                JSONArray options=new JSONArray();
                if(position>0){
                    resumeAction=node(Provider.obj("kind","continue","type",type,"root",id,
                        "video",id,"title","Resume","rootTitle",title,"image",image,"description",description,
                        "position",position,"duration",state.optLong("duration")));
                    if(resumableOffset(history,type,id,state)>0)options.put(resumeAction);
                }
                options.put(node(Provider.obj("kind","watch","type",type,"root",id,"video",id,"title","Play Movie",
                    "rootTitle",title,"image",image,"description",description)));
                shelves.put(shelf("Watch",options));
            }
            else {
                JSONArray videos=meta.optJSONArray("videos");TreeMap<Integer,List<JSONObject>> seasons=new TreeMap<>();if(videos!=null)for(int i=0;i<videos.length();i++){JSONObject v=videos.optJSONObject(i);if(v==null||v.optString("id").isEmpty())continue;int season=v.optInt("season",-1);seasons.computeIfAbsent(season,k->new ArrayList<>()).add(v);}
                JSONObject state=state(type,id);
                String resumeVideo=state.optString("video_id");
                long position=state.optLong("timeOffset");
                if(position>0&&!resumeVideo.isEmpty()){
                    String episodeTitle="";
                    if(videos!=null)for(int i=0;i<videos.length();i++){
                        JSONObject video=videos.optJSONObject(i);
                        if(video!=null&&resumeVideo.equals(video.optString("id"))){
                            episodeTitle=StremioModel.episodeLabel(video);
                            break;
                        }
                    }
                    resumeAction=node(Provider.obj(
                        "kind","continue","type",type,"root",id,"video",resumeVideo,"title",title,
                        "rootTitle",title,"episodeTitle",episodeTitle,"image",image,"description",description,
                        "position",position,"duration",state.optLong("duration")))
                        .put("watchId",nodeId("episode",type,id,resumeVideo,"",""))
                        .put("watchState",history.optString(watchKey(type,id,resumeVideo)));
                    if(resumableOffset(history,type,id,state)>0)
                        shelves.put(shelf("Continue watching",new JSONArray().put(resumeAction)));
                }
                List<SeriesEpisode> order=new ArrayList<>();
                JSONArray seasonTiles=new JSONArray();
                for(Map.Entry<Integer,List<JSONObject>> season:seasons.entrySet()){
                    int seasonNumber=season.getKey();
                    season.getValue().sort(Comparator.comparingInt(v->v.optInt("episode",-1)));
                    JSONArray episodes=new JSONArray();
                    for(JSONObject video:season.getValue()){
                        int number=video.optInt("episode",-1);
                        String label=StremioModel.episodeLabel(video),videoId=video.getString("id");
                        JSONObject tile=node(Provider.obj("kind","episode","type",type,"root",id,"video",videoId,
                            "title",label,"rootTitle",title,"season",seasonNumber,"episode",number,
                            "image",video.optString("thumbnail",video.optString("image",image)),
                            "description",video.optString("overview",video.optString("description"))));
                        episodes.put(tile);
                        order.add(new SeriesEpisode(tile.getString("id"),videoId,label,seasonNumber,number,
                            episodeRelease(video.optString("released"))));
                    }
                    String seasonTitle=seasonNumber==0?"Specials":seasonNumber<0?"Other episodes":"Season "+seasonNumber;
                    JSONObject folder=Provider.obj("kind","season","type",type,"root",id,
                        "video","season:"+seasonNumber,"title",seasonTitle,"image",image,"description",description,"episodes",episodes);
                    JSONObject tile=node(folder);
                    if("series".equals(type))withSeasonProgress(tile,availableSeasonWatchTargets(folder),history);
                    seasonTiles.put(tile);
                }
                if(!order.isEmpty()){
                    episodeOrders.remove(id);
                    episodeOrders.put(id,order);
                    if(episodeOrders.size()>40)episodeOrders.remove(episodeOrders.keySet().iterator().next());
                }
                if(seasonTiles.length()>0)shelves.put(shelf("Seasons",seasonTiles));
            }
            JSONObject result=page(title,description,shelves,shelves.length()==0?"No episodes were returned by your add-ons.":"")
                .put("kind",type).put("image",image).put("trailer",trailer);
            if(type.equals("movie")||type.equals("series")){
                String libraryId=registerLibraryNode(type,id,title,description,image,trailer);
                result.put("libraryId",libraryId).put("libraryState",libraryState(type,id));
                if(type.equals("movie")){
                    String status=watchHistory().optString(watchKey(type,id,id));
                    result.put("watchId",libraryId).put("watchState",status);
                    if(resumeAction!=null)resumeAction.put("watchId",libraryId).put("watchState",status);
                }
            }
            if(resumeAction!=null)result.put("resumeAction",resumeAction);
            return result;
        }
    }
    private static long episodeRelease(String value){
        try{return Instant.parse(value).toEpochMilli();}
        catch(java.time.DateTimeException|ArithmeticException invalid){
            try{return java.time.LocalDate.parse(value).atStartOfDay(java.time.ZoneOffset.UTC).toInstant().toEpochMilli();}
            catch(java.time.DateTimeException|ArithmeticException missing){return 0;}
        }
    }
    static SeriesEpisode followingEpisode(List<SeriesEpisode> order,String video,long now){
        SeriesEpisode current=null;
        for(SeriesEpisode candidate:order){
            if(current==null){
                if(candidate.video().equals(video))current=candidate;
                continue;
            }
            if(current.episode()<0)return null;
            if(current.season()<=0&&candidate.season()!=current.season())return null;
            if(candidate.episode()<0||(current.season()==candidate.season()&&candidate.episode()<=current.episode()))continue;
            return candidate.releasedAt()>now?null:candidate;
        }
        return null;
    }
    synchronized SeriesEpisode nextEpisode(TvItem item,int expectedSession){
        if(expectedSession!=session||!signedIn()||!item.stremio||!"series".equals(item.stremioType))return null;
        List<SeriesEpisode> order=episodeOrders.get(item.stremioRoot);
        return order==null?null:followingEpisode(order,item.asset,System.currentTimeMillis());
    }
    List<EpisodeSource> episodeSources(SeriesEpisode episode,int expectedSession)throws Exception{
        JSONObject node;
        synchronized(this){
            node=nodes.get(episode.id());
            if(expectedSession!=session||node==null||!"episode".equals(node.optString("kind"))
                ||!episode.video().equals(node.optString("video")))throw new IOException("This episode is no longer available.");
        }
        JSONArray items=streamPage(episode.id(),node).getJSONArray("shelves").getJSONObject(0).getJSONArray("items");
        synchronized(this){
            if(expectedSession!=session)throw new IOException("The account changed. Open the library again.");
            List<EpisodeSource> sources=new ArrayList<>();
            for(int index=0;index<items.length();index++){
                JSONObject tile=items.getJSONObject(index);
                TvItem item=tile.optBoolean("playable")?streams.get(tile.optString("id")):null;
                if(item!=null&&episode.video().equals(item.asset)&&node.optString("root").equals(item.stremioRoot))
                    sources.add(new EpisodeSource(item,tile.optString("title","Source")));
            }
            return sources;
        }
    }

    private JSONObject streamPage(String pageId,JSONObject node)throws Exception{
        String type=node.getString("type"),video=node.getString("video");
        JSONArray configuration;
        int expected;
        synchronized(this){
            if(!signedIn()||nodes.get(pageId)!=node)throw new IOException("This page expired. Reopen Movies or TV Shows.");
            CachedSources cached=sourcePages.get(pageId);
            if(cached!=null&&cached.expires-System.nanoTime()>0)return cached.page;
            configuration=addons;
            expected=session;
        }
        long start=System.nanoTime();
        long deadline=start+TimeUnit.MILLISECONDS.toNanos(SOURCE_SEARCH_MS);
        long torrentioDeadline=start+TimeUnit.MILLISECONDS.toNanos(TORRENTIO_SEARCH_MS);
        List<Callable<JSONArray>> jobs=new ArrayList<>();
        Set<String> manifests=new HashSet<>();
        Set<Integer> torrentioJobs=new HashSet<>();
        for(int i=0;i<configuration.length();i++){
            JSONObject addon=configuration.optJSONObject(i);
            JSONObject metadata=addon==null?null:addon.optJSONObject("manifest");
            if(metadata==null||!StremioModel.supports(metadata,"stream",type,video))continue;
            String manifest=addon.optString("transportUrl");
            if(manifests.add(manifest)){
                boolean torrentio=metadata.optString("id").toLowerCase(Locale.ROOT).contains("torrentio")
                    ||metadata.optString("name").toLowerCase(Locale.ROOT).contains("torrentio");
                if(torrentio)torrentioJobs.add(jobs.size());
                jobs.add(()->request(StremioModel.resource(manifest,"stream",type,video,""),null,
                    torrentio?torrentioDeadline:deadline,torrentio?TORRENTIO_SEARCH_MS:SOURCE_SEARCH_MS)
                    .optJSONArray("streams"));
            }
        }
        StremioModel.Replies<JSONArray> replies=StremioModel.collectReplies(
            sourceWorkers,jobs,deadline,torrentioDeadline,SOURCE_GRACE_MS,StremioModel::hasPlayableSource,torrentioJobs);
        synchronized(this){
            if(expected!=session||configuration!=addons)throw new IOException("The account changed. Open the library again.");
            return renderSources(pageId,node,type,video,replies);
        }
    }
    private JSONObject renderSources(String pageId,JSONObject node,String type,String video,
            StremioModel.Replies<JSONArray> replies)throws Exception{
        String episodeTitle=node.optString("kind").equals("episode")?node.getString("title"):node.optString("episodeTitle");
        String title=node.optString("rootTitle",node.optString("title"));
        String name=title+(episodeTitle.isEmpty()?"":" · "+episodeTitle);
        String rootId=node.getString("root"),image=node.optString("image"),description=node.optString("description");
        JSONArray entries=new JSONArray();
        Map<String,JSONObject> unavailable=new LinkedHashMap<>();
        Set<String> seen=new HashSet<>();
        for(JSONArray response:replies.values){
            for(int i=0;i<response.length()&&entries.length()<200;i++){
                JSONObject stream=response.optJSONObject(i);
                if(stream==null)continue;
                String url=stream.optString("url");
                String identity=url.isEmpty()?stream.optString("infoHash")+":"+stream.optInt("fileIdx",-1):url;
                if(seen.contains(identity))continue;
                Map<String,String> headers=StremioModel.directStreamHeaders(stream);
                if(headers==null){
                    if(unavailable.size()<200)unavailable.putIfAbsent(identity,stream);
                    continue;
                }
                seen.add(identity);
                TvItem item=new TvItem();
                item.stremio=true;
                item.stremioType=type;
                item.stremioRoot=rootId;
                item.rootTitle=title;
                item.asset=video;
                item.type=type.equals("movie")?"Movie":"Episode";
                item.name=name;
                item.description=description;
                item.image=image;
                item.stream=url;
                item.headers.putAll(headers);
                String id="stremio-stream:"+UUID.nameUUIDFromBytes((type+"|"+video+"|"+url).getBytes(StandardCharsets.UTF_8));
                streams.put(id,item);
                entries.put(Provider.obj("id",id,"title",StremioModel.streamLabel(stream),"description",name,
                    "image",image,"type",item.type,"playable",true));
            }
        }
        boolean playable=entries.length()>0;
        for(Map.Entry<String,JSONObject> source:unavailable.entrySet()){
            if(entries.length()>=200)break;
            if(seen.contains(source.getKey()))continue;
            JSONObject stream=source.getValue();
            entries.put(node(Provider.obj("kind","unsupported","type",type,"root",rootId,"video",source.getKey(),
                "title",StremioModel.streamLabel(stream)+" · Unavailable",
                "description",stream.has("infoHash")?"This source needs a torrent engine. Choose a direct streaming source."
                    :"This stream format or its required headers are unsupported.")));
        }
        String warning=playable?(replies.incomplete>0?"Some add-ons did not respond in time.":""):replies.incomplete>0?"Some stream add-ons timed out or could not load. Try again."
            :entries.length()==0?"No sources returned. Check your configured Stremio add-ons.":"No playable sources were returned.";
        JSONObject result=page(title,description,new JSONArray().put(shelf("Choose a source",entries)),warning)
            .put("episode",episodeTitle);
        if(playable){
            if(sourcePages.size()>=12&&!sourcePages.containsKey(pageId))
                sourcePages.remove(sourcePages.keySet().iterator().next());
            sourcePages.put(pageId,new CachedSources(result));
        }
        return result;
    }
    TvItem item(String id){return streams.get(id);}
    private String accountPreference(String prefix){
        String identity=user.isEmpty()?key:user;
        return prefix+UUID.nameUUIDFromBytes(identity.getBytes(StandardCharsets.UTF_8));
    }
    private String progressKey(){return accountPreference("stremio-progress:");}
    private String libraryKey(){return accountPreference("stremio-local-library:");}
    private String historyKey(){return accountPreference("stremio-watch-history:");}
    private JSONObject local(){try{return new JSONObject(prefs.getString(progressKey(),"{}"));}catch(Exception ignored){return new JSONObject();}}
    private String librarySnapshotKey(){return accountPreference("stremio-resume-snapshot:");}
    private JSONArray cachedLibrary(){
        try{return new JSONArray(prefs.getString(librarySnapshotKey(),"[]"));}
        catch(JSONException invalid){return new JSONArray();}
    }
    private void saveLibrarySnapshot(JSONArray imported){
        JSONObject progress=local();
        JSONArray snapshot=new JSONArray();
        try{
            for(int i=0;i<imported.length();i++){
                JSONObject record=imported.optJSONObject(i);
                if(record==null)continue;
                String type=record.optString("type"),id=record.optString("_id");
                if(id.isEmpty()||!(type.equals("movie")||type.equals("series")))continue;
                JSONObject state=record.optJSONObject("state");
                if(!progress.has(type+":"+id)&&(state==null||state.optLong("timeOffset")<=0))continue;
                JSONObject entry=new JSONObject();
                for(String field:Arrays.asList("_id","type","name","poster","description","trailer","removed","temp"))
                    if(record.has(field))entry.put(field,record.opt(field));
                if(state!=null){
                    JSONObject bookmark=new JSONObject();
                    for(String field:Arrays.asList("lastWatched","timeOffset","duration","video_id"))
                        if(state.has(field))bookmark.put(field,state.opt(field));
                    entry.put("state",bookmark);
                }
                snapshot.put(entry);
            }
            String storageKey=librarySnapshotKey(),serialized=snapshot.toString();
            if(!serialized.equals(prefs.getString(storageKey,"[]")))prefs.edit().putString(storageKey,serialized).apply();
        }catch(JSONException ignored){}
    }
    private JSONObject localLibrary(){
        try{return new JSONObject(prefs.getString(libraryKey(),"{}"));}
        catch(JSONException invalid){return new JSONObject();}
    }
    private static boolean savedRecord(JSONObject record){
        return record!=null&&!record.optBoolean("removed")&&!record.optBoolean("temp");
    }
    private boolean imported(String type,String id){
        JSONArray imported=library;
        for(int i=0;i<imported.length();i++){
            JSONObject record=imported.optJSONObject(i);
            if(savedRecord(record)&&type.equals(record.optString("type"))&&id.equals(record.optString("_id")))return true;
        }
        return false;
    }
    private String libraryState(String type,String id){
        if(imported(type,id))return "imported";
        return localLibrary().has(type+":"+id)?"saved":"available";
    }
    private String registerLibraryNode(String type,String id,String title,String description,String image,String trailer)throws Exception{
        return node(Provider.obj("kind","library-detail","type",type,"root",id,"title",title,
            "description",description,"image",image,"trailer",trailer)).getString("id");
    }

    private JSONObject contextNode(String id)throws IOException{
        if(!signedIn())throw new IOException("Connect Box Office to manage this title.");
        JSONObject entry=id==null?null:nodes.get(id);
        if(entry!=null){
            String type=entry.optString("type"),kind=entry.optString("kind");
            if((type.equals("movie")||type.equals("series"))&&!entry.optString("root").isEmpty()&&
                Arrays.asList("meta","library-detail","episode","continue","continue-movie","continue-series","watch").contains(kind))
                return entry;
        }
        throw new IOException("This title page has expired. Open it again.");
    }

    private static String contextVideo(JSONObject entry){
        return entry.optString("type").equals("movie")?entry.optString("root"):entry.optString("video");
    }

    synchronized JSONObject contextOptions(String nodeId)throws Exception{
        JSONObject selected=nodeId==null?null:nodes.get(nodeId);
        if(selected!=null&&"season".equals(selected.optString("kind")))
            return withSeasonProgress(Provider.obj("kind","season","title",selected.optString("title")),
                seasonWatchTargets(selected),watchHistory());

        JSONObject entry=contextNode(nodeId);
        String type=entry.getString("type"),id=entry.getString("root"),kind=entry.getString("kind");
        String title=entry.optString("title"),rootTitle=entry.optString("rootTitle",title);
        String video=contextVideo(entry);
        String libraryId=nodeId("library-detail",type,id,"","","");
        JSONObject libraryNode=nodes.get(libraryId);
        if(libraryNode==null&&!kind.equals("episode")){
            libraryId=registerLibraryNode(type,id,rootTitle,entry.optString("description"),entry.optString("image"),entry.optString("trailer"));
            libraryNode=nodes.get(libraryId);
        }
        if(libraryNode==null)libraryId="";
        String trailer=libraryNode==null?"":libraryNode.optString("trailer");
        if(!StremioModel.validTrailerId(trailer))trailer="";
        JSONObject state=state(type,id),history=watchHistory();
        String savedVideo=state.optString("video_id",type.equals("movie")?id:"");
        boolean hasResume=(video.isEmpty()||video.equals(savedVideo))&&resumableOffset(history,type,id,state)>0;
        String watchId="",watchState="";
        if(type.equals("movie")){
            watchId=libraryId;
            watchState=history.optString(watchKey(type,id,id));
        }else if(!video.isEmpty()){
            watchId=nodeId("episode",type,id,video,"","");
            if(!nodes.containsKey(watchId)){
                nodes.put(watchId,Provider.obj("kind","episode","type",type,"root",id,"video",video,
                    "title",entry.optString("episodeTitle",title),"rootTitle",rootTitle,
                    "image",entry.optString("image"),"description",entry.optString("description")));
            }
            watchState=history.optString(watchKey(type,id,video));
        }
        return Provider.obj("title",kind.equals("watch")?rootTitle:title,"kind",kind,"type",type,
            "libraryId",libraryId,"libraryState",libraryId.isEmpty()?"":libraryState(type,id),
            "watchId",watchId,"watchState",watchState,"hasResume",hasResume,"trailer",trailer);
    }

    synchronized void removeFromContinue(String nodeId)throws Exception{
        JSONObject entry=contextNode(nodeId);
        String type=entry.getString("type"),id=entry.getString("root"),video=contextVideo(entry);
        JSONObject current=state(type,id);
        String savedVideo=current.optString("video_id",type.equals("movie")?id:"");
        if(savedVideo.isEmpty()||current.optLong("timeOffset")<=0)return;
        if(!video.isEmpty()&&!video.equals(savedVideo))throw new IOException("The saved episode changed. Open Continue Watching again.");

        JSONObject progress=local();
        String recordKey=type+":"+id;
        JSONObject record=progress.optJSONObject(recordKey);
        if(record==null)record=Provider.obj("_id",id,"type",type,"name",entry.optString("rootTitle",entry.optString("title")),
            "poster",entry.optString("image"),"removed",true,"temp",true);
        long removalTime=Math.max(System.currentTimeMillis(),timestamp(current));
        record.put("state",Provider.obj("timeOffset",0,"duration",Math.max(0,current.optLong("duration")),
            "video_id",savedVideo,"lastWatched",Instant.ofEpochMilli(removalTime).toString()));
        progress.put(recordKey,record);
        trimProgress(progress);
        if(!prefs.edit().putString(progressKey(),progress.toString()).commit())
            throw new IOException("Continue Watching could not be updated on this TV.");
    }

    synchronized String setLibrary(String libraryId,boolean save)throws Exception{
        if(!signedIn())throw new IOException("Connect Box Office to update My Library.");
        JSONObject detail=nodes.get(libraryId);
        if(detail==null||!"library-detail".equals(detail.optString("kind")))
            throw new IOException("This title page has expired. Open it again.");
        String type=detail.getString("type"),id=detail.getString("root");
        if(imported(type,id))return "imported";
        JSONObject saved=localLibrary();
        String entry=type+":"+id;
        if(save)saved.put(entry,Provider.obj("_id",id,"type",type,"name",detail.optString("title"),
            "poster",detail.optString("image"),"description",detail.optString("description"),
            "trailer",detail.optString("trailer")));
        else saved.remove(entry);
        if(!prefs.edit().putString(libraryKey(),saved.toString()).commit())throw new IOException("My Library could not be saved on this TV.");
        return save?"saved":"available";
    }
    private JSONObject watchHistory(){
        try{return new JSONObject(prefs.getString(historyKey(),"{}"));}
        catch(JSONException invalid){return new JSONObject();}
    }
    private static String watchKey(String type,String root,String video){
        return type+":"+root.length()+":"+root+":"+video;
    }
    private String watchTarget(String id)throws Exception{
        if(!signedIn())throw new IOException("Connect Box Office to update watch status.");
        JSONObject target=id==null?null:nodes.get(id);
        if(target!=null){
            String root=target.getString("root"),type=target.getString("type"),kind=target.getString("kind");
            if(type.equals("movie")&&kind.equals("library-detail"))return watchKey(type,root,root);
            if(type.equals("series")&&kind.equals("episode"))return watchKey(type,root,target.getString("video"));
        }
        throw new IOException("This title page has expired. Open it again.");
    }
    synchronized String watchStatus(String id)throws Exception{
        return watchHistory().optString(watchTarget(id));
    }
    synchronized String setWatchStatus(String id,String status)throws Exception{
        if(status==null||!status.isEmpty()&&!status.equals("watched")&&!status.equals("finished"))throw new IOException("Invalid watch status.");
        String target=watchTarget(id);
        JSONObject history=watchHistory();
        if(status.isEmpty())history.remove(target);
        else history.put(target,status);
        if(!prefs.edit().putString(historyKey(),history.toString()).commit())
            throw new IOException("Watch status could not be saved on this TV.");
        return status;
    }
    private Set<String> availableSeasonWatchTargets(JSONObject season)throws IOException{
        if(!signedIn())throw new IOException("Connect Box Office to update watch status.");
        if(season==null||!"season".equals(season.optString("kind"))||!"series".equals(season.optString("type")))
            throw new IOException("This season is no longer available. Open TV Shows again.");
        String root=season.optString("root"),seasonVideo=season.optString("video");
        JSONArray episodes=season.optJSONArray("episodes");
        Set<String> targets=new LinkedHashSet<>();
        if(!root.isEmpty()&&episodes!=null)for(int i=0;i<episodes.length();i++){
            JSONObject tile=episodes.optJSONObject(i);
            JSONObject episode=tile==null?null:nodes.get(tile.optString("id"));
            if(episode==null||!"episode".equals(episode.optString("kind"))||!"series".equals(episode.optString("type"))
                ||!root.equals(episode.optString("root"))||!episode.has("season")
                ||!seasonVideo.equals("season:"+episode.optInt("season",Integer.MIN_VALUE)))continue;
            String video=episode.optString("video");
            if(!video.isEmpty())targets.add(watchKey("series",root,video));
        }
        return targets;
    }

    private Set<String> seasonWatchTargets(JSONObject season)throws IOException{
        Set<String> targets=availableSeasonWatchTargets(season);
        if(targets.isEmpty())throw new IOException("This season has no available episodes.");
        return targets;
    }

    private static boolean isWatched(String status){
        return "watched".equals(status)||"finished".equals(status);
    }

    private static JSONObject withSeasonProgress(JSONObject result,Set<String> targets,JSONObject history)throws JSONException{
        int watched=0;
        for(String target:targets)if(isWatched(history.optString(target)))watched++;
        return result.put("watchedCount",watched).put("episodeCount",targets.size())
            .put("watchState",!targets.isEmpty()&&watched==targets.size()?"watched":"");
    }

    synchronized int markSeasonWatched(String seasonId,int expectedSession)throws Exception{
        if(expectedSession!=session)throw new IOException("The account changed. Open TV Shows again.");
        Set<String> targets=seasonWatchTargets(seasonId==null?null:nodes.get(seasonId));
        JSONObject history=watchHistory();
        boolean changed=false;
        for(String target:targets){
            if(isWatched(history.optString(target)))continue;
            history.put(target,"watched");
            changed=true;
        }
        if(changed&&!prefs.edit().putString(historyKey(),history.toString()).commit())
            throw new IOException("Watch status could not be saved on this TV.");
        return targets.size();
    }

    private static long resumableOffset(JSONObject history,String type,String root,JSONObject state){
        String video=state.optString("video_id",type.equals("movie")?root:"");
        return history.optString(watchKey(type,root,video)).equals("finished")?0:state.optLong("timeOffset");
    }
    private static long timestamp(JSONObject state){try{return state==null?0:Instant.parse(state.optString("lastWatched")).toEpochMilli();}catch(Exception e){return 0;}}
    private static JSONObject latestState(JSONObject imported,JSONObject localRecord){
        JSONObject current=localRecord==null?null:localRecord.optJSONObject("state");
        if(current!=null&&timestamp(current)>=timestamp(imported))return current;
        return imported==null?new JSONObject():imported;
    }
    private JSONObject state(String type,String root){
        JSONObject state=null;
        JSONArray saved=library;
        for(int i=0;i<saved.length();i++){
            JSONObject record=saved.optJSONObject(i);
            if(record!=null&&root.equals(record.optString("_id"))&&type.equals(record.optString("type"))){
                state=record.optJSONObject("state");
                break;
            }
        }
        return latestState(state,local().optJSONObject(type+":"+root));
    }
    synchronized long resume(TvItem item){JSONObject state=state(item.stremioType,item.stremioRoot);return item.asset.equals(state.optString("video_id",item.stremioType.equals("movie")?item.stremioRoot:""))?resumableOffset(watchHistory(),item.stremioType,item.stremioRoot,state):0;}
    private static void trimProgress(JSONObject progress){
        List<String> keys=new ArrayList<>();
        progress.keys().forEachRemaining(keys::add);
        keys.sort((a,b)->Long.compare(timestamp(progress.optJSONObject(b).optJSONObject("state")),
            timestamp(progress.optJSONObject(a).optJSONObject("state"))));
        for(int i=100;i<keys.size();i++)progress.remove(keys.get(i));
    }
    synchronized void record(TvItem item,long position,long duration,int expectedSession){
        if(expectedSession==session)record(item,position,duration);
    }
    synchronized boolean playbackFinished(TvItem item,int expectedSession){
        if(expectedSession!=session||!signedIn()||!item.stremio)return false;
        JSONObject saved=state(item.stremioType,item.stremioRoot);
        String savedVideo=saved.optString("video_id");
        // A different episode may already have the series bookmark.
        boolean clearResume=saved.optLong("timeOffset")<=0||savedVideo.isEmpty()||savedVideo.equals(item.asset);
        try{
            SharedPreferences.Editor changes=prefs.edit();
            if(clearResume)writeProgress(changes,item,0,0);
            boolean marked=false;
            if("series".equals(item.stremioType)&&!item.live&&!item.stremioRoot.isEmpty()&&!item.asset.isEmpty()){
                JSONObject history=watchHistory();
                String target=watchKey("series",item.stremioRoot,item.asset);
                if(!isWatched(history.optString(target))){
                    history.put(target,"watched");
                    changes.putString(historyKey(),history.toString());
                    marked=true;
                }
            }
            if(clearResume||marked)changes.apply();
            return marked;
        }catch(JSONException invalid){return false;}
    }
    private void writeProgress(SharedPreferences.Editor changes,TvItem item,long position,long duration)throws JSONException{
        JSONObject saved=local();
        JSONObject state=Provider.obj("timeOffset",position,"duration",Math.max(0,duration),
            "video_id",item.asset,"lastWatched",Instant.now().toString());
        JSONObject detail=nodes.get(nodeId("library-detail",item.stremioType,item.stremioRoot,"","",""));
        saved.put(item.stremioType+":"+item.stremioRoot,Provider.obj("_id",item.stremioRoot,
            "type",item.stremioType,"name",item.rootTitle,"poster",item.image,"description",item.description,
            "trailer",detail==null?"":detail.optString("trailer"),"removed",true,"temp",true,"state",state));
        trimProgress(saved);
        changes.putString(progressKey(),saved.toString());
    }
    synchronized void record(TvItem item,long position,long duration){
        if(!signedIn()||!item.stremio)return;
        try{
            boolean completed=position<10000||(duration>0&&position>=duration-30000);
            SharedPreferences.Editor changes=prefs.edit();
            writeProgress(changes,item,completed?0:position,duration);
            if(!completed){
                JSONObject history=watchHistory();
                String target=watchKey(item.stremioType,item.stremioRoot,item.asset);
                if(history.optString(target).equals("finished")){
                    history.put(target,"watched");
                    changes.putString(historyKey(),history.toString());
                }
            }
            changes.apply();
        }catch(Exception ignored){}
    }
    private synchronized JSONObject libraryShelf(String type,boolean continuing)throws Exception{
        Map<String,JSONObject> combined=new LinkedHashMap<>();
        Map<String,JSONObject> importedStates=new HashMap<>();
        JSONArray imported=library;
        for(int i=0;i<imported.length();i++){
            JSONObject record=imported.optJSONObject(i);
            if(record==null)continue;
            String id=record.optString("type")+":"+record.optString("_id");
            if(continuing&&!combined.containsKey(id))importedStates.put(id,record.optJSONObject("state"));
            combined.put(id,record);
        }
        JSONObject additions=continuing?local():localLibrary();
        for(Iterator<String> keys=additions.keys();keys.hasNext();){
            String id=keys.next();
            JSONObject record=additions.optJSONObject(id);
            if(record==null)continue;
            if(continuing)combined.putIfAbsent(id,record);
            else if(!savedRecord(combined.get(id)))combined.put(id,record);
        }
        if(continuing)return continueShelf(type,combined,importedStates,additions);
        List<JSONObject> records=new ArrayList<>(combined.values());
        records.sort(Comparator.comparing(record->record.optString("name")));
        JSONArray entries=new JSONArray();
        for(JSONObject record:records){
            String t=record.optString("type"),id=record.optString("_id"),name=record.optString("name");
            if((!type.isEmpty()&&!type.equals(t))||id.isEmpty()||name.isEmpty()||!savedRecord(record))continue;
            entries.put(node(Provider.obj("kind","meta","type",t,"root",id,"title",name,"rootTitle",name,
                "image",record.optString("poster"),"description",record.optString("description"),"trailer",record.optString("trailer"))));
        }
        return entries.length()==0?null:shelf("My library",entries);
    }
    private record Bookmark(JSONObject record,String video,long position,long duration,long watchedAt){}
    private JSONObject continueShelf(String type,Map<String,JSONObject> combined,Map<String,JSONObject> importedStates,
            JSONObject localProgress)throws Exception{
        JSONObject history=watchHistory();
        List<Bookmark> bookmarks=new ArrayList<>();
        for(Map.Entry<String,JSONObject> entry:combined.entrySet()){
            JSONObject record=entry.getValue();
            String t=record.optString("type"),id=record.optString("_id");
            if((!type.isEmpty()&&!type.equals(t))||id.isEmpty()||record.optString("name").isEmpty()
                ||(record.optBoolean("removed")&&!record.optBoolean("temp")))continue;
            String key=entry.getKey();
            JSONObject state=latestState(importedStates.get(key),localProgress.optJSONObject(key));
            long position=resumableOffset(history,t,id,state);
            String video=state.optString("video_id",t.equals("movie")?id:"");
            if(position>0&&!video.isEmpty())bookmarks.add(new Bookmark(record,video,position,state.optLong("duration"),timestamp(state)));
        }
        bookmarks.sort(Comparator.comparingLong(Bookmark::watchedAt).reversed());
        JSONArray entries=new JSONArray();
        for(Bookmark bookmark:bookmarks.subList(0,Math.min(100,bookmarks.size()))){
            JSONObject record=bookmark.record();
            String typeName=record.optString("type"),id=record.optString("_id"),name=record.optString("name");
            String kind=typeName.equals("series")?"continue-series":"continue-movie";
            entries.put(node(Provider.obj("kind",kind,"type",typeName,"root",id,"video",bookmark.video(),"title",name,"rootTitle",name,
                "image",record.optString("poster"),"description",record.optString("description","Resume saved playback"),
                "trailer",record.optString("trailer"),"position",bookmark.position(),"duration",bookmark.duration())));
        }
        return entries.length()==0?null:shelf("Continue watching",entries);
    }
    private JSONObject withCurrentLibrary(JSONObject cached,String type)throws Exception{
        JSONObject copy=new JSONObject(cached.toString());JSONArray rows=new JSONArray(),old=copy.getJSONArray("shelves");JSONObject resume=libraryShelf(type,true),saved=libraryShelf(type,false);if(resume!=null)rows.put(resume);if(saved!=null)rows.put(saved);for(int i=0;i<old.length();i++){JSONObject row=old.getJSONObject(i);if(!Arrays.asList("Continue watching","My library").contains(row.optString("title")))rows.put(row);}copy.put("shelves",rows);return copy;
    }
    synchronized void close(){session++;sourcePages.clear();episodeOrders.clear();workers.shutdownNow();sourceWorkers.shutdownNow();continueWorker.shutdownNow();}
}
