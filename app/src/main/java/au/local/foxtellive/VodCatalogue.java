package au.local.foxtellive;

import org.json.*;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.*;

/** Provider collections and navigation; the web UI receives metadata, never tokens. */
final class VodCatalogue {
    private static final Set<String> SPORTS_FOLDERS=new HashSet<>(Arrays.asList("navigation","show","season","collection","sport","competition"));
    private static final Set<String> REPLAY_TYPES=new HashSet<>(Arrays.asList("replay","catchup","condensed"));
    private static final Set<String> NON_REPLAY_TYPES=new HashSet<>(Arrays.asList("highlights","trailer","show","upcoming"));
    private static final String SHOW_GROUP_PREFIX="sports-show-group:";
    private static final String OTHER_SPORTS="Other Sports";
    private static final String BROWSE_BY_SPORT="Browse by Sport";
    private final StandaloneTv tv;
    private final android.content.SharedPreferences prefs;
    private final Map<String,TvItem> items=new ConcurrentHashMap<>();
    private final Map<String,JSONObject> pages=new HashMap<>();
    private final Map<String,Long> times=new HashMap<>();
    private final ExecutorService workers=Executors.newFixedThreadPool(4);
    VodCatalogue(StandaloneTv tv,android.content.SharedPreferences prefs){this.tv=tv;this.prefs=prefs;}
    TvItem item(String id){TvItem direct=tv.stremio.item(id);return direct!=null?direct:items.get(id);}
    void clear(){synchronized(pages){pages.clear();times.clear();}items.clear();}
    static boolean playable(TvItem item){return Arrays.asList("Movie","Episode","Live","CatchUp","Video","Highlights","OnDemand","Condensed","Replay","Trailer").contains(item.type)||item.nav.isEmpty();}
    String id(TvItem item){String key=item.provider.brand+"|"+item.asset+"|"+item.nav;String id=UUID.nameUUIDFromBytes(key.getBytes(StandardCharsets.UTF_8)).toString();items.put(id,item);return id;}
    private JSONObject json(TvItem item)throws Exception{return Provider.obj("id",id(item),"title",item.name,"description",item.description,"image",item.image,"type",item.type,"playable",playable(item));}
    void saveResume(TvItem item,long position,long duration){
        if(item.stremio){tv.stremio.record(item,position,duration);return;}
        try{JSONObject saved=new JSONObject(prefs.getString("vod-resume-items","{}"));String key=id(item);
            if(position<10000||(duration>0&&position>=duration-30000))saved.remove(key);
            else saved.put(key,Provider.obj("brand",item.provider.brand,"asset",item.asset,"name",item.name,"description",item.description,"image",item.image,"type",item.type,"nav",item.nav,"position",position,"duration",duration,"updated",System.currentTimeMillis()));
            List<String> keys=new ArrayList<>();saved.keys().forEachRemaining(keys::add);keys.sort((a,b)->Long.compare(saved.optJSONObject(b).optLong("updated"),saved.optJSONObject(a).optLong("updated")));for(int i=40;i<keys.size();i++)saved.remove(keys.get(i));
            prefs.edit().putString("vod-resume-items",saved.toString()).apply();
        }catch(Exception ignored){}
    }
    private JSONObject resumeRow(String category)throws Exception{
        JSONObject saved=new JSONObject(prefs.getString("vod-resume-items","{}"));List<JSONObject> records=new ArrayList<>();saved.keys().forEachRemaining(k->records.add(saved.optJSONObject(k)));records.sort((a,b)->Long.compare(b.optLong("updated"),a.optLong("updated")));JSONArray entries=new JSONArray();
        for(JSONObject record:records){Provider provider="KAYO".equals(record.optString("brand"))?tv.kayo:tv.binge;
            if(!provider.signedIn())continue;
            if(!"all".equals(category)&&("sport".equals(category)!=(provider==tv.kayo)))continue;
            if(!"all".equals(category)&&provider==tv.binge&&("movies".equals(category)!=record.optString("type").equals("Movie")))continue;
            TvItem item=new TvItem();item.provider=provider;item.asset=record.optString("asset");item.name=record.optString("name");item.description=record.optString("description");item.image=record.optString("image");item.type=record.optString("type");item.nav=record.optString("nav");
            JSONObject tile=json(item);tile.put("position",record.optLong("position"));tile.put("duration",record.optLong("duration"));entries.put(tile);
        }
        return entries.length()==0?null:Provider.obj("title","Continue watching","items",entries);
    }
    private JSONObject withResume(JSONObject page,String category)throws Exception{JSONObject copy=new JSONObject(page.toString());JSONObject row=resumeRow(category);if(row!=null){JSONArray shelves=new JSONArray().put(row),source=copy.getJSONArray("shelves");for(int i=0;i<source.length();i++)shelves.put(source.get(i));copy.put("shelves",shelves);}return copy;}
    JSONObject search(String query)throws Exception{
        if(query.trim().isEmpty())throw new IOException("Enter a title, team or sport.");JSONArray shelves=new JSONArray();boolean connected=false;int failures=0;
        if(tv.stremio.signedIn()){connected=true;try{JSONArray rows=tv.stremio.search(query).getJSONArray("shelves");for(int i=0;i<rows.length();i++)shelves.put(rows.getJSONObject(i));}catch(Exception error){failures++;}}
        for(Provider provider:Arrays.asList(tv.kayo)){if(!provider.signedIn())continue;connected=true;
            try{JSONObject data=provider.metadata(Provider.url("https://search.discovery.indazn.com/v1/search","searchTerm",query,"langCode","en","country","au","openBrowse","false","brand",provider.brand.toLowerCase(Locale.ROOT)));JSONArray results=data.optJSONArray("Results"),entries=new JSONArray();Set<String> seen=new HashSet<>();
                if(results!=null)for(int i=0;i<results.length();i++)for(TvItem item:provider.tiles(results.getJSONObject(i)))if(!item.name.isEmpty()&&(!item.asset.isEmpty()||!item.nav.isEmpty())){JSONObject tile=json(item);if(seen.add(tile.getString("id")))entries.put(tile);}
                if(entries.length()>0)shelves.put(Provider.obj("title",provider==tv.kayo?"Sport":"Movies & shows","items",entries));
            }catch(Exception error){failures++;}
        }
        if(!connected)throw new IOException("Connect Stremio or your sports account under Settings to search.");
        if(shelves.length()==0&&failures>0)throw new IOException("Search could not load. Please try again.");
        String warning=shelves.length()==0?"No matching titles found.":failures>0?"One service could not be searched.":"";
        JSONObject resume=resumeRow("sport");if(resume!=null){JSONArray combined=new JSONArray().put(resume);for(int i=0;i<shelves.length();i++)combined.put(shelves.get(i));shelves=combined;}
        return Provider.obj("title","Search: "+query,"description","","shelves",shelves,"warning",warning);
    }
    void refreshContinue(boolean force,Runnable onUpdated){tv.stremio.refreshContinue(force,onUpdated);}
    JSONObject browse(String category,String parent,boolean force)throws Exception{
        if(Arrays.asList("movies","shows","continue","library").contains(category)||parent.startsWith("stremio:"))return tv.stremio.browse(category,parent,force);
        if(category.equals("sports-replays")||category.equals("sports-shows"))return sports(category,parent,force);
        if(!Arrays.asList("movies","shows","sport","search").contains(category))throw new IOException("Choose Movies, Shows or Sport.");
        TvItem container=parent.isEmpty()?null:items.get(parent);
        Provider provider="search".equals(category)&&container!=null?container.provider:"sport".equals(category)?tv.kayo:tv.binge;
        if(!provider.signedIn())throw new IOException("Sign in under Settings → Hubbl sign-in / accounts to browse this library.");
        if(!parent.isEmpty()&&(container==null||container.provider!=provider))throw new IOException("This collection has expired. Open the library again.");
        String key=category+"|"+parent;
        synchronized(pages){if(!force&&pages.containsKey(key)&&System.currentTimeMillis()-times.get(key)<300000)return parent.isEmpty()?withResume(pages.get(key),category):pages.get(key);}
        String group="movies".equals(category)?"Movie":"shows".equals(category)?"Show":"Home";
        String params="PageType:"+group+";ContentType:None";
        if(container!=null){params=container.nav;group="ShowDetail";for(String part:params.split(";"))if(part.startsWith("PageType:"))group=part.substring(9);}
        final String defaultParams=params;
        JSONArray metadata=provider.rails(group,params);
        List<Future<JSONObject>> requests=new ArrayList<>();Set<String> seen=new HashSet<>();
        if(params.contains("ContentType:Season")){seen.add("Episodes");requests.add(workers.submit(()->rail(provider,"Episodes",defaultParams,"RulesetRail")));}
        for(int i=0;i<metadata.length();i++){
            JSONObject row=metadata.getJSONObject(i);String id=Provider.string(row,"Id");
            if(id.isEmpty()||id.equalsIgnoreCase("Hero")||id.toLowerCase(Locale.ROOT).contains("continuewatching")||!seen.add(id))continue;
            String railParams=Provider.string(row,"Params"),service=Provider.string(row,"Service");
            requests.add(workers.submit(()->rail(provider,id,railParams.isEmpty()?defaultParams:railParams,service.isEmpty()?"Rail":service)));
        }
        JSONArray shelves=new JSONArray();String warning="";
        for(Future<JSONObject> request:requests)try{JSONObject row=request.get();if(row!=null)shelves.put(row);}catch(Exception error){warning="Some collections could not load. Choose Refresh to retry.";}
        if(shelves.length()==0)throw new IOException(warning.isEmpty()?"No titles are currently available in this collection.":warning);
        JSONObject page=Provider.obj("title",container==null?("movies".equals(category)?"Movies":"shows".equals(category)?"Shows":"Sport"):container.name,"description",container==null?"":container.description,"shelves",shelves,"warning",warning);
        synchronized(pages){if(pages.size()>40){pages.clear();times.clear();}pages.put(key,page);times.put(key,System.currentTimeMillis());}
        return parent.isEmpty()?withResume(page,category):page;
    }
    private JSONObject sports(String category,String parent,boolean force)throws Exception{
        if(category.equals("sports-shows")){
            if(parent.startsWith(SHOW_GROUP_PREFIX))return showView(sportsPage(category,"",force),parent);
            if(parent.isEmpty())return showView(sportsPage(category,"",force),"");
        }
        return sportsPage(category,parent,force);
    }
    private JSONObject sportsPage(String category,String parent,boolean force)throws Exception{
        Provider provider=tv.kayo;
        if(!provider.signedIn())throw new IOException("Connect your sports subscription under Extra → System Setup → Accounts.");
        TvItem container=parent.isEmpty()?null:items.get(parent);
        if(!parent.isEmpty()&&(container==null||container.provider!=provider||groupFor(container.nav).isEmpty()))
            throw new IOException("This sports collection has expired. Open Sports again.");
        boolean replays=category.equals("sports-replays");
        String cacheKey=category+"|"+parent;
        synchronized(pages){
            JSONObject cached=pages.get(cacheKey);
            if(!force&&cached!=null&&System.currentTimeMillis()-times.get(cacheKey)<120000)return cached;
        }
        String title=container==null?(replays?"Replays by Sport":"Sports Shows"):container.name;
        String group=container==null?(replays?"Home":"Shows"):groupFor(container.nav);
        String params=container==null?"PageType:"+group+";ContentType:None":container.nav;
        Future<List<TvItem>> sportsMenu=container==null&&replays?
            workers.submit(()->provider.sportsTiles(provider.sportsRail("Sport","","Rail"))):null;
        List<SportsSection> sections=new ArrayList<>();
        boolean partial=false;
        try{
            List<Future<SportsSection>> pending=new ArrayList<>();
            List<JSONObject> descriptors=sportsRails(provider,group,params);
            if(sportsMenu!=null)descriptors.sort(Comparator.comparing(row->!replayHeading(row.optString("Title")+" "+row.optString("Id"))));
            int limit=sportsMenu==null?descriptors.size():Math.min(12,descriptors.size());
            for(JSONObject row:descriptors.subList(0,limit)){
                pending.add(workers.submit(()->sportsSection(provider,row,params)));
            }
            for(Future<SportsSection> future:pending)try{
                SportsSection section=future.get();
                if(section!=null)sections.add(section);
            }catch(ExecutionException error){partial=true;}
        }catch(InterruptedException error){
            if(sportsMenu!=null)sportsMenu.cancel(true);
            Thread.currentThread().interrupt();
            throw error;
        }catch(Exception error){partial=true;}

        JSONArray shelves=new JSONArray();
        Set<String> seen=new HashSet<>();
        if(sportsMenu!=null){
            try{
                List<TvItem> sports=sportsMenu.get();
                sports.removeIf(item->!sportsFolder(item));
                sports.sort(Comparator.comparing(item->item.name,String.CASE_INSENSITIVE_ORDER));
                addSportsShelf(shelves,BROWSE_BY_SPORT,sports,seen);
            }catch(ExecutionException error){partial=true;}
            List<TvItem> latest=new ArrayList<>();
            for(SportsSection section:sections){
                for(TvItem item:section.tiles)if(isReplay(item,section.title))latest.add(item);
            }
            latest.sort(Comparator.comparingLong((TvItem item)->item.startsAt).reversed());
            addSportsShelf(shelves,"Latest Replays",latest,seen);
        }else if(container==null&&!replays){
            groupSportsShows(sections,shelves);
        }else{
            for(SportsSection section:sections){
                List<TvItem> tiles=section.tiles;
                tiles.removeIf(item->!sportsFolder(item)&&(!onDemand(item)||(replays&&!isReplay(item,section.title))));
                if(replays)tiles.sort(Comparator.comparing((TvItem item)->!sportsFolder(item))
                    .thenComparing(Comparator.comparingLong((TvItem item)->item.startsAt).reversed()));
                addSportsShelf(shelves,section.title,tiles,seen);
            }
        }
        if(shelves.length()==0&&partial)throw new IOException("Sports could not load. Try opening the section again.");
        String warning=shelves.length()==0?(replays?"No replays are available in this section.":"No shows are available in this section."):
            partial?"Some sports collections could not load.":"";
        JSONObject page=Provider.obj("title",title,"description",container==null?"":container.description,
            "shelves",shelves,"warning",warning);
        if(shelves.length()>0)synchronized(pages){
            if(pages.size()>40){pages.clear();times.clear();}
            pages.put(cacheKey,page);
            times.put(cacheKey,System.currentTimeMillis());
        }
        return page;
    }
    private static JSONObject showView(JSONObject page,String groupId)throws Exception{
        JSONArray groups=page.getJSONArray("shelves"),cards=new JSONArray();
        for(int i=0;i<groups.length();i++){
            JSONObject group=groups.getJSONObject(i);
            String title=group.getString("title");
            String id=SHOW_GROUP_PREFIX+UUID.nameUUIDFromBytes(title.getBytes(StandardCharsets.UTF_8));
            if(!groupId.isEmpty()){
                if(groupId.equals(id))return Provider.obj("title",title,"description",
                    "","warning",page.optString("warning"),"shelves",new JSONArray().put(group));
                continue;
            }
            JSONArray items=group.getJSONArray("items");
            String image="",fallback="";
            for(int j=0;j<items.length();j++){
                JSONObject item=items.getJSONObject(j);
                image=item.optString("image");fallback=item.optString("fallbackImage");
                if(!image.isEmpty()||!fallback.isEmpty())break;
            }
            cards.put(Provider.obj("id",id,"title",title,"image",image,"fallbackImage",fallback,"playable",false));
        }
        if(!groupId.isEmpty())throw new IOException("This sports group has expired. Open Sports again.");
        JSONArray shelves=cards.length()==0?new JSONArray():
            new JSONArray().put(Provider.obj("title",BROWSE_BY_SPORT,"items",cards));
        return Provider.obj("title","Shows by Sport",
            "description",page.optString("description"),"warning",page.optString("warning"),
            "shelves",shelves);
    }
    private static List<JSONObject> sportsRails(Provider provider,String group,String params)throws Exception{
        JSONArray data=provider.rails(group,params);
        List<JSONObject> rows=new ArrayList<>();
        Set<String> seen=new HashSet<>();
        for(int index=0;index<data.length();index++){
            JSONObject row=data.optJSONObject(index);
            if(row==null)continue;
            String id=row.optString("Id"),normalized=id.toLowerCase(Locale.ROOT);
            if(id.isEmpty()||normalized.equals("hero")||normalized.contains("continuewatching")
                    ||!seen.add(id+"|"+row.optString("Params")))continue;
            rows.add(row);
        }
        return rows;
    }
    private record SportsSection(String title,List<TvItem> tiles) {}
    private SportsSection sportsSection(Provider provider,JSONObject row,String params)throws Exception{
        String id=row.getString("Id"),railParams=row.optString("Params");
        JSONObject data=provider.sportsRail(id,railParams.isEmpty()?params:railParams,row.optString("Service","Rail"));
        if("Hero".equalsIgnoreCase(data.optString("Type")))return null;
        List<TvItem> tiles=provider.sportsTiles(data);
        if(tiles.isEmpty())return null;
        String title=data.optString("Title",row.optString("Title"));
        if(title.trim().isEmpty())title=row.optString("Title");
        if(title.trim().isEmpty()||title.matches("[0-9a-fA-F-]{8,}"))title="Programmes";
        return new SportsSection(title,tiles);
    }
    private void addSportsShelf(JSONArray shelves,String title,List<TvItem> tiles,Set<String> seen)throws Exception{
        JSONArray entries=new JSONArray();
        for(TvItem item:tiles){
            String key=sportsFolder(item)?item.nav:item.asset;
            if(item.name.trim().isEmpty()||!seen.add(key))continue;
            entries.put(json(item).put("playable",!sportsFolder(item)).put("fallbackImage",item.fallbackImage));
        }
        if(entries.length()>0)shelves.put(Provider.obj("title",title,"items",entries));
    }
    private void groupSportsShows(List<SportsSection> sections,JSONArray shelves)throws Exception{
        Set<String> navigableShows=new HashSet<>();
        for(SportsSection section:sections)for(TvItem item:section.tiles){
            if(sportsFolder(item)&&groupFor(item.nav).equals("Show")){
                String id=showId(item);
                if(!id.isEmpty())navigableShows.add(id);
            }
        }
        Map<String,TvItem> shows=new LinkedHashMap<>();
        for(SportsSection section:sections){
            for(TvItem item:section.tiles){
                boolean folder=sportsFolder(item);
                if(item.name.trim().isEmpty()||(!folder&&(!onDemand(item)||navigableShows.contains(showId(item)))))continue;
                String identity=folder?item.nav:item.asset;
                TvItem existing=shows.putIfAbsent(identity,item);
                String sport=sportGroup(item.sport,section.title);
                if(existing==null)item.sport=sport;
                else{
                    if(existing.sport.equals(OTHER_SPORTS))existing.sport=sport;
                    if(existing.image.isEmpty())existing.image=item.image;
                    if(existing.fallbackImage.isEmpty())existing.fallbackImage=item.fallbackImage;
                }
            }
        }
        Map<String,List<TvItem>> sports=new TreeMap<>(Comparator.comparing((String sport)->OTHER_SPORTS.equals(sport))
            .thenComparing(String.CASE_INSENSITIVE_ORDER));
        for(TvItem show:shows.values())sports.computeIfAbsent(show.sport,key->new ArrayList<>()).add(show);
        Set<String> seen=new HashSet<>();
        for(Map.Entry<String,List<TvItem>> group:sports.entrySet()){
            List<TvItem> groupShows=group.getValue();
            groupShows.sort(Comparator.comparing(item->item.name,String.CASE_INSENSITIVE_ORDER));
            addSportsShelf(shelves,group.getKey(),groupShows,seen);
        }
    }
    private static String showId(TvItem item){
        String id=navValue(item.nav,"ContentId:");
        return groupFor(item.nav).equals("Show")&&!id.isEmpty()?id:item.competitionId;
    }
    static String sportGroup(String sport,String shelf){
        String title=sport.trim();
        if(title.isEmpty()){
            title=switch(shelf.toLowerCase(Locale.ROOT)){
                case "afl shows" -> "Australian Rules";
                case "rugby league shows" -> "Rugby League";
                case "cricket shows" -> "Cricket";
                default -> OTHER_SPORTS;
            };
        }
        return switch(title.toLowerCase(Locale.ROOT)){
            case "motor","motor sport" -> "Motorsport";
            case "other","other sports" -> OTHER_SPORTS;
            default -> title;
        };
    }
    static String groupFor(String params){
        return navValue(params,"PageType:");
    }
    private static String navValue(String params,String key){
        for(String part:params.split(";"))if(part.startsWith(key))return part.substring(key.length());
        return "";
    }
    static boolean sportsFolder(TvItem item){
        return !item.live&&SPORTS_FOLDERS.contains(item.type.toLowerCase(Locale.ROOT))
            &&!groupFor(item.nav).isEmpty();
    }
    private static boolean onDemand(TvItem item){
        return !item.live&&!item.asset.isEmpty()&&!item.type.toLowerCase(Locale.ROOT).startsWith("upcoming")
            &&(item.startsAt<=0||item.startsAt<=System.currentTimeMillis());
    }
    private static boolean replayHeading(String title){
        String text=title.toLowerCase(Locale.ROOT);
        return text.contains("replay")||text.contains("full match")||text.contains("catch up");
    }
    static boolean isReplay(TvItem item,String sectionTitle){
        if(!onDemand(item)||sportsFolder(item))return false;
        String type=item.type.toLowerCase(Locale.ROOT);
        return REPLAY_TYPES.contains(type)
            ||(!NON_REPLAY_TYPES.contains(type)&&replayHeading(sectionTitle));
    }
    private JSONObject rail(Provider provider,String id,String params,String service)throws Exception{
        JSONObject data=provider.rail(id,params,service);if("Hero".equalsIgnoreCase(Provider.string(data,"Type")))return null;
        JSONArray entries=new JSONArray();Set<String> seen=new HashSet<>();
        for(TvItem item:provider.tiles(data))if(!item.name.trim().isEmpty()&&(!item.asset.isEmpty()||!item.nav.isEmpty())){JSONObject tile=json(item);if(seen.add(tile.getString("id")))entries.put(tile);}
        if(entries.length()==0)return null;
        String title=Provider.string(data,"Title");
        if(id.equals("Episodes")||id.equals("Seasons"))title=id;
        // Internal rail IDs are often numeric; never show them as collection names.
        if(title.isEmpty()||title.matches("[0-9a-fA-F-]{8,}"))title="Browse titles";
        return Provider.obj("title",title,"items",entries);
    }
    void close(){workers.shutdownNow();}
}
