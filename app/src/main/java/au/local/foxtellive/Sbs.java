package au.local.foxtellive;

import android.util.Base64;
import org.json.*;
import java.io.IOException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.*;

/** SBS-issued device approval and transient playback addresses. No password collection. */
final class Sbs {
    static final String UA="Fauxtel/2.1.7 Android TV";
    // Public client identifier from slyguy.sbs.ondemand 0.0.14 (not an account secret).
    private static final String API_KEY="ce3f270a-31fb-486e-855e-4f608a62640e";
    private final TokenStore store;
    private String access="",refresh="";
    private long expiry;
    private final Map<String,String> mediaIds=new HashMap<>();
    Sbs(TokenStore store){this.store=store;try{JSONObject saved=new JSONObject(store.load("SBS"));read(saved);}catch(Exception ignored){}}
    static boolean channel(TvItem item){return item.freeview()&&item.asset.startsWith("mjh-sbs-");}
    synchronized boolean signedIn(){return !access.isEmpty();}
    synchronized void logout(){access="";refresh="";expiry=0;mediaIds.clear();store.clear("SBS");}
    static final class Link {
        final String deviceCode,userCode,verifyUri,qrUri;final int interval,expires;
        Link(JSONObject data)throws Exception{
            deviceCode=data.getString("deviceCode");userCode=data.getString("userCode");String verify=data.getString("verifyURI");if(!verify.contains("://"))verify="https://"+verify;verifyUri=https(verify);qrUri=https(data.optString("qrCodeURI"));
            interval=Math.max(5,Math.min(30,data.optInt("interval",5)));expires=Math.max(30,Math.min(900,data.optInt("expiresIn",600)));
            if(deviceCode.isEmpty()||userCode.isEmpty()||verifyUri.isEmpty())throw new IOException("SBS activation is unavailable. Try again.");
        }
    }
    private JSONObject request(String url,JSONObject body,boolean authenticated)throws Exception{
        Map<String,String> headers=new HashMap<>();headers.put("User-Agent",UA);headers.put("x-api-key",API_KEY);headers.put("accept-language","en");headers.put("Content-Type","application/json");
        if(authenticated)headers.put("Authorization","Bearer "+access);
        byte[] data=Provider.bytes(url,body==null?"GET":"POST",headers,body==null?null:body.toString().getBytes(StandardCharsets.UTF_8));
        if(data.length>8*1024*1024)throw new IOException("SBS returned an oversized response.");return new JSONObject(new String(data,StandardCharsets.UTF_8));
    }
    Link link()throws Exception{return new Link(request("https://auth.sbs.com.au/device/link",Provider.obj("deviceName","Fauxtel Android TV"),false));}
    JSONObject poll(Link link)throws Exception{
        java.net.HttpURLConnection connection=(java.net.HttpURLConnection)new java.net.URL("https://auth.sbs.com.au/device/poll").openConnection();connection.setInstanceFollowRedirects(false);connection.setConnectTimeout(15000);connection.setReadTimeout(20000);connection.setRequestMethod("POST");connection.setRequestProperty("User-Agent",UA);connection.setRequestProperty("x-api-key",API_KEY);connection.setRequestProperty("Content-Type","application/json");connection.setDoOutput(true);
        try{
            try(java.io.OutputStream output=connection.getOutputStream()){output.write(Provider.obj("deviceCode",link.deviceCode,"refreshTokenInBody",true).toString().getBytes(StandardCharsets.UTF_8));}
            int status=connection.getResponseCode();byte[] bytes;
            try(java.io.InputStream input=status>=400?connection.getErrorStream():connection.getInputStream();java.io.ByteArrayOutputStream output=new java.io.ByteArrayOutputStream()){
                if(input!=null){byte[] buffer=new byte[8192];int size;while((size=input.read(buffer))!=-1){if(output.size()+size>65536)throw new IOException("Invalid SBS activation response.");output.write(buffer,0,size);}}bytes=output.toByteArray();
            }
            JSONObject result=new JSONObject(new String(bytes,StandardCharsets.UTF_8));
            // SBS uses HTTP 400 for the normal OAuth pending state. Other errors stop polling.
            if(status==400&&result.optString("detail").equals("authorization_pending"))return new JSONObject();
            if(status<200||status>=300)throw new Provider.RequestFailure(status,"");return result;
        }finally{connection.disconnect();}
    }
    private void read(JSONObject data)throws Exception{
        String token=data.getString("accessToken");String[] parts=token.split("\\.");if(parts.length!=3)throw new IOException("SBS returned an invalid session.");
        JSONObject claims=new JSONObject(new String(Base64.decode(parts[1],Base64.URL_SAFE|Base64.NO_WRAP|Base64.NO_PADDING),StandardCharsets.UTF_8));long until=claims.getLong("exp");
        if(token.isEmpty()||until<=0)throw new IOException("SBS returned an invalid session.");access=token;expiry=until;refresh=data.optString("refreshToken",refresh);
    }
    synchronized void accept(JSONObject data)throws Exception{
        // Validate before replacing the current account; encrypted persistence uses our own Keystore.
        String oldAccess=access,oldRefresh=refresh;long oldExpiry=expiry;
        try{read(data);store.save("SBS",Provider.obj("accessToken",access,"refreshToken",refresh).toString());}
        catch(Exception error){access=oldAccess;refresh=oldRefresh;expiry=oldExpiry;throw error;}
    }
    private void refreshSession()throws Exception{
        if(access.isEmpty())throw new IOException("Connect SBS On Demand in Settings first.");if(expiry>System.currentTimeMillis()/1000+60)return;
        if(refresh.isEmpty())throw new IOException("SBS session expired. Connect SBS On Demand in Settings again.");
        accept(request("https://auth.sbs.com.au/refresh",Provider.obj("deviceName","Fauxtel Android TV","refreshToken",refresh,"refreshTokenInBody",true),false));
    }
    synchronized String stream(TvItem item)throws Exception{
        refreshSession();String code=item.asset.substring("mjh-sbs-".length()).toLowerCase(Locale.ROOT);
        if(!mediaIds.containsKey(code)){
            JSONObject guide=request("https://tv-epg.pr.sbsod.com/guides-v2?limit=0",null,true);JSONArray entries=guide.optJSONArray("items");
            if(entries!=null)for(int i=0;i<entries.length();i++){JSONObject c=entries.getJSONObject(i).optJSONObject("channel");if(c!=null&&!c.optString("ibmsChannelCode").isEmpty())mediaIds.put(c.optString("ibmsChannelCode").toLowerCase(Locale.ROOT),c.optString("mpxMediaID"));}
        }
        String media=mediaIds.get(code);if(media==null||!media.matches("[0-9]+"))throw new IOException("This SBS channel is not in the current SBS live guide.");
        JSONObject payload=Provider.obj("advertising",Provider.obj("deviceID",store.deviceId("SBS"),"deviceTargetingOptOut",true,"sbsTargetingOptOut",true,"subtitle","en","resume",false),"deviceClass","androidtv","streamOptions",Provider.obj("audio","demuxed"));
        JSONObject response=request("https://playback.pr.sbsod.com/stream/"+media,payload,true);JSONArray providers=response.optJSONArray("streamProviders");
        if(providers==null)throw new IOException("SBS did not return a playable stream.");
        for(String type:Arrays.asList("GoogleDAI","HLS"))for(int i=0;i<providers.length();i++){
            JSONObject provider=providers.getJSONObject(i);if(!type.equals(provider.optString("type")))continue;String url="";
            if(type.equals("GoogleDAI")){
                String asset=provider.optString("assetKey");if(!asset.matches("[A-Za-z0-9_-]{1,256}"))continue;
                byte[] data=Provider.bytes("https://dai.google.com/ssai/event/"+asset+"/streams","POST",Collections.singletonMap("User-Agent",UA),new byte[0]);url=new JSONObject(new String(data,StandardCharsets.UTF_8)).optString("stream_manifest");
            }else url=provider.optString("url");
            url=https(url);if(!url.isEmpty())return url;
        }
        throw new IOException("SBS did not return a supported live stream.");
    }
    private static String https(String address){try{URI uri=URI.create(address);return "https".equalsIgnoreCase(uri.getScheme())&&uri.getHost()!=null&&uri.getUserInfo()==null?address:"";}catch(Exception error){return "";}}
}
