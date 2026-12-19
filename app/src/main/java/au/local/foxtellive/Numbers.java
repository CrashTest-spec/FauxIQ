package au.local.foxtellive;
import java.util.*;
final class Numbers {
 private static final Map<String,Integer> channels = new HashMap<>();
 static {
  channels.put("foxtel one", 101);
  channels.put("uktv", 105);
  channels.put("lifestyle channel", 106);
  channels.put("fox8", 108);
  channels.put("arena", 111);
  channels.put("showcase", 112);
  channels.put("crime", 113);
  channels.put("comedy", 114);
  channels.put("seinfeld", 115);
  channels.put("classics", 117);
  channels.put("british", 118);
  channels.put("universal tv", 120);
  channels.put("real life", 121);
  channels.put("tlc", 123);
  channels.put("lifestyle food", 125);
  channels.put("lifestyle home", 126);
  channels.put("real history", 130);
  channels.put("outdoor24", 131);
  channels.put("discovery channel", 133);
  channels.put("real crime", 135);
  channels.put("investigation discovery", 136);
  channels.put("animal planet", 141);
  channels.put("discovery turbo", 143);
  channels.put("boxsets", 150);
  channels.put("fashion tv", 151);
  channels.put("tvsn shopping", 176);
  channels.put("good.", 182);
  channels.put("movies premiere", 401);
  channels.put("movies family", 403);
  channels.put("movies action", 405);
  channels.put("movies comedy", 406);
  channels.put("british cinema", 413);
  channels.put("aussie classics", 414);
  channels.put("movies pulp", 415);
  channels.put("fox sports news", 500);
  channels.put("fox cricket", 501);
  channels.put("fox league", 502);
  channels.put("fox sports 503", 503);
  channels.put("fox footy", 504);
  channels.put("fox sports 505", 505);
  channels.put("fox sports 506", 506);
  channels.put("fox sports 507", 507);
  channels.put("espn", 509);
  channels.put("espn2", 510);
  channels.put("bein sports 1", 513);
  channels.put("bein sports 2", 514);
  channels.put("bein sports 3", 515);
  // Historical Foxtel positions for beIN and the club feeds, with 516 assigned to LaLiga TV in FauxIQ.
  channels.put("laliga tv", 516);
  channels.put("lfctv", 517);
  channels.put("mutv", 518);
  channels.put("racing.com", 529);
  channels.put("news 24", 600);
  channels.put("news 24 weather", 601);
  channels.put("news 24 world", 603);
  channels.put("sky news uk", 604);
  channels.put("bbc news", 606);
  channels.put("cnn", 609);
  channels.put("ms now", 612);
  channels.put("nbc news now", 613);
  channels.put("cnbc", 620);
  channels.put("bloomberg", 621);
  channels.put("al jazeera", 651);
  channels.put("cgtn", 653);
  channels.put("nhk world", 656);
  channels.put("gb news", 658);
  channels.put("dreamworks", 717);
  channels.put("trending", 801);
  channels.put("kids", 802);
  channels.put("club", 803);
  channels.put("retro", 804);
  channels.put("cmc", 805);
  channels.put("max", 806);
  channels.put("australian played", 807);
 }
 static String channelKey(String name){
  String key=name.toLowerCase(Locale.ROOT).trim();
  if(key.matches("fox\\s*cricket\\s*\\+\\s*(?:uhd|hd)?"))return "fox sports 505";
  String compact=key.replaceAll("[^a-z0-9]", "").replaceFirst("(uhd|hd)$", "");
  return switch(compact){
   case "boxset", "boxsets" -> "boxsets";
   case "foxsportsnews" -> "fox sports news";
   case "foxcricket", "foxsports501" -> "fox cricket";
   case "foxleague", "foxsports502" -> "fox league";
   case "foxsports503" -> "fox sports 503";
   case "foxfooty", "foxsports504" -> "fox footy";
   case "foxsports505", "foxcricketplus" -> "fox sports 505";
   case "foxsports506" -> "fox sports 506";
   case "foxsports507", "foxsportsmore" -> "fox sports 507";
   case "espn", "espn1" -> "espn";
   case "espn2" -> "espn2";
   case "beinsports1", "bein1" -> "bein sports 1";
   case "beinsports2", "bein2" -> "bein sports 2";
   case "beinsports3", "bein3" -> "bein sports 3";
   case "laligatv", "beinlaligatv", "beinsportslaligatv" -> "laliga tv";
   case "lfctv", "liverpoolfc", "liverpoolfctv", "liverpooltv", "beinlfctv", "beinsportslfctv" -> "lfctv";
   case "mutv", "manutdtv", "manchesterunited", "manchesterunitedfc", "manchesterunitedtv",
       "manchesterunitedfctv", "beinmutv", "beinsportsmutv" -> "mutv";
   default -> key;
  };
 }
 static int get(String name){return channels.getOrDefault(channelKey(name),0);}
}
