package au.local.foxtellive;
import org.json.*;
import java.util.Arrays;
import java.util.Collections;
import java.util.concurrent.*;
public final class StremioModelTest {
 public static void main(String[] args)throws Exception{
  JSONObject manifest=new JSONObject("{\"types\":[\"movie\",\"series\"],\"idPrefixes\":[\"tt\"],\"resources\":[\"meta\",{\"name\":\"stream\",\"types\":[\"movie\"],\"idPrefixes\":[\"tt\"]}]}");
  assert StremioModel.supports(manifest,"meta","series","tt1");assert StremioModel.supports(manifest,"stream","movie","tt1");assert !StremioModel.supports(manifest,"stream","series","tt1");assert !StremioModel.supports(manifest,"meta","movie","other1");
  JSONObject searchable=new JSONObject("{\"id\":\"popular\",\"type\":\"movie\",\"extra\":[{\"name\":\"search\"}]}");assert StremioModel.catalogue(searchable,"movie",true);assert !StremioModel.catalogue(searchable,"series",true);
  JSONObject required=new JSONObject("{\"id\":\"genre\",\"type\":\"movie\",\"extra\":[{\"name\":\"genre\",\"isRequired\":true},{\"name\":\"search\"}]}");assert !StremioModel.catalogue(required,"movie",true);
  JSONObject legacy=new JSONObject("{\"id\":\"search\",\"type\":\"series\",\"extraSupported\":[\"search\"],\"extraRequired\":[\"search\"]}");assert StremioModel.catalogue(legacy,"series",true);assert !StremioModel.catalogue(legacy,"series",false);
  assert StremioModel.resource("https://example.org/config/manifest.json","stream","series","tt1:2:3","").equals("https://example.org/config/stream/series/tt1%3A2%3A3.json");
  assert StremioModel.resource("https://example.org/manifest.json","catalog","movie","top","search="+StremioModel.encode("A B & C")).contains("search=A%20B%20%26%20C.json");
  boolean rejected=false;try{StremioModel.resource("http://example.org/manifest.json","meta","movie","tt1","");}catch(IllegalArgumentException expected){rejected=true;}assert rejected;
  for(String placeholder:new String[]{"Episode 3","Ep. 3","S01E03","Season 1 Episode 3","Part III","Part Three","3"})assert StremioModel.episodeName(placeholder).isEmpty():placeholder;
  assert StremioModel.episodeLabel(new JSONObject("{\"episode\":3,\"title\":\"Homecoming\"}")).equals("Episode 3: Homecoming");
  assert StremioModel.episodeLabel(new JSONObject("{\"episode\":3,\"title\":\"Episode 3: Homecoming\"}")).equals("Episode 3: Homecoming");
  JSONObject first=new JSONObject("{\"name\":\"Fixture series\",\"videos\":[{\"id\":\"tt1:1:1\",\"season\":1,\"episode\":1,\"title\":\"Episode 1\"}]}");
  JSONObject second=new JSONObject("{\"videos\":[{\"id\":\"tt1:1:1\",\"title\":\"Pilot\",\"overview\":\"Episode synopsis\",\"thumbnail\":\"https://example.org/episode.jpg\"}]}");
  JSONObject merged=StremioModel.mergeMeta(first,second);assert merged.getJSONArray("videos").length()==1;JSONObject episode=merged.getJSONArray("videos").getJSONObject(0);assert episode.getString("title").equals("Pilot");assert episode.getInt("season")==1;assert episode.getString("overview").equals("Episode synopsis");
  assert StremioModel.streamLabel(new JSONObject("{\"name\":\"Source\",\"title\":\"video.1080p.H265 2.3 GB\"}")).contains("1080P");assert !StremioModel.https("file:///private/file");assert !StremioModel.https("https://user:secret@example.org/video");
  JSONObject legacyTrailer=new JSONObject("{\"trailers\":[{\"source\":\"9bZkp7q19f0\",\"type\":\"Clip\"},{\"source\":\"P6AaSMfXHbA\",\"type\":\"Trailer\"}]}");
  assert StremioModel.trailerId(legacyTrailer).equals("P6AaSMfXHbA");
  JSONObject streamTrailer=new JSONObject("{\"trailers\":[{\"source\":\"https://example.org/\",\"type\":\"Trailer\"}],\"trailerStreams\":[{\"ytId\":\"AbC_123-xyZ\"}]}");
  assert StremioModel.trailerId(streamTrailer).equals("AbC_123-xyZ");
  assert StremioModel.trailerId(new JSONObject("{\"trailers\":[{\"ytId\":\"../../settings\"}]}")).isEmpty();
  JSONObject badHeaders=new JSONObject("{\"url\":\"https://example.org/stream\",\"behaviorHints\":{\"proxyHeaders\":{\"request\":{\"Cookie\":\"fixture\"}}}}");
  assert StremioModel.directStreamHeaders(badHeaders)==null;
  JSONArray playable=new JSONArray("[{\"url\":\"https://example.org/video\",\"behaviorHints\":{\"proxyHeaders\":{\"request\":{\"Referer\":\"https://example.org/\"}}}}]");
  JSONArray empty=new JSONArray().put(badHeaders);
  assert StremioModel.hasPlayableSource(playable);
  assert !StremioModel.hasPlayableSource(empty);
  ExecutorService workers=Executors.newFixedThreadPool(3);
  try{
   CountDownLatch stalled=new CountDownLatch(1);
   StremioModel.Replies<JSONArray> replies=StremioModel.collectReplies(workers,
    Arrays.asList(()->{stalled.await();return new JSONArray();},()->empty,()->playable),
    System.nanoTime()+TimeUnit.SECONDS.toNanos(2),40,StremioModel::hasPlayableSource);
   assert replies.incomplete==1;
   assert replies.values.equals(Arrays.asList(empty,playable)):"Completed add-ons should retain their configured order";
   assert replies.values.stream().anyMatch(StremioModel::hasPlayableSource):"A stalled first add-on must not hide a playable source";
   long start=System.nanoTime();
   StremioModel.Replies<JSONArray> extended=StremioModel.collectReplies(workers,
    Arrays.asList(()->{Thread.sleep(150);return playable;},()->playable),
    start+TimeUnit.MILLISECONDS.toNanos(100),start+TimeUnit.SECONDS.toNanos(2),30,
    StremioModel::hasPlayableSource,Collections.singleton(0));
   assert extended.incomplete==0&&extended.values.size()==2:
    "A fast playable add-on cannot cut off the extended source request";
  }finally{workers.shutdownNow();}
  System.out.println("Stremio routing, metadata, trailer validation, allowed stream headers and source deadlines passed");
 }
}
