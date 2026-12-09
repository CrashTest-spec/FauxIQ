package au.local.foxtellive;
public final class M3uPlaylistTest {
 public static void main(String[] args){
  String source="#EXTM3U\n#EXTINF:-1 channel-id=\"sbs\" tvg-id=\"sbs-guide\" tvg-chno=\"30\" tvg-logo=\"https://example.org/image?a=1,b=2\", SBS\n#EXTVLCOPT:http-user-agent=required-agent\n#EXTVLCOPT:http-referrer=\nhttps://example.org/sbs.m3u8\n#EXTINF:-1 tvg-id=\"abc\" tvg-chno=\"2\", ABC\nhttps://example.org/abc.m3u8\n#EXTINF:-1 tvg-id=\"bad\", Bad\nfile:///private/file\n#EXTINF:-1 tvg-id=\"abc\", Duplicate\nhttps://example.org/duplicate.m3u8\n";
  var rows=M3uPlaylist.parse(source);assert rows.size()==2;assert rows.get(0).name.equals("SBS");assert rows.get(0).epgId.equals("sbs-guide");assert rows.get(0).number==30;assert rows.get(0).headers.get("User-Agent").equals("required-agent");assert rows.get(0).headers.containsKey("Referer");assert rows.get(1).headers.isEmpty();
  boolean rejected=false;try{M3uPlaylist.parse("<html>not a playlist</html>");}catch(IllegalArgumentException expected){rejected=true;}assert rejected;
  System.out.println("Playlist identities, quoted commas, channel numbers, header isolation and invalid URLs passed");
 }
}
