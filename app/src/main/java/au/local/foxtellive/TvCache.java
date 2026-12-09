package au.local.foxtellive;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.os.Handler;
import android.util.AtomicFile;
import android.util.LruCache;
import android.view.View;
import android.widget.ImageView;
import org.json.*;
import java.io.*;
import java.net.*;
import java.lang.ref.WeakReference;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.*;
import java.util.concurrent.ExecutorService;

/** Public guide/artwork cache only. Never stores provider credentials or licences. */
final class TvCache {
    private final Context context;
    private final ExecutorService workers;
    private final Handler ui;
    private boolean closed;
    private final Set<String> bundled=new HashSet<>();
    private final Map<String,List<WeakReference<ImageView>>> pending=new HashMap<>();
    private final Map<String,Long> failed=new HashMap<>();
    private final LruCache<String,Bitmap> bitmaps=new LruCache<String,Bitmap>(8*1024*1024){protected int sizeOf(String key,Bitmap b){return b.getByteCount();}};
    TvCache(Context context,ExecutorService workers,Handler ui){
        this.context=context.getApplicationContext();this.workers=workers;this.ui=ui;
        try{Collections.addAll(bundled,this.context.getAssets().list("logos"));}catch(Exception ignored){}
    }
    static String slug(JSONObject c){
        String name=c.optString("name").toLowerCase(Locale.ROOT);
        if(name.equals("abc kids/family")){
            java.time.ZonedDateTime now=java.time.ZonedDateTime.now(java.time.ZoneId.of("Australia/Melbourne"));int m=now.getHour()*60+now.getMinute();return m>=240&&m<1170?"abc_kids":"abc_family";
        }
        return name.replace("+"," plus ").replaceAll("[^a-z0-9]+","_").replaceAll("^_|_$","");
    }
    String asset(JSONObject c){String file=slug(c)+".png";return bundled.contains(file)?"/logos/"+file:"";}
    private static String hash(String value){try{byte[] digest=MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8));StringBuilder out=new StringBuilder();for(byte b:digest)out.append(String.format(Locale.ROOT,"%02x",b&255));return out.toString();}catch(Exception error){throw new IllegalStateException(error);}}
    private File catalogueFile(String base){return new File(context.getFilesDir(),"guide-"+hash(base)+".json");}
    JSONArray catalogue(String base){
        File file=catalogueFile(base);if(!file.isFile()||System.currentTimeMillis()-file.lastModified()>86400000L)return null;
        try(InputStream input=new AtomicFile(file).openRead()){JSONObject data=new JSONObject(new String(read(input,12000000),StandardCharsets.UTF_8));return base.equals(data.optString("gateway"))?data.getJSONArray("channels"):null;}catch(Exception ignored){return null;}
    }
    void saveCatalogue(String base,JSONArray data){try{JSONObject envelope=new JSONObject();envelope.put("gateway",base);envelope.put("channels",data);write(catalogueFile(base),envelope.toString().getBytes(StandardCharsets.UTF_8));}catch(Exception ignored){}}
    private static byte[] read(InputStream input,int limit)throws IOException{ByteArrayOutputStream output=new ByteArrayOutputStream();byte[] buffer=new byte[8192];int n;while((n=input.read(buffer))!=-1){output.write(buffer,0,n);if(output.size()>limit)throw new IOException("Cache item too large");}return output.toByteArray();}
    private static void write(File file,byte[] bytes)throws IOException{
        AtomicFile atomic=new AtomicFile(file);FileOutputStream stream=null;
        try{stream=atomic.startWrite();stream.write(bytes);atomic.finishWrite(stream);}catch(IOException error){if(stream!=null)atomic.failWrite(stream);throw error;}
    }
    private static Bitmap decode(byte[] bytes){BitmapFactory.Options options=new BitmapFactory.Options();options.inJustDecodeBounds=true;BitmapFactory.decodeByteArray(bytes,0,bytes.length,options);if(options.outWidth<=0||options.outHeight<=0||options.outWidth>4096||options.outHeight>4096)return null;options.inJustDecodeBounds=false;options.inSampleSize=Math.max(1,Math.max(options.outWidth,options.outHeight)/256);return BitmapFactory.decodeByteArray(bytes,0,bytes.length,options);}
    void bind(ImageView view,JSONObject channel,String base){
        if(closed)return;String local=asset(channel),address=channel.optString("logo");
        String key=local.isEmpty()?base+"|"+address:local;
        boolean same=key.equals(view.getTag());view.setTag(key);
        Bitmap hit=bitmaps.get(key);if(hit!=null){view.setImageBitmap(hit);view.setVisibility(View.VISIBLE);return;}
        if(!same){view.setImageDrawable(null);view.setVisibility(View.INVISIBLE);}
        if(failed.containsKey(key)&&System.currentTimeMillis()-failed.get(key)<60000)return;
        List<WeakReference<ImageView>> waiters=pending.get(key);
        if(waiters!=null){waiters.add(new WeakReference<>(view));return;}
        waiters=new ArrayList<>();waiters.add(new WeakReference<>(view));pending.put(key,waiters);
        workers.execute(()->{
            Bitmap bitmap=null;
            try{
                if(!local.isEmpty())try(InputStream input=context.getAssets().open(local.substring(1))){bitmap=decode(read(input,2000000));}
                else if(!address.isEmpty()){
                    File file=new File(context.getCacheDir(),"art-"+hash(key));
                    if(file.isFile()&&System.currentTimeMillis()-file.lastModified()<604800000L)try(InputStream input=new FileInputStream(file)){bitmap=decode(read(input,2000000));}
                    if(bitmap==null){
                        URL url=new URL(new URL(base+"/"),address);if(!url.getProtocol().equals("http")&&!url.getProtocol().equals("https"))throw new IOException("Invalid image scheme");
                        HttpURLConnection c=(HttpURLConnection)url.openConnection();c.setConnectTimeout(5000);c.setReadTimeout(5000);
                        try{if(c.getResponseCode()==200)try(InputStream input=c.getInputStream()){byte[] bytes=read(input,2000000);bitmap=decode(bytes);if(bitmap!=null)write(file,bytes);}}finally{c.disconnect();}
                    }
                }
            }catch(Exception ignored){}
            Bitmap ready=bitmap;ui.post(()->{
                List<WeakReference<ImageView>> targets=pending.remove(key);if(closed)return;
                if(ready!=null)bitmaps.put(key,ready);else failed.put(key,System.currentTimeMillis());
                if(targets!=null)for(WeakReference<ImageView> target:targets){ImageView image=target.get();if(image!=null&&key.equals(image.getTag())){image.setImageBitmap(ready);image.setVisibility(ready==null?View.INVISIBLE:View.VISIBLE);}}
            });
        });
    }
    private List<File> diskEntries(){
        List<File> entries=new ArrayList<>();
        File[] artwork=context.getCacheDir().listFiles((dir,name)->name.matches("art-[0-9a-f]{64}(?:\\.bak|\\.new)?"));
        File[] guide=context.getFilesDir().listFiles((dir,name)->name.matches("guide-[0-9a-f]{64}\\.json(?:\\.bak|\\.new)?"));
        if(artwork!=null)Collections.addAll(entries,artwork);
        if(guide!=null)Collections.addAll(entries,guide);
        return entries;
    }
    long diskSize(){
        long bytes=0;
        for(File file:diskEntries())bytes+=file.length();
        return bytes;
    }
    boolean clearDisk(){
        boolean cleared=true;
        for(File file:diskEntries())if(!file.delete()&&file.exists())cleared=false;
        return cleared;
    }
    void clearMemory(){failed.clear();bitmaps.evictAll();}
    void close(){closed=true;pending.clear();bitmaps.evictAll();}
}
