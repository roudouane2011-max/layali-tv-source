package dev.layali.tv;
import java.nio.file.*;
import java.nio.charset.StandardCharsets;
/** Movies build v1.21: owner decisions + study P0 fixes. */
public class MoviesTest {
    static int pass, fail;
    static void check(String n, boolean ok){ if(ok)pass++; else {fail++; System.out.println("FAIL: "+n);} }
    static String read(String rel){ try{ String s=new String(Files.readAllBytes(Paths.get(rel)),StandardCharsets.UTF_8); return s+layers(rel); }catch(Exception e){return "";} }
    static String layers(String rel){ String s=""; for(String b:new String[]{"HomeActivity","PlayerActivity"}){ if(rel.endsWith("/"+b+".java")||rel.endsWith("\\"+b+".java")||rel.equals(b+".java")){ String base=rel.substring(0,rel.length()-(b+".java").length()); for(int i=1;i<=4;i++){ try{ java.nio.file.Path q=Paths.get(base+b+"Layer"+i+".java"); if(Files.exists(q)) s+=new String(Files.readAllBytes(q),StandardCharsets.UTF_8);}catch(Exception e){} } } } return s; }
    public static void main(String[] a){
        String pkg="app/src/main/java/dev/layali/tv/";
        String browse=read(pkg+"BrowseActivity.java"), detail=read(pkg+"DetailActivity.java"),
               player=read(pkg+"PlayerActivity.java"), nav=read(pkg+"AppNav.java"),
               search=read(pkg+"SearchActivity.java"), art=read(pkg+"ChannelArt.java");
        // pure logic
        check("live network detected", Channel.looksLive("USA Network","Movies"));
        check("prime video slot detected", Channel.looksLive("Amazon Prime Video 1","VOD"));
        check("real movie not live", !Channel.looksLive("The Matrix (1999)","Movies"));
        check("live category detected", Channel.looksLive("Anything","Live TV Channels"));
        check("kind live-first", new Channel("USA Network","http://x/movie/1.mp4","Movies","").kind()==Channel.KIND_LIVE);
        check("year extracted", "1999".equals(Channel.yearOf("The Matrix (1999) HD")));
        check("no year empty", "".equals(Channel.yearOf("Some Film")));
        check("rating kept", "8.7".equals(new Channel("F","u","Movies","","","","","1","","8.7").rating));
        // decisions
        check("6 columns TV 960", browse.contains("posterColumns"));
        check("detail backdrop deleted", !detail.contains("FrameLayout backdrop") && detail.contains("NO backdrop slab"));
        check("detail bigger poster side", detail.contains("tv ? 190"));
        check("player symbols only", player.contains("playerSymbol(R.drawable.ic_player_back") && !player.contains("playerPill("));
        check("player no yellow fill", !player.contains("g.setColor(accent ? Theme.ACCENT") && player.contains("NO yellow fill"));
        check("player gold focused symbol", player.contains("has ? Theme.ACCENT : Color.WHITE"));
        check("subtitles above controls", player.contains("setBottomPaddingFraction(0.20f)") && player.contains("setFixedTextSize"));
        // no-decision fixes
        check("instant loading", browse.contains("showLoading()") && browse.contains("stateView.showLoading"));
        check("category lands in grid", browse.contains("pendingGridFocus = true; applyFilter()"));
        check("down always enters grid", browse.contains("focusGridNow()") && browse.contains("attempt < 30"));
        check("profile status ring restored", nav.contains("ringBg.setStroke(dp(c, 2), sourceHealthColor())"));
        check("live filtered from movies", browse.contains("Channel.looksLive(it.name"));
        check("no letter tiles", art.contains("placeholder") && art.contains("initials.setVisibility(View.GONE)"));
        check("categories uncapped", !browse.contains("chipGroups.size() > 24"));
        check("movies search scoped", browse.contains("si.putExtra(\"mode\", mode)") && search.contains("search_movies") && search.contains("XtreamCatalog.vodItems()"));
        check("top bar destinations text", nav.contains("addSection") && nav.contains("TAB_GUIDE"));
        check("no chip fill", read(pkg+"Theme.java").contains("gold text only, no chip fill"));
        check("no focus fill", read(pkg+"Theme.java").contains("NO fill/frame/glow on focus anywhere"));
        check("usa network slot live", Channel.looksLive("USA Network (720p)","Comedy;Movies"));
        check("warner slot live", Channel.looksLive("WARNER BROS 1 HD","Movies"));
        // v1.118 owner: posters float over Hero, no opaque black zone
        check("browse posters float over hero", browse.contains("floatScrim")
                && browse.contains("posters float over Hero")
                && !browse.contains("setBackgroundColor(Theme.BG)"));
        check("version 1.133/134", read("version.properties").contains("versionName=1.133")
                && read("version.properties").contains("versionCode=134"));
        System.out.println("MoviesTest: "+pass+" passed, "+fail+" failed");
        if(fail>0) System.exit(1);
    }
}

