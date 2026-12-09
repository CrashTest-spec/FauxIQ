package au.local.foxtellive;

import android.content.Context;
import org.json.*;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.*;

/** Direct, on-device guide/authentication. No desktop or embedded HTTP server. */
final class StandaloneTv {
    final Provider binge,kayo;final Sbs sbs;final StremioClient stremio;
    private final ExecutorService catalogue=Executors.newFixedThreadPool(3);
    StandaloneTv(Context context){TokenStore store=new TokenStore(context);binge=new Provider("BINGE",store);kayo=new Provider("KAYO",store);sbs=new Sbs(store);stremio=new StremioClient(store,context.getSharedPreferences("gateway",Context.MODE_PRIVATE));}
    boolean signedIn(){return binge.signedIn()||kayo.signedIn();}
    Provider provider(String key){return "binge".equals(key)?binge:"kayo".equals(key)?kayo:null;}
    String accounts(){return "Binge: "+(binge.signedIn()?"connected":"not signed in")+"\nKayo: "+(kayo.signedIn()?"connected":"not signed in");}
    String login(String email,String password){StringBuilder result=new StringBuilder();for(Provider p:Arrays.asList(binge,kayo)){try{p.login(email,password);result.append(p.brand).append(": connected\n");}catch(Exception error){result.append(p.brand).append(": ").append(error.getMessage()==null?"Sign-in failed":error.getMessage()).append('\n');}}return result.toString().trim();}
    void logout(){binge.logout();kayo.logout();}
    static final class Guide {final JSONArray channels;final String warning;Guide(JSONArray channels,String warning){this.channels=channels;this.warning=warning;}}
    Guide channels(String region)throws Exception{
        List<Future<List<TvItem>>> tasks=new ArrayList<>();
        tasks.add(catalogue.submit(()->new Freeview().load(region)));
        if(binge.signedIn())tasks.add(catalogue.submit(()->binge.channels()));
        if(kayo.signedIn())tasks.add(catalogue.submit(()->kayo.channels()));
        JSONArray result=new JSONArray();int failures=0;
        for(Future<List<TvItem>> task:tasks)try{for(TvItem item:task.get())result.put(json(item));}catch(Exception ignored){failures++;}
        if(result.length()==0)throw new java.io.IOException("No channels loaded. Check your internet connection and account access.");
        return new Guide(result,failures>0?"Some services could not refresh. Check Accounts and refresh the guide.":"");
    }
    private static JSONObject json(TvItem item)throws Exception{
        String key=item.freeview()?"freeview":item.provider.brand.toLowerCase(Locale.ROOT);
        JSONObject out=new JSONObject();out.put("name",item.name);out.put("provider",key);out.put("asset",item.asset);out.put("number",item.number>0?item.number:JSONObject.NULL);
        out.put("logo",item.freeview()?Freeview.logo(item):item.image);out.put("stream","/native/"+key+"/"+item.asset);
        // Only public Freeview addresses/headers are cached; paid stream URLs and licences are never cached.
        if(item.freeview()){out.put("source",item.stream);out.put("alternate_source",item.alternateStream);out.put("headers",new JSONObject(item.headers));}
        JSONArray schedule=new JSONArray();Set<String> seen=new HashSet<>();
        for(Programme p:item.programmes)if(p.end>p.start&&seen.add(p.start+"|"+p.end+"|"+p.title))schedule.put(Provider.obj("start",Instant.ofEpochMilli(p.start).toString(),"end",Instant.ofEpochMilli(p.end).toString(),"title",p.title,"description",p.description));
        out.put("schedule",schedule);return out;
    }
    TvItem tile(JSONObject channel){
        TvItem item=new TvItem();item.name=channel.optString("name");item.asset=channel.optString("asset");item.provider=provider(channel.optString("provider"));item.number=channel.optInt("number");item.live=true;
        item.stream=channel.optString("source");item.alternateStream=channel.optString("alternate_source");
        JSONObject headers=channel.optJSONObject("headers");if(headers!=null){Iterator<String> keys=headers.keys();while(keys.hasNext()){String key=keys.next();item.headers.put(key,headers.optString(key));}}
        return item;
    }
    void close(){catalogue.shutdownNow();stremio.close();}
}
