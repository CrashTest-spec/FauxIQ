package au.local.foxtellive;

import java.net.URI;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/** Projects the TV's catalogue into metadata and short-lived browser selection handles. */
final class CompanionCatalogue {
    static final Set<String> SECTIONS=Collections.unmodifiableSet(new HashSet<>(Arrays.asList("movies","shows","library","continue","search",
        "sports-replays","sports-shows")));
    private static final Set<String> ARTWORK_HOSTS=Collections.unmodifiableSet(new HashSet<>(Arrays.asList(
        "image.tmdb.org","media.themoviedb.org","images.metahub.space","live.metahub.space",
        "m.media-amazon.com","artworks.thetvdb.com","i.mjh.nz","i.imgur.com",
        "www.foxtel.com.au","static.foxtel.com.au","image.discovery.indazn.com")));
    private static final int MAX_HANDLES=4096;
    private final Map<String,Selection> selections=new LinkedHashMap<>();
    private record Selection(String section,String id,boolean playable,boolean hasResume,int session,String sportsAccount) {}

    synchronized String resolve(String section,String handle,boolean play,boolean remove,int session,String sportsAccount){
        Selection selected=selections.get(handle);
        if(selected==null||section!=null&&!section.equals(selected.section)
            ||selected.session!=session||!selected.sportsAccount.equals(sportsAccount)
            ||play&&!selected.playable||remove&&!selected.hasResume)return "";
        return selected.id;
    }

    private synchronized String add(String section,JSONObject item,int session,String sportsAccount){
        String id=item.optString("id");
        if(id.isEmpty()||id.length()>200)return "";
        String handle=UUID.randomUUID().toString();
        selections.put(handle,new Selection(section,id,item.optBoolean("playable"),item.optLong("position")>0,
            session,sportsAccount));
        Iterator<String> first=selections.keySet().iterator();
        while(selections.size()>MAX_HANDLES){
            first.next();
            first.remove();
        }
        return handle;
    }

    JSONObject page(JSONObject source,String section,int session,String sportsAccount)throws JSONException{
        JSONObject result=Provider.obj("title",text(source.optString("title"),200),
            "description",text(source.optString("description"),1500),"kind",text(source.optString("kind"),40),
            "episode",text(source.optString("episode"),200),"image",artwork(source.optString("image")),
            "warning",text(source.optString("warning"),200));
        addSeasonProgress(result,source);
        JSONArray shelves=new JSONArray();
        JSONArray rows=source.optJSONArray("shelves");
        if(rows!=null)for(int i=0;i<rows.length()&&shelves.length()<24;i++){
            JSONObject row=rows.optJSONObject(i);
            if(row==null)continue;
            JSONArray items=row.optJSONArray("items");
            if(items==null)continue;
            JSONArray cards=new JSONArray();
            for(int j=0;j<items.length()&&cards.length()<100;j++){
                JSONObject item=items.optJSONObject(j);
                if(item==null)continue;
                String handle=add(section,item,session,sportsAccount);
                if(handle.isEmpty())continue;
                String art=artwork(item.optString("image"));
                if(art.isEmpty())art=artwork(item.optString("fallbackImage"));
                String kind=item.optString("kind");
                String watchState=item.optString("watchState");
                JSONObject card=Provider.obj("id",handle,"title",text(item.optString("title"),200),
                    "description",text(item.optString("description"),600),"image",art,
                    "playable",item.optBoolean("playable"),"subtitle",text(item.optString("subtitle"),160),
                    "kind",kind.equals("season")||kind.equals("episode")?kind:"",
                    "watchState",watchState.equals("watched")||watchState.equals("finished")?watchState:"",
                    "position",Math.max(0,item.optLong("position")),"duration",Math.max(0,item.optLong("duration")));
                addSeasonProgress(card,item);
                cards.put(card);
            }
            if(cards.length()>0)shelves.put(Provider.obj("title",text(row.optString("title"),120),"items",cards));
        }
        return result.put("shelves",shelves);
    }

    private static void addSeasonProgress(JSONObject result,JSONObject source)throws JSONException{
        int total=source.optInt("episodeCount");
        if(!"season".equals(source.optString("kind"))||total<=0)return;
        int watched=Math.max(0,Math.min(total,source.optInt("watchedCount")));
        result.put("watchedCount",watched).put("episodeCount",total)
            .put("watchState",watched==total?"watched":"");
    }

    static String text(String text,int limit){
        if(text.length()>limit)text=text.substring(0,limit);
        return text.replaceAll("(?i)(https?://|magnet:)\\S+","").trim();
    }

    static String artwork(String address){
        if(address.isEmpty()||address.length()>1024)return "";
        try{
            URI url=new URI(address);
            String host=url.getHost();
            if(!"https".equalsIgnoreCase(url.getScheme())||host==null||url.getRawUserInfo()!=null
                ||url.getPort()!=-1||!ARTWORK_HOSTS.contains(host.toLowerCase(Locale.ROOT)))return "";
            String path=url.getRawPath();
            if(path==null||path.isEmpty()||!path.matches("/[A-Za-z0-9._/~-]+"))return "";
            String origin="https://"+host.toLowerCase(Locale.ROOT)+path;
            String query=url.getRawQuery();
            if(host.equalsIgnoreCase("image.discovery.indazn.com")&&path.startsWith("/jp/v3/")
                &&query!=null&&query.matches("brand=(?:binge|kayo)"))return origin+"?"+query;
            return origin;
        }catch(java.net.URISyntaxException invalid){return "";}
    }

    static String channelArtwork(String address) {
        if (address == null) return "";
        String existing = artwork(address);
        if (!existing.isEmpty() || address.isEmpty() || address.length() > 1024) return existing;
        try {
            URI url = new URI(address);
            String host = url.getHost();
            String path = url.getRawPath();
            if (!"https".equalsIgnoreCase(url.getScheme()) || host == null || path == null
                    || url.getRawUserInfo() != null || url.getPort() != -1) return "";
            host = host.toLowerCase(Locale.ROOT);
            boolean valid = switch (host) {
                case "imageresizer.static9.net.au" -> path.matches(
                    "(?i)/[a-z0-9_=-]+/[0-9]+x[0-9]+/https%3a%2f%2fvms-tv-images-prod\\.s3-ap-southeast-2\\.amazonaws\\.com"
                        + "(?:%2f[a-z0-9_-]+)*%2f[a-z0-9._-]+\\.(?:png|webp|jpe?g)");
                case "10play.com.au", "10.com.au" -> path.matches(
                    "/ip/s3/(?:[0-9]+/){3}[A-Za-z0-9_-]+\\.(?:png|webp|jpe?g)");
                case "image.pr.sbsod.com" -> path.matches(
                    "/[a-fA-F0-9]{8}(?:-[a-fA-F0-9]{4}){3}-[a-fA-F0-9]{12}");
                case "cdn.iview.abc.net.au" -> path.matches(
                    "/thumbs/[0-9]+/[A-Za-z0-9._-]+\\.(?:png|webp|jpe?g)");
                default -> false;
            };
            if (!valid) return "";
            String logo = "https://" + host + path;
            return host.equals("10.com.au") && "image-profile=logo".equals(url.getRawQuery())
                ? logo + "?image-profile=logo" : logo;
        } catch (java.net.URISyntaxException invalid) {
            return "";
        }
    }
}
