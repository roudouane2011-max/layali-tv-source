package dev.layali.tv;
import java.nio.file.*;
import java.nio.charset.StandardCharsets;
/** Top-bar/full-bleed Hero gate (owner model 2026-12-16): destinations,
 *  Settings via R only, Back-to-top/focus transitions, proportion budgets
 *  and decode bounds — numeric, build-failing. */
public class TopBarTest {
    static int pass, fail;
    static void check(String n, boolean ok){ if(ok)pass++; else {fail++; System.out.println("FAIL: "+n);} }
    static String read(String rel){ try{ String s=new String(Files.readAllBytes(Paths.get(rel)),StandardCharsets.UTF_8); return s+layers(rel); }catch(Exception e){return "";} }
    static String layers(String rel){ String s=""; for(String b:new String[]{"HomeActivity","PlayerActivity"}){ if(rel.endsWith("/"+b+".java")||rel.endsWith("\\"+b+".java")||rel.equals(b+".java")){ String base=rel.substring(0,rel.length()-(b+".java").length()); for(int i=1;i<=4;i++){ try{ java.nio.file.Path q=Paths.get(base+b+"Layer"+i+".java"); if(Files.exists(q)) s+=new String(Files.readAllBytes(q),StandardCharsets.UTF_8);}catch(Exception e){} } } } return s; }
    public static void main(String[] a){
        String pkg="app/src/main/java/dev/layali/tv/";
        String nav=read(pkg+"AppNav.java"), home=read(pkg+"HomeActivity.java"),
               browse=read(pkg+"BrowseActivity.java"), acct=read(pkg+"AccountActivity.java"),
               hero=read(pkg+"CinematicHeroView.java"), mini=read(pkg+"MiniHeroView.java"),
               carousel=read(pkg+"HeroCarousel.java"), loader=read(pkg+"ImageLoader.java"),
               tmdb=read(pkg+"TmdbClient.java");

        // Destinations: all six, no Settings, no More
        check("six destinations", TopBarPolicy.DESTINATIONS.length==6
                && TopBarPolicy.isDestination("home") && TopBarPolicy.isDestination("live")
                && TopBarPolicy.isDestination("movies") && TopBarPolicy.isDestination("series")
                && TopBarPolicy.isDestination("fav") && TopBarPolicy.isDestination("guide"));
        check("settings not in top bar", !TopBarPolicy.settingsInTopBar()
                && !nav.contains("addSection(a, st, bar, R.string.btn_settings"));
        check("settings inside R/account page", acct.contains("R.string.btn_settings")
                && acct.contains("SettingsActivity.class"));
        check("no side rail", !nav.contains("buildRail") && !nav.contains("railScroll")
                && nav.contains("buildTopBar"));
        check("tv text sections no section icons (v1.145)",
                nav.contains("addSection(a, st, bar, R.string.nav_home, TAB_HOME)")
                && !nav.contains("TAB_HOME, R.drawable.ic_nav_home")
                && !nav.contains("SIDEBAR_GLASS")
                && !nav.contains("SIDEBAR_WIDTH_DP"));
        check("top bar full width + scrim top + content padding",
                nav.contains("MATCH, dp(a, TopBarPolicy.TOPBAR_HEIGHT_DP), Gravity.TOP")
                && nav.contains("GradientDrawable.Orientation.TOP_BOTTOM")
                && nav.contains("if (!fullBleedTop)")
                && nav.contains("content.getPaddingTop() + dp(a, TopBarPolicy.TOPBAR_HEIGHT_DP)"));
        check("search + R in bar, ring preserved", nav.contains("ic_nav_search")
                && nav.contains("sourceHealthColor()")
                && nav.contains("ringBg.setStroke(dp(c, 2), sourceHealthColor())"));
        check("gold current only + underline", nav.contains("it.underline")
                && nav.contains("on ? Theme.ACCENT"));
        check("switch on OK only", nav.contains("switch on OK only, never on focus pass"));

        // Proportion budgets at 1920x1080 (density 2 => 960x540dp)
        int screenH=1080;
        int barPx=TopBarPolicy.TOPBAR_HEIGHT_DP*2;
        check("topbar <=8% ("+barPx+"px="+(barPx*100/screenH)+"%)",
                TopBarPolicy.topBarFits(barPx,screenH));
        int homeHero=Math.round(screenH*TopBarPolicy.HOME_HERO_SHARE);
        check("home hero 100% full screen ("+homeHero+"px)", TopBarPolicy.homeHeroFits(homeHero,screenH) && homeHero==screenH);
        int miniHero=Math.round(screenH*TopBarPolicy.MINI_HERO_SHARE);
        check("movies/series hero 100% full screen ("+miniHero+"px)",
                TopBarPolicy.miniHeroFits(miniHero,screenH) && miniHero==screenH);
        check("rows below fold, no peek", screenH-homeHero==0);
        check("chips+grid below fold, no peek", screenH-miniHero==0);
        check("label vertical fit Cairo", TopBarPolicy.textFitsBox(
                TopBarPolicy.LABEL_SP, TopBarPolicy.TOPBAR_HEIGHT_DP));
        check("watch vertical fit", TopBarPolicy.textFitsBox(15,44));
        check("hero layers nonzero layout", hero.contains("backdrop.layout(0, 0, w, h)")
                && hero.contains("backdropFade.layout(0, 0, w, h)")
                && mini.contains("backdrop.layout(0, 0, w, h)"));

        // Focus transitions
        check("back from content -> topbar", TopBarPolicy.transition(
                TopBarPolicy.Zone.CONTENT, TopBarPolicy.Key.BACK, false, false)
                == TopBarPolicy.Action.RETURN_TO_TOPBAR);
        check("back in bar -> default", TopBarPolicy.transition(
                TopBarPolicy.Zone.TOPBAR, TopBarPolicy.Key.BACK, true, false)
                == TopBarPolicy.Action.DEFAULT);
        check("down from bar -> content", TopBarPolicy.transition(
                TopBarPolicy.Zone.TOPBAR, TopBarPolicy.Key.DOWN, false, false)
                == TopBarPolicy.Action.ENTER_CONTENT);
        check("ok current -> content", TopBarPolicy.transition(
                TopBarPolicy.Zone.TOPBAR, TopBarPolicy.Key.OK, true, false)
                == TopBarPolicy.Action.ENTER_CONTENT);
        check("ok other -> switch", TopBarPolicy.transition(
                TopBarPolicy.Zone.TOPBAR, TopBarPolicy.Key.OK, false, false)
                == TopBarPolicy.Action.SWITCH_SECTION);
        check("left/right in bar moves only", TopBarPolicy.transition(
                TopBarPolicy.Zone.TOPBAR, TopBarPolicy.Key.LEFT, false, false)
                == TopBarPolicy.Action.MOVE_IN_BAR);
        check("up content no neighbour -> topbar", TopBarPolicy.transition(
                TopBarPolicy.Zone.CONTENT, TopBarPolicy.Key.UP, false, false)
                == TopBarPolicy.Action.RETURN_TO_TOPBAR);
        check("up content with neighbour -> default", TopBarPolicy.transition(
                TopBarPolicy.Zone.CONTENT, TopBarPolicy.Key.UP, false, true)
                == TopBarPolicy.Action.DEFAULT);
        // Visual order: RTL Right = previous reading item, LTR Right = next
        check("rtl right prev", TopBarPolicy.neighborIndex(2,8,true,true)==1);
        check("rtl left next", TopBarPolicy.neighborIndex(2,8,false,true)==3);
        check("ltr right next", TopBarPolicy.neighborIndex(2,8,true,false)==3);
        check("ltr left prev", TopBarPolicy.neighborIndex(2,8,false,false)==1);
        check("bar ends stay", TopBarPolicy.neighborIndex(0,8,true,true)==-1
                && TopBarPolicy.neighborIndex(7,8,true,false)==-1);

        // Hero eligibility + poster rule + text rules
        check("live never featured", !HeroPolicy.eligible(0,"beIN Sports","http://x/logo.png"));
        check("movie eligible", HeroPolicy.eligible(1,"Oppenheimer","http://x/p.jpg"));
        check("mix label ineligible", !HeroPolicy.eligible(1,"Mix Hollywood","http://x/p.jpg"));
        check("no art ineligible", !HeroPolicy.eligible(1,"Oppenheimer",""));
        // v1.48 field fix: TV featured = TMDB backdrop-proven only
        check("gate movie+backdrop", HeroPolicy.featuredGate(1,"Oppenheimer","https://image.tmdb.org/t/p/w1280/x.jpg"));
        check("gate series+backdrop", HeroPolicy.featuredGate(2,"Bab Al-Hara","https://image.tmdb.org/t/p/w1280/x.jpg"));
        check("gate live+backdrop rejected", !HeroPolicy.featuredGate(0,"iFilm Arabic","https://image.tmdb.org/t/p/w1280/x.jpg"));
        check("gate ifilm rejected as movie", !HeroPolicy.featuredGate(1,"iFilm Arabic","https://image.tmdb.org/t/p/w1280/x.jpg"));
        check("gate no backdrop rejected", !HeroPolicy.featuredGate(1,"Oppenheimer",""));
        check("gate non-http backdrop rejected", !HeroPolicy.featuredGate(1,"Oppenheimer","poster.jpg"));
        check("gate null backdrop rejected", !HeroPolicy.featuredGate(2,"Bab Al-Hara","https://image.tmdb.org/t/p/w1280/null"));
        check("ifilm looks live", Channel.looksLive("iFilm Arabic","|AR| FILMS"));
        check("home pipeline gate", home.contains("startHeroPipeline")
                && home.contains("HeroPolicy.featuredGate(c.kind()"));
        check("tv carousel backdrop-only scene", carousel.contains("tv ? \"\" : c.logo"));
        check("mini enrich authoritative kind", browse.contains("enrichAs(c, modeKind")
                && browse.contains("cachedAs(c, modeKind"));
        check("grid enrich low priority", browse.contains("PRIORITY_GRID")
                && tmdb.contains("PriorityBlockingQueue"));
        check("transient tmdb not negative-cached", tmdb.contains("do not negative-cache"));
        check("visible image load never queue-dropped", loader.contains("priority >= 10")
                && loader.contains("onError"));
        check("mini scene retry", mini.contains("loadScene") && mini.contains("loadAttempts < 4"));
        check("hero scene retry", hero.contains("loadScene") && hero.contains("loadAttempts < 4"));
        check("poster dropped with real backdrop tv", !HeroPolicy.posterVisible(true,true,true));
        check("poster deleted tv no backdrop", !HeroPolicy.posterVisible(true,false,true));
        check("poster deleted phone", !HeroPolicy.posterVisible(false,true,true));
        String desc=HeroPolicy.truncateWords(
            "A very long description that keeps going with many words to exceed the limit set for the hero text block here today", 60);
        check("desc word-boundary", desc.endsWith("\u2026") && !desc.contains("  ")
                && desc.length()<=62);
        check("meta group year dedupe", HeroPolicy.cleanGroup("Horor 2026","2026").equals("Horror"));
        check("hero action chain", carousel.contains("heroKeyAction"));
        check("tv rotation even focused, phone holds (v1.145)",
                carousel.contains("if (!tv && hasFocus())")
                && carousel.contains("restoreHeldFocus(heldAction, heldChip)"));
        check("preload next only", carousel.contains("prefetchBackdrop")
                && carousel.contains("(cur + 1) % items.size()"));
        check("mini hero no focus stops", mini.contains("FOCUS_BLOCK_DESCENDANTS")
                && !mini.contains("setFocusable(true)"));
        check("mini follows focused settle", browse.contains("postDelayed(miniSettle, 450)"));
        check("mini hides on search", browse.contains("miniHero.setVisibility"));
        check("home full bleed wrap", home.contains("tv && !liveMode"));

        // Decode bounds
        int sample=ImageCachePolicy.boundedSampleSize(4000,3000,1280,720);
        long bytes=ImageCachePolicy.decodedBytes(4000,3000,sample,2);
        check("backdrop decode bounded sample="+sample+" bytes="+bytes,
                bytes<=1280L*720*2*2);
        int[] capB=ImageCachePolicy.decodeCap(true,true);
        int[] capP=ImageCachePolicy.decodeCap(true,false);
        check("backdrop cap 1280x720 low-end", capB[0]==1280&&capB[1]==720);
        check("poster cap 512 low-end", capP[0]==512&&capP[1]==512);
        check("loader bounded decode", loader.contains("boundedSampleSize")
                && loader.contains("loadBackdrop"));
        check("no blur/ken burns", !hero.contains("setRenderEffect")
                && !mini.contains("setRenderEffect") && !hero.contains("setScaleX(1.15f)"));

        check("hero no circular arrows, dots+remote kept", !carousel.contains("pagerArrow")
                && !carousel.contains("arrowBg") && carousel.contains("buildDots")
                && carousel.contains("dispatchKeyEvent"));
        check("version 1.148/149", read("version.properties").contains("versionName=1.148")
                && read("version.properties").contains("versionCode=149"));
        System.out.println("TopBarTest: "+pass+" passed, "+fail+" failed");
        if(fail>0) System.exit(1);
    }
}
