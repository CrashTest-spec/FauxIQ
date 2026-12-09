package au.local.foxtellive;

import java.net.URI;
import java.util.*;
import java.util.regex.*;

/** Public Freeview playlist metadata; header options belong to one entry only. */
final class M3uPlaylist {
    static final class Entry {
        String id="",epgId="",name="",logo="",url="";
        int number;
        final Map<String,String> headers=new LinkedHashMap<>();
    }
    static List<Entry> parse(String text) {
        if(text.length()>4*1024*1024||!text.replace("\ufeff","").trim().startsWith("#EXTM3U"))throw new IllegalArgumentException("Invalid Freeview playlist");
        List<Entry> out=new ArrayList<>();Set<String> ids=new HashSet<>();Entry entry=null;
        Pattern attribute=Pattern.compile("([A-Za-z0-9_-]+)=\"([^\"]*)\"");
        for(String raw:text.split("\\r?\\n")){
            String line=raw.trim();
            if(line.startsWith("#EXTINF:")){
                entry=new Entry();Map<String,String> attributes=new HashMap<>();Matcher match=attribute.matcher(line);while(match.find())attributes.put(match.group(1).toLowerCase(Locale.ROOT),match.group(2));
                entry.id=attributes.getOrDefault("channel-id",attributes.getOrDefault("tvg-id",""));entry.epgId=attributes.getOrDefault("tvg-id",entry.id);entry.logo=attributes.getOrDefault("tvg-logo","");
                try{entry.number=Integer.parseInt(attributes.getOrDefault("tvg-chno","0"));}catch(NumberFormatException ignored){}
                boolean quoted=false;for(int i=0;i<line.length();i++){if(line.charAt(i)=='\"')quoted=!quoted;else if(line.charAt(i)==','&&!quoted){entry.name=line.substring(i+1).trim();break;}}
            }else if(entry!=null&&line.startsWith("#EXTVLCOPT:")){
                int equals=line.indexOf('=');if(equals<0)continue;String key=line.substring(11,equals).toLowerCase(Locale.ROOT),value=line.substring(equals+1);
                if(key.equals("http-user-agent"))entry.headers.put("User-Agent",value);
                else if(key.equals("http-referrer")||key.equals("http-referer"))entry.headers.put("Referer",value);
                else if(key.equals("http-origin"))entry.headers.put("Origin",value);
            }else if(entry!=null&&!line.isEmpty()&&!line.startsWith("#")){
                try{URI uri=URI.create(line);if(("https".equalsIgnoreCase(uri.getScheme())||"http".equalsIgnoreCase(uri.getScheme()))&&uri.getHost()!=null&&uri.getUserInfo()==null&&!entry.id.isEmpty()&&!entry.name.isEmpty()&&ids.add(entry.id)){entry.url=line;out.add(entry);}}catch(IllegalArgumentException ignored){}
                entry=null;
            }
        }
        if(out.isEmpty())throw new IllegalArgumentException("Freeview playlist has no channels");return out;
    }
}
