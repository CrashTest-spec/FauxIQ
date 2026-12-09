package au.local.foxtellive;

import org.json.*;
import org.xmlpull.v1.XmlPullParser;
import android.util.Xml;
import java.io.*;
import java.time.*;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.zip.GZIPInputStream;

final class Freeview {
    static final String[] REGIONS={"Melbourne","Sydney","Brisbane","Adelaide","Perth","Darwin","Hobart","Canberra"};
    String guideWarning="";
    List<TvItem> load(String region) throws Exception {
        byte[] raw=Provider.bytes("https://i.mjh.nz/au/"+region+"/raw.m3u8","GET",Collections.emptyMap(),null);
        List<M3uPlaylist.Entry> playlist=M3uPlaylist.parse(new String(raw,java.nio.charset.StandardCharsets.UTF_8));
        JSONObject compact=new JSONObject();try{compact=new JSONObject(unzip(Provider.bytes("https://i.mjh.nz/au/"+region+"/tv.json.gz","GET",Collections.emptyMap(),null)));}catch(Exception ignored){}
        JSONObject data=new JSONObject();for(M3uPlaylist.Entry entry:playlist){JSONObject row=compact.optJSONObject(entry.id);if(row==null)row=new JSONObject();row.put("name",entry.name).put("chno",entry.number).put("mjh_master",entry.url).put("logo",entry.logo).put("headers",new JSONObject(entry.headers)).put("epg_id",entry.epgId);data.put(entry.id,row);}
        List<TvItem> items=new ArrayList<>();Map<String,List<TvItem>> epgMap=new HashMap<>();
        Iterator<String> keys=data.keys();
        while(keys.hasNext()){
            String slug=keys.next(); JSONObject row=data.getJSONObject(slug);int number=row.optInt("chno",0);
            if(slug.equals("mjh-racing-fast")||row.optString("name").equalsIgnoreCase("Racing.com"))continue;
            if(number<=0||number>=300||row.optString("mjh_master").isEmpty())continue;
            TvItem item=new TvItem();item.asset=slug;item.name=row.optString("name");item.number=number;item.image=row.optString("logo");item.stream=row.getString("mjh_master");item.live=true;
            JSONObject headers=row.optJSONObject("headers");if(headers!=null){Iterator<String> hk=headers.keys();while(hk.hasNext()){String k=hk.next();item.headers.put(k,headers.getString(k));}}
            String epg=row.optString("epg_id",slug); epgMap.computeIfAbsent(epg,k->new ArrayList<>()).add(item);
            JSONArray programmes=row.optJSONArray("programs");if(programmes==null&&data.optJSONObject(epg)!=null)programmes=data.getJSONObject(epg).optJSONArray("programs");
            if(programmes!=null)for(int i=0;i<programmes.length();i++){Programme p=new Programme();p.start=programmes.getJSONArray(i).getLong(0)*1000;p.end=i+1<programmes.length()?programmes.getJSONArray(i+1).getLong(0)*1000:p.start+3600000;p.title=programmes.getJSONArray(i).optString(1);item.programmes.add(p);}
            items.add(item);
        }
        try { enrich(region,epgMap); guideWarning=""; }catch(Exception error){guideWarning="Detailed Freeview guide unavailable; showing the compact guide.";}
        TvItem kids=null,family=null;for(TvItem item:items){if(item.asset.equals("mjh-abc-kids"))kids=item;if(item.asset.equals("mjh-abc-tv-plus"))family=item;}
        if(kids!=null&&family!=null){items.remove(family);kids.name="ABC Kids/Family";kids.asset="mjh-abc-kids-family";kids.alternateStream=family.stream;kids.alternateImage=family.image;
            TreeMap<String,Programme> merged=new TreeMap<>();for(TvItem item:Arrays.asList(kids,family))for(Programme p:item.programmes){String title=p.title.toLowerCase(Locale.ROOT);if(!title.isEmpty()&&!title.contains("programs resume")&&!title.contains("programmes resume")&&!title.contains("off air"))merged.put(p.start+"|"+p.title,p);}
            kids.programmes=new ArrayList<>(merged.values());kids.programmes.sort(Comparator.comparingLong(p->p.start));}
        items.sort(Comparator.comparingInt(i->i.number));return items;
    }
    private static String unzip(byte[] raw) throws Exception {try(InputStream in=new GZIPInputStream(new ByteArrayInputStream(raw));ByteArrayOutputStream out=new ByteArrayOutputStream()){byte[] buffer=new byte[16384];int n;while((n=in.read(buffer))!=-1)out.write(buffer,0,n);return out.toString("UTF-8");}}
    private void enrich(String region,Map<String,List<TvItem>> selected) throws Exception {
        byte[] raw=Provider.bytes("https://i.mjh.nz/au/"+region+"/epg.xml.gz","GET",Collections.emptyMap(),null);
        XmlPullParser parser=Xml.newPullParser();parser.setInput(new GZIPInputStream(new ByteArrayInputStream(raw)),"UTF-8");
        DateTimeFormatter format=DateTimeFormatter.ofPattern("yyyyMMddHHmmss Z",Locale.ROOT);
        Map<String,List<Programme>> guide=new HashMap<>();String channel="";Programme programme=null;
        for(int type=parser.getEventType();type!=XmlPullParser.END_DOCUMENT;type=parser.next()){
            if(type==XmlPullParser.START_TAG){String tag=parser.getName();
                if(tag.equals("programme")){channel=parser.getAttributeValue(null,"channel");programme=null;if(selected.containsKey(channel)){programme=new Programme();programme.start=OffsetDateTime.parse(parser.getAttributeValue(null,"start"),format).toInstant().toEpochMilli();programme.end=OffsetDateTime.parse(parser.getAttributeValue(null,"stop"),format).toInstant().toEpochMilli();}}
                else if(programme!=null&&tag.equals("title"))programme.title=parser.nextText();
                else if(programme!=null&&tag.equals("desc"))programme.description=parser.nextText();
            }else if(type==XmlPullParser.END_TAG&&parser.getName().equals("programme")&&programme!=null){guide.computeIfAbsent(channel,k->new ArrayList<>()).add(programme);programme=null;}
        }
        for(Map.Entry<String,List<Programme>> entry:guide.entrySet()){entry.getValue().sort(Comparator.comparingLong(p->p.start));for(TvItem item:selected.get(entry.getKey()))item.programmes=entry.getValue();}
    }
    static boolean kidsNow(){ZonedDateTime local=ZonedDateTime.now(ZoneId.of("Australia/Melbourne"));int m=local.getHour()*60+local.getMinute();return m>=240&&m<1170;}
    static String stream(TvItem item){return !item.alternateStream.isEmpty()&&!kidsNow()?item.alternateStream:item.stream;}
    static String logo(TvItem item){return !item.alternateImage.isEmpty()&&!kidsNow()?item.alternateImage:item.image;}
    static String userAgent(TvItem item){for(Map.Entry<String,String> header:item.headers.entrySet())if(header.getKey().equalsIgnoreCase("User-Agent")&&!header.getValue().trim().isEmpty())return header.getValue();return item.stremio?"Fauxtel/2.2 Android TV":Provider.UA;}
}
