package au.local.foxtellive;

import android.net.Uri;
import android.util.Base64;
import org.json.*;
import java.net.*;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.function.Function;

final class Provider {
    static final class RequestFailure extends IOException {
        final int status;
        RequestFailure(int status,String detail){super("HTTP "+status+(detail.isEmpty()?"":": "+detail));this.status=status;}
        boolean needsSessionRefresh(){return status==401 || (status==403 && getMessage().toLowerCase(Locale.ROOT).contains("device is not registered"));}
    }
    static final String UA = "Dalvik/2.1.0 (Linux; U; Android 12; SHIELD Android TV Build/SR1A.211012.001)";
    static final String AUTH = "https://authentication-prod.ar.indazn.com/v5/SignIn";
    static final String REFRESH = "https://ott-authz-bff-prod.ar.indazn.com/v5/RefreshAccessToken";
    static final String PLAYBACK = "https://api.playback.indazn.com/v5/Playback";
    static final String LOCK = "https://concurrency-v2.playback.indazn.com/v3/concurrency/lock/";
    final String brand;
    final TokenStore store;
    private record Session(String token, String user, String entitlements, long expiry) {}
    private static final Session SIGNED_OUT = new Session("", "", "", 0);
    private volatile Session session = SIGNED_OUT;
    volatile String user = "";

    Provider(String brand, TokenStore store) {
        this.brand = brand;
        this.store = store;
        String saved = store.load(brand);
        if (!saved.isEmpty()) {
            try {
                useSession(readSession(saved, claims(saved), SIGNED_OUT));
            } catch (IOException ignored) {
                // An unreadable credential remains on disk until a successful sign-in replaces it.
            }
        }
    }
    boolean signedIn() { return !session.token.isEmpty(); }
    static String string(JSONObject object,String key){return object==null||object.isNull(key)?"":object.optString(key,"");}
    static JSONObject obj(Object... pairs) throws JSONException { JSONObject out = new JSONObject(); for (int i=0; i<pairs.length; i+=2) out.put((String)pairs[i], pairs[i+1]); return out; }
    static String url(String base, Object... pairs) { Uri.Builder builder = Uri.parse(base).buildUpon(); for (int i=0;i<pairs.length;i+=2) builder.appendQueryParameter((String)pairs[i], String.valueOf(pairs[i+1])); return builder.build().toString(); }
    static byte[] bytes(String address, String method, Map<String,String> headers, byte[] body) throws Exception {
        return bytes(address,method,headers,body,15000,25000);
    }
    private static byte[] bytes(String address,String method,Map<String,String> headers,byte[] body,
            int connectTimeout,int readTimeout) throws Exception {
        HttpURLConnection connection = (HttpURLConnection)new URL(address).openConnection();
        connection.setConnectTimeout(connectTimeout); connection.setReadTimeout(readTimeout); connection.setRequestMethod(method);
        connection.setRequestProperty("User-Agent", UA);
        for (Map.Entry<String,String> header : headers.entrySet()) connection.setRequestProperty(header.getKey(), header.getValue());
        try {
            if (body != null) { connection.setDoOutput(true); try(OutputStream output=connection.getOutputStream()){output.write(body);} }
            int code = connection.getResponseCode();
            InputStream input = code < 400 ? connection.getInputStream() : connection.getErrorStream();
            byte[] data; try (InputStream in=input; ByteArrayOutputStream out=new ByteArrayOutputStream()) { if(in!=null){ byte[] buffer=new byte[16384]; int n; while((n=in.read(buffer))!=-1) out.write(buffer,0,n); } data=out.toByteArray(); }
            if (code >= 400) {
                String detail="";
                try { JSONObject error=new JSONObject(new String(data,StandardCharsets.UTF_8)); JSONObject od=error.optJSONObject("odata.error"); if(od!=null) detail=od.optJSONObject("message").optString("value"); else detail=error.optString("Message",error.optString("Result")); } catch(Exception ignored){}
                throw new RequestFailure(code,detail);
            }
            return data;
        } finally { connection.disconnect(); }
    }
    JSONObject call(String address, String method, JSONObject body, boolean authenticated) throws Exception {
        return call(address, method, body, authenticated ? session : SIGNED_OUT);
    }
    private JSONObject call(String address, String method, JSONObject body, Session credentials) throws Exception {
        Map<String,String> headers = new HashMap<>(); headers.put("X-BRAND",brand); headers.put("Content-Type","application/json");
        if(address.startsWith(AUTH))headers.put("brand",brand);
        if(address.startsWith(PLAYBACK)){headers.put("x-dazn-device",store.deviceId(brand));headers.put("x-correlation-id",UUID.randomUUID().toString());}
        if (!credentials.token.isEmpty()) {
            headers.put("Authorization","Bearer " + credentials.token);
            headers.put("X-DAZNID",credentials.user);
        }
        byte[] request=body==null?null:body.toString().getBytes(StandardCharsets.UTF_8);
        // Completing or releasing the previous stream lease should not monopolize channel changes.
        byte[] result=address.startsWith(LOCK)?bytes(address,method,headers,request,4000,5000)
            :bytes(address,method,headers,request);
        if(result.length==0) return new JSONObject();
        JSONObject data=new JSONObject(new String(result,StandardCharsets.UTF_8));
        if(data.has("odata.error")) throw new IOException(data.getJSONObject("odata.error").getJSONObject("message").optString("value","Provider request failed"));
        return data;
    }
    private static JSONObject claims(String token) throws IOException {
        String[] parts = token.split("\\.", 3);
        if (parts.length < 2) throw new IOException("Invalid account session");
        try {
            return new JSONObject(new String(Base64.decode(parts[1], Base64.URL_SAFE | Base64.NO_WRAP), StandardCharsets.UTF_8));
        } catch (IllegalArgumentException | JSONException error) {
            throw new IOException("Invalid account session", error);
        }
    }
    private static Session readSession(String token, JSONObject payload, Session previous) {
        long expirySeconds = payload.optLong("exp");
        long expiry = expirySeconds > 0 && expirySeconds <= Long.MAX_VALUE / 1000 ? expirySeconds * 1000 : 0;
        String account = string(payload, "user");
        JSONObject entitlements = payload.optJSONObject("entitlements");
        JSONArray sets = entitlements == null ? null : entitlements.optJSONArray("entitlementSets");
        List<String> ids = new ArrayList<>();
        if (sets != null) for (int i = 0; i < sets.length(); i++) {
            String id = string(sets.optJSONObject(i), "id");
            if (!id.isEmpty()) ids.add(id);
        }
        return new Session(token, account.isEmpty() ? previous.user : account,
            sets == null ? previous.entitlements : String.join(",", ids), expiry);
    }
    private void useSession(Session next) {
        user = next.user;
        session = next;
    }
    private void save(JSONObject data, Session previous) throws Exception {
        String next = string(data.optJSONObject("AuthToken"), "Token");
        if (next.isEmpty()) throw new IOException("Sign-in failed: " + data.optString("Result", "No account token returned"));
        JSONObject payload = claims(next);
        String status = string(payload.optJSONObject("productStatus"), brand);
        boolean active = status.startsWith("Active") || status.startsWith("Partial") || status.startsWith("FreeTrial");
        if (!active && !(previous != SIGNED_OUT && status.isEmpty())) {
            throw new IOException(brand + " subscription is not active (" + status + ")");
        }
        Session replacement = readSession(next, payload, previous);
        store.save(brand, next);
        useSession(replacement);
    }
    synchronized void login(String email,String password) throws Exception {
        save(call(AUTH,"POST",obj("Email",email,"Password",password,"Platform","web","DeviceId",store.deviceId(brand),"Brand",brand),false), SIGNED_OUT);
    }
    synchronized void refresh() throws Exception {
        refresh(false);
    }
    synchronized void refresh(boolean force) throws Exception {
        Session current = session;
        if (current == SIGNED_OUT) throw new IOException("Sign in to " + brand + " under Accounts first.");
        if (force || (current.expiry > 0 && current.expiry < System.currentTimeMillis()+300000)) {
            save(call(REFRESH,"POST",obj("DeviceId",store.deviceId(brand)),current), current);
        }
    }
    synchronized void logout() {
        store.clear(brand);
        useSession(SIGNED_OUT);
    }
    JSONObject metadata(String address) throws Exception {
        return metadata(ignored -> address);
    }
    private JSONObject metadata(Function<Session,String> address) throws Exception {
        Session used = refreshForMetadata(null);
        try {
            return call(address.apply(used), "GET", null, used);
        } catch (RequestFailure failure) {
            if (failure.status != 401) throw failure;
            Session renewed = refreshForMetadata(used);
            return call(address.apply(renewed), "GET", null, renewed);
        }
    }
    private synchronized Session refreshForMetadata(Session rejected) throws Exception {
        // Other metadata requests may already have renewed the same session.
        refresh(rejected != null && session == rejected);
        return session;
    }
    JSONObject rail(String id,String params,String service) throws Exception {
        return rail(id,params,service,"v10");
    }
    JSONObject sportsRail(String id,String params,String service) throws Exception {
        return rail(id,params,service,"v11");
    }
    private JSONObject rail(String id,String params,String service,String version) throws Exception {
        String base="RulesetRail".equals(service)?"https://ruleset-rail-router.discovery.indazn.com/jp/v1/Rail":"https://rail-router.discovery.indazn.com/jp/"+version+"/Rail";
        String address=url(base,"platform","web","id",id,"country","au","brand",brand.toLowerCase(Locale.ROOT),"languageCode","en");
        if(!params.isEmpty()||version.equals("v10"))address=Uri.parse(address).buildUpon().appendQueryParameter("params",params).toString();
        return metadata(address);
    }
    JSONArray rails(String group,String params) throws Exception {
        JSONObject data=metadata(account -> url("https://rails.discovery.indazn.com/jp/v9/rails","groupId",group,"params",params,"country","au","openBrowse","false","brand",brand.toLowerCase(Locale.ROOT),"userEntitlements",account.entitlements));
        return data.optJSONArray("Rails")==null?new JSONArray():data.getJSONArray("Rails");
    }
    List<TvItem> channels() throws Exception {
        List<TvItem> list=tiles(rail("Livetvschedule","","Rail"));
        if(list.isEmpty()&&brand.equals("BINGE"))list=tiles(rail("LinearChannels","","Rail"));
        return list;
    }
    List<TvItem> tiles(JSONObject rail) throws Exception {
        return tiles(rail,false);
    }
    List<TvItem> sportsTiles(JSONObject rail) throws Exception {
        return tiles(rail,true);
    }
    private List<TvItem> tiles(JSONObject rail,boolean sport) throws Exception {
        List<TvItem> out=new ArrayList<>(); JSONArray tiles=rail.optJSONArray("Tiles"); if(tiles==null)return out;
        for(int i=0;i<tiles.length();i++) {
            JSONObject tile=tiles.optJSONObject(i);if(tile==null)continue;
            TvItem item=new TvItem(); item.provider=this; item.name=string(tile,"Title"); item.type=string(tile,"Type"); item.asset=string(tile,"AssetId");
            item.description=string(tile,"Description"); item.nav=string(tile,"NavParams"); item.image=image(tile.optJSONObject("Image"),false); if(item.image.isEmpty())item.image=image(tile.optJSONObject("LogoImage"),true);
            boolean linear=tile.optBoolean("IsLinear"); item.live=linear||item.type.equalsIgnoreCase("Live"); item.number=Numbers.get(item.name);
            JSONObject article=tile.optJSONObject("Article");
            if((!sport||item.asset.isEmpty())&&!string(article,"Id").isEmpty()&&!item.type.equals("Show"))item.asset=string(article,"Id");
            if(linear){item.nav="";item.type="Live";String logo=image(tile.optJSONObject("LogoImage"),true);if(!logo.isEmpty())item.image=logo;}
            if(sport){
                item.sport=string(tile.optJSONObject("Sport"),"Title");
                item.competitionId=string(tile.optJSONObject("Competition"),"Id");
                item.linearProvider=string(tile,"LinearProvider");
                item.image=sportsImage(tile.optJSONObject("Image"));
                item.fallbackImage=sportsImage(tile.optJSONObject("BackgroundImage"));
                if(item.fallbackImage.isEmpty())item.fallbackImage=sportsImage(tile.optJSONObject("LogoImage"));
                if(item.image.isEmpty()){
                    item.image=item.fallbackImage;
                    item.fallbackImage="";
                }
                try{item.startsAt=java.time.Instant.parse(string(tile,"Start")).toEpochMilli();}catch(java.time.format.DateTimeParseException ignored){}
            }else{
                JSONObject schedule=tile.optJSONObject("LinearSchedule");
                if(schedule!=null)collectProgrammes(schedule,item.programmes);
            }
            out.add(item);
        } return out;
    }
    static void collectProgrammes(Object value,List<Programme> list) throws Exception {
        if(value instanceof JSONObject){JSONObject o=(JSONObject)value;if(o.has("Start")&&o.has("End")){Programme p=new Programme();p.start=java.time.Instant.parse(o.getString("Start")).toEpochMilli();p.end=java.time.Instant.parse(o.getString("End")).toEpochMilli();p.title=o.optString("Title");p.description=o.optString("Description");list.add(p);}else{Iterator<String> keys=o.keys();while(keys.hasNext())collectProgrammes(o.get(keys.next()),list);}}
        else if(value instanceof JSONArray){JSONArray a=(JSONArray)value;for(int i=0;i<a.length();i++)collectProgrammes(a.get(i),list);}
        list.sort(Comparator.comparingLong(p->p.start));
    }
    String image(JSONObject image,boolean logo) {
        return image(image,logo,logo?"512/512/":"480/270/");
    }
    private String sportsImage(JSONObject image){return image(image,false,"640/360/");}
    private String image(JSONObject image,boolean logo,String size) {
        if(image==null||image.optString("Id").isEmpty())return "";
        String extension="png".equalsIgnoreCase(image.optString("ImageMimeType"))?"png":"jpg";
        return "https://image.discovery.indazn.com/jp/v3/"+(logo?"linear-channel":"jp")+"/none/"+image.optString("Id")+"/fill/none/top/none/80/"+size+extension+"/image?brand="+brand.toLowerCase(Locale.ROOT);
    }
    synchronized Playback playback(String asset) throws Exception {
        refresh();
        String address=url(PLAYBACK,"AssetId",asset,"AppVersion","0.150.3","DrmType","WIDEVINE","Format","MPEG-DASH","PlayerId","@dazn/peng-html5-core/web/web","Platform","web","Model","unknown","Secure","true","Manufacturer","unknown","PlayReadyInitiator","false","LanguageCode","en");
        JSONObject data;
        try { data=call(address,"POST",new JSONObject(),true); }
        catch(RequestFailure failure){
            // A token may still be within its expiry while its provider session has
            // gone stale. Refresh using this installation's existing device ID,
            // then retry once; never rotate identity or retry a licence rejection.
            if(!failure.needsSessionRefresh())throw failure;
            android.util.Log.i("FauxtelAuth",brand+" playback session refresh after HTTP "+failure.status);
            try {
                refresh(true);
                data=call(address,"POST",new JSONObject(),true);
                android.util.Log.i("FauxtelAuth",brand+" playback accepted after session refresh");
            } catch(Exception retryFailure){
                android.util.Log.w("FauxtelAuth",brand+" playback session recovery failed ("+retryFailure.getClass().getSimpleName()+")");
                throw new IOException(brand+" playback session could not be renewed. Sign in again under Accounts. "+retryFailure.getMessage(),retryFailure);
            }
        }
        JSONArray details=data.optJSONArray("PlaybackDetails");if(details==null||details.length()==0)throw new IOException("No playable stream returned. Check subscription and device limits.");
        JSONObject detail=details.getJSONObject(0);Playback play=new Playback(); play.provider=this;play.manifest=detail.getString("ManifestUrl");play.license=detail.getString("LaUrl");
        JSONObject cdn=detail.optJSONObject("CdnToken");if(cdn!=null){play.tokenName=cdn.optString("Name");play.tokenValue=cdn.optString("Value");}
        JSONObject lock=data.optJSONObject("PlaybackLock");if(lock!=null){play.lock=lock.optString("LockId");play.interval=Math.max(30,lock.optInt("UpdateLockIntervalSeconds",60)-15);}
        return play;
    }
    void lock(Playback play,boolean release) throws Exception {
        if(play.lock.isEmpty())return;refresh();JSONObject result=call(LOCK+(release?"":"refresh/")+play.lock,release?"DELETE":"PUT",release?null:new JSONObject(),true);
        if(!release&&!result.optString("LockId").isEmpty())play.lock=result.optString("LockId");
    }
}

class Programme { long start,end; String title="",description=""; }
class TvItem {
    Provider provider; String name="",asset="",type="",description="",nav="",image="",stream="",alternateStream="",alternateImage=""; int number; boolean live;
    String fallbackImage="";long startsAt;
    String sport="",competitionId="",linearProvider="";
    boolean stremio=false;String stremioType="",stremioRoot="",rootTitle="";
    Map<String,String> headers=new HashMap<>(); List<Programme> programmes=new ArrayList<>();
    boolean freeview(){return provider==null&&!stremio;}
}
class Playback { Provider provider; String manifest="",license="",tokenName="",tokenValue="",lock="";int interval=60; }
