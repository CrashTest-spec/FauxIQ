package au.local.foxtellive;

import org.json.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.*;
import java.util.function.Predicate;
import java.util.regex.*;

/** Add-on protocol and presentation rules shared by catalogue, metadata and stream discovery. */
final class StremioModel {
    private static final Pattern YOUTUBE_ID=Pattern.compile("[A-Za-z0-9_-]{11}");
    private static final List<String> STREAM_REQUEST_HEADERS=Arrays.asList("user-agent","referer","origin");

    static boolean validTrailerId(String id){return YOUTUBE_ID.matcher(id).matches();}

    static String trailerId(JSONObject meta){
        for(String field:Arrays.asList("trailers","trailerStreams")){
            JSONArray trailers=meta.optJSONArray(field);
            if(trailers==null)continue;
            for(int i=0;i<trailers.length();i++){
                JSONObject trailer=trailers.optJSONObject(i);
                if(trailer==null||"clip".equalsIgnoreCase(trailer.optString("type")))continue;
                String id=trailer.optString("ytId");
                if(validTrailerId(id))return id;
                if("trailer".equalsIgnoreCase(trailer.optString("type"))){
                    id=trailer.optString("source");
                    if(validTrailerId(id))return id;
                }
            }
        }
        return "";
    }

    static Map<String,String> directStreamHeaders(JSONObject stream){
        if(!https(stream.optString("url")))return null;
        JSONObject hints=stream.optJSONObject("behaviorHints");
        JSONObject proxy=hints==null?null:hints.optJSONObject("proxyHeaders");
        JSONObject headers=proxy==null?null:proxy.optJSONObject("request");
        Map<String,String> selected=new HashMap<>();
        if(headers!=null)for(Iterator<String> keys=headers.keys();keys.hasNext();){
            String name=keys.next(),value=headers.optString(name);
            if(!STREAM_REQUEST_HEADERS.contains(name.toLowerCase(Locale.ROOT))
                    ||value.contains("\r")||value.contains("\n"))return null;
            selected.put(name,value);
        }
        return selected;
    }

    static boolean hasPlayableSource(JSONArray streams){
        for(int i=0;i<streams.length();i++){
            JSONObject stream=streams.optJSONObject(i);
            if(stream!=null&&directStreamHeaders(stream)!=null)return true;
        }
        return false;
    }

    private static final class IndexedReply<T>{
        final int index;
        final T value;
        IndexedReply(int index,T value){this.index=index;this.value=value;}
    }

    static final class Replies<T>{
        final List<T> values;
        final int incomplete;
        Replies(List<T> values,int incomplete){this.values=values;this.incomplete=incomplete;}
    }

    /** Waits in completion order, then returns usable responses in configured add-on order. */
    static <T> Replies<T> collectReplies(ExecutorService executor,List<Callable<T>> jobs,
            long deadline,long graceMillis,Predicate<T> useful)throws InterruptedException{
        return collectReplies(executor,jobs,deadline,deadline,graceMillis,useful,Collections.emptySet());
    }

    static <T> Replies<T> collectReplies(ExecutorService executor,List<Callable<T>> jobs,
            long deadline,long extendedDeadline,long graceMillis,Predicate<T> useful,Set<Integer> extendedJobs)
            throws InterruptedException{
        ExecutorCompletionService<IndexedReply<T>> completions=new ExecutorCompletionService<>(executor);
        List<Future<IndexedReply<T>>> pending=new ArrayList<>();
        Set<Future<IndexedReply<T>>> extended=new HashSet<>();
        List<T> results=new ArrayList<>(Collections.nCopies(jobs.size(),null));
        int completed=0,failed=0;
        boolean foundUseful=false;
        try{
            for(int index=0;index<jobs.size();index++){
                int ordinal=index;
                Future<IndexedReply<T>> job=completions.submit(()->new IndexedReply<>(ordinal,jobs.get(ordinal).call()));
                pending.add(job);
                if(extendedJobs.contains(ordinal))extended.add(job);
            }
            while(completed<jobs.size()){
                long left=(extended.isEmpty()?deadline:extendedDeadline)-System.nanoTime();
                if(left<=0)break;
                Future<IndexedReply<T>> next=completions.poll(left,TimeUnit.NANOSECONDS);
                if(next==null)break;
                extended.remove(next);
                completed++;
                try{
                    IndexedReply<T> reply=next.get();
                    results.set(reply.index,reply.value);
                    if(!foundUseful&&reply.value!=null&&useful.test(reply.value)){
                        foundUseful=true;
                        deadline=Math.min(deadline,System.nanoTime()+TimeUnit.MILLISECONDS.toNanos(graceMillis));
                    }
                }catch(ExecutionException ignored){failed++;}
            }
        }finally{
            for(Future<?> future:pending)future.cancel(true);
        }
        results.removeIf(Objects::isNull);
        return new Replies<>(results,failed+jobs.size()-completed);
    }

    static String encode(String value){try{return URLEncoder.encode(value,"UTF-8").replace("+","%20");}catch(java.io.UnsupportedEncodingException impossible){throw new IllegalStateException(impossible);}}
    static boolean https(String address){try{URI u=URI.create(address);return "https".equalsIgnoreCase(u.getScheme())&&u.getHost()!=null&&u.getUserInfo()==null;}catch(Exception e){return false;}}
    static String resource(String manifest,String kind,String type,String id,String extra)throws Exception{
        URI u=URI.create(manifest);if(!https(manifest)||!u.getPath().endsWith("/manifest.json")||u.getQuery()!=null||u.getFragment()!=null)throw new IllegalArgumentException("Unsupported add-on address");
        return manifest.substring(0,manifest.length()-"manifest.json".length())+kind+"/"+encode(type)+"/"+encode(id)+(extra.isEmpty()?"":"/"+extra)+".json";
    }
    static boolean contains(JSONArray values,String value){if(values==null)return false;for(int i=0;i<values.length();i++)if(value.equals(values.optString(i)))return true;return false;}
    static boolean matches(JSONArray types,JSONArray prefixes,String type,String id){
        if(types!=null&&types.length()>0&&!contains(types,type))return false;if(prefixes==null||prefixes.length()==0||id.isEmpty())return true;
        for(int i=0;i<prefixes.length();i++)if(id.startsWith(prefixes.optString(i)))return true;return false;
    }
    static boolean supports(JSONObject manifest,String resource,String type,String id){
        JSONArray resources=manifest.optJSONArray("resources");if(resources==null)return false;
        for(int i=0;i<resources.length();i++){Object entry=resources.opt(i);if(entry instanceof String&&resource.equals(entry)&&matches(manifest.optJSONArray("types"),manifest.optJSONArray("idPrefixes"),type,id))return true;
            if(entry instanceof JSONObject){JSONObject r=(JSONObject)entry;if(resource.equals(r.optString("name"))&&matches(r.optJSONArray("types"),r.optJSONArray("idPrefixes"),type,id))return true;}}
        return false;
    }
    static boolean catalogue(JSONObject c,String type,boolean search){
        if(!type.equals(c.optString("type"))||c.optString("id").isEmpty())return false;
        boolean searchable=contains(c.optJSONArray("extraSupported"),"search"),searchRequired=contains(c.optJSONArray("extraRequired"),"search");
        JSONArray extra=c.optJSONArray("extra");if(extra!=null)for(int i=0;i<extra.length();i++){JSONObject e=extra.optJSONObject(i);if(e==null)continue;if("search".equals(e.optString("name"))){searchable=true;searchRequired|=e.optBoolean("isRequired");}else if(e.optBoolean("isRequired"))return false;}
        JSONArray required=c.optJSONArray("extraRequired");if(required!=null)for(int i=0;i<required.length();i++)if(!"search".equals(required.optString(i)))return false;
        return search?searchable:!searchRequired;
    }
    static String episodeName(String title){
        String clean=title.trim();String generic="(?i)^(?:episode\\s*#?\\s*\\d+|ep\\.?\\s*\\d+|part\\s+(?:\\d+|[ivxlcdm]+|one|two|three|four|five|six|seven|eight|nine|ten)|chapter\\s+\\d+|s\\d+e\\d+|season\\s+\\d+\\s+episode\\s+\\d+|\\d+)(?:\\s*\\(part\\s+\\d+\\))?$";
        return clean.matches(generic)?"":clean;
    }
    static String episodeLabel(JSONObject v){int episode=v.optInt("episode",-1);String name=episodeName(v.optString("title",v.optString("name")));String prefix=episode<0?"Episode":"Episode "+episode;return name.isEmpty()?prefix:name.matches("(?i)^episode\\s+\\d+.*")?name:prefix+": "+name;}
    static JSONObject mergeMeta(JSONObject first,JSONObject next)throws Exception{
        JSONObject result=new JSONObject(first.toString());for(Iterator<String> keys=next.keys();keys.hasNext();){String key=keys.next();if(!key.equals("videos")&&(result.optString(key).isEmpty()||result.isNull(key)))result.put(key,next.get(key));}
        LinkedHashMap<String,JSONObject> videos=new LinkedHashMap<>();for(JSONObject meta:Arrays.asList(first,next)){JSONArray rows=meta.optJSONArray("videos");if(rows==null)continue;
            for(int i=0;i<rows.length();i++){JSONObject v=rows.optJSONObject(i);if(v==null||v.optString("id").isEmpty())continue;String id=v.optString("id");JSONObject old=videos.get(id);if(old==null)videos.put(id,new JSONObject(v.toString()));else for(Iterator<String> k=v.keys();k.hasNext();){String key=k.next();if(old.optString(key).isEmpty()||("title".equals(key)&&episodeName(old.optString(key)).isEmpty()&&!episodeName(v.optString(key)).isEmpty()))old.put(key,v.get(key));}}}
        result.put("videos",new JSONArray(videos.values()));return result;
    }
    static String streamLabel(JSONObject stream){
        String text=stream.optString("name")+" "+stream.optString("title"),name=stream.optString("name","Source").split("\\n",2)[0].replaceAll("https?://\\S+","").trim();if(name.isEmpty())name="Source";if(name.length()>36)name=name.substring(0,36);
        List<String> tags=new ArrayList<>();for(String pattern:Arrays.asList("(?i)(2160p|4k|1080p|720p|480p)","(?i)[0-9]+(?:[.,][0-9]+)?\\s*(GB|MB)","(?i)(HEVC|H[ .]?265|H[ .]?264|AV1)")){Matcher m=Pattern.compile(pattern).matcher(text);if(m.find())tags.add(m.group().toUpperCase(Locale.ROOT));}
        return name+(tags.isEmpty()?"":" · "+String.join(" · ",tags));
    }
}
