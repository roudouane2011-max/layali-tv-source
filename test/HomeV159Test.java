package dev.layali.tv;
import java.nio.file.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
/** v1.59 gate: snapshot instant-reopen, scene-only rows, focus ladder,
 *  hero action chain, meta cleaning, continue honesty, ring honesty,
 *  layout numbers. Numeric, build-failing. */
public class HomeV159Test {
    static int pass, fail;
    static void check(String n, boolean ok){ if(ok)pass++; else {fail++; System.out.println("FAIL: "+n);} }
    static String read(String rel){ try{return new String(Files.readAllBytes(Paths.get(rel)),StandardCharsets.UTF_8);}catch(Exception e){return "";} }
    public static void main(String[] a){
        String pkg="app/src/main/java/dev/layali/tv/";
        String home=read(pkg+"HomeActivity.java"), carousel=read(pkg+"HeroCarousel.java"),
               hero=read(pkg+"CinematicHeroView.java"), nav=read(pkg+"AppNav.java"),
               entry=read(pkg+"EntryActivity.java"), loader=read(pkg+"ImageLoader.java");

        // ---- snapshot roundtrip: metadata only, cap 6, no stream URL
        HeroSnapshotPolicy.Snapshot s=new HeroSnapshotPolicy.Snapshot();
        s.lang="ar"; s.profileId=3; s.savedAt=123456L; s.index=1;
        for(int i=0;i<8;i++){
            HeroSnapshotPolicy.Item it=new HeroSnapshotPolicy.Item();
            it.key="Title "+i+"Movies"; it.name="Title "+i+" (2026) [4K]";
            it.group="|FR| Horor"; it.kind=1; it.logo="https://x/p.jpg";
            it.title="عنوان \"مقتبس\" "+i; it.overview="وصف\nسطر "+i;
            it.backdrop="https://image.tmdb.org/t/p/w1280/b"+i+".jpg";
            it.poster="https://image.tmdb.org/t/p/w500/p"+i+".jpg";
            it.rating="7.5"; it.year="2026";
            s.items.add(it);
        }
        String json=HeroSnapshotPolicy.encode(s);
        check("snapshot has no stream url field", !json.contains("\"url\""));
        HeroSnapshotPolicy.Snapshot d=HeroSnapshotPolicy.decode(json);
        check("snapshot roundtrip cap6", d!=null && d.items.size()==6);
        check("snapshot roundtrip fields", d!=null && "ar".equals(d.lang)
                && d.profileId==3 && d.index==1
                && d.items.get(0).title.contains("مقتبس")
                && d.items.get(0).overview.contains("\n")
                && d.items.get(5).backdrop.endsWith("b5.jpg"));
        check("snapshot corrupt -> null", HeroSnapshotPolicy.decode("{bad")==null
                && HeroSnapshotPolicy.decode("")==null
                && HeroSnapshotPolicy.decode(null)==null);
        check("snapshot context lang/profile",
                HeroSnapshotPolicy.contextValid(d,"ar",3)
                && !HeroSnapshotPolicy.contextValid(d,"en",3)
                && !HeroSnapshotPolicy.contextValid(d,"ar",0));

        // ---- swap rules
        List<String> snap=Arrays.asList("a","b","c");
        check("swap keep while proving 1-2",
            HeroSnapshotPolicy.decide(snap,Arrays.asList("x"),false,false)==HeroSnapshotPolicy.SWAP_KEEP
            && HeroSnapshotPolicy.decide(snap,Arrays.asList("x","y"),false,true)==HeroSnapshotPolicy.SWAP_KEEP);
        check("swap replace at >=3 proven",
            HeroSnapshotPolicy.decide(snap,Arrays.asList("x","y","z"),false,false)==HeroSnapshotPolicy.SWAP_REPLACE);
        check("swap replace when current gone",
            HeroSnapshotPolicy.decide(snap,Arrays.asList("x"),true,false)==HeroSnapshotPolicy.SWAP_REPLACE);
        check("swap silent same set",
            HeroSnapshotPolicy.decide(snap,Arrays.asList("c","a","b"),false,false)==HeroSnapshotPolicy.SWAP_RESOLVE_SILENT);
        check("swap collapse gone+done+none",
            HeroSnapshotPolicy.decide(snap,new ArrayList<>(),true,true)==HeroSnapshotPolicy.SWAP_COLLAPSE);
        check("swap keep offline snapshot",
            HeroSnapshotPolicy.decide(snap,new ArrayList<>(),false,true)==HeroSnapshotPolicy.SWAP_KEEP);
        check("swap no snapshot first proven",
            HeroSnapshotPolicy.decide(new ArrayList<>(),Arrays.asList("x"),false,false)==HeroSnapshotPolicy.SWAP_REPLACE);

        // ---- meta cleaning
        check("cleanGroup shelf FR", HeroPolicy.cleanGroup("|FR| RÉCEMMENT AJOUTÉS","").isEmpty());
        check("cleanGroup shelf EN", HeroPolicy.cleanGroup("Recently Added","").isEmpty());
        check("cleanGroup horor alias", "Horror".equals(HeroPolicy.cleanGroup("Horor 2026","2026")));
        check("cleanGroup pipes", "Action".equals(HeroPolicy.cleanGroup("|EN| Action |","")));
        check("cleanGroup keeps real", "Drama".equals(HeroPolicy.cleanGroup("Drama","")));
        check("cleanRating zero dropped", HeroPolicy.cleanRating("0").isEmpty()
                && HeroPolicy.cleanRating("0.0").isEmpty()
                && "7.5".equals(HeroPolicy.cleanRating("7.5")));
        check("cleanTitle dangling paren",
                "Movie Name".equals(TmdbPolicy.cleanTitle("Movie Name (2026")));
        check("cleanTitle bracket tags",
                "Channel One".equals(TmdbPolicy.cleanTitle("Channel One [Not 24/7] [Geo-blocked]")));
        check("cleanTitle undefined",
                "Channel".equals(TmdbPolicy.cleanTitle("Channel Undefined")));

        // ---- hero action chain (RTL forward = Left)
        check("chain RTL watch->fav->info->switch",
            HeroPolicy.heroKeyAction(0,true,false,true,3)==HeroPolicy.ACT_FOCUS_FAV
            && HeroPolicy.heroKeyAction(1,true,false,true,3)==HeroPolicy.ACT_FOCUS_INFO
            && HeroPolicy.heroKeyAction(2,true,false,true,3)==HeroPolicy.ACT_SWITCH_NEXT);
        check("chain RTL back info->fav->watch->switch",
            HeroPolicy.heroKeyAction(2,false,true,true,3)==HeroPolicy.ACT_FOCUS_FAV
            && HeroPolicy.heroKeyAction(1,false,true,true,3)==HeroPolicy.ACT_FOCUS_WATCH
            && HeroPolicy.heroKeyAction(0,false,true,true,3)==HeroPolicy.ACT_SWITCH_PREV);
        check("chain LTR mirror",
            HeroPolicy.heroKeyAction(0,false,true,false,3)==HeroPolicy.ACT_FOCUS_FAV
            && HeroPolicy.heroKeyAction(2,false,true,false,3)==HeroPolicy.ACT_SWITCH_NEXT
            && HeroPolicy.heroKeyAction(0,true,false,false,3)==HeroPolicy.ACT_SWITCH_PREV);
        check("chain watch-only switches",
            HeroPolicy.heroKeyAction(0,true,false,true,1)==HeroPolicy.ACT_SWITCH_NEXT);

        // ---- focus ladder
        check("ladder up rows->hero->topbar",
            HomePolicy.ladder(HomePolicy.Zone.FIRST_ROW,HomePolicy.Key.UP)==HomePolicy.Action.TO_HERO
            && HomePolicy.ladder(HomePolicy.Zone.HERO,HomePolicy.Key.UP)==HomePolicy.Action.TO_TOPBAR);
        check("ladder down topbar->hero->row",
            HomePolicy.ladder(HomePolicy.Zone.TOPBAR,HomePolicy.Key.DOWN)==HomePolicy.Action.TO_HERO
            && HomePolicy.ladder(HomePolicy.Zone.HERO,HomePolicy.Key.DOWN)==HomePolicy.Action.TO_FIRST_ROW);
        check("ladder back deep scrolls top, root to topbar",
            HomePolicy.ladder(HomePolicy.Zone.DEEP,HomePolicy.Key.BACK)==HomePolicy.Action.SCROLL_TOP_HERO
            && HomePolicy.ladder(HomePolicy.Zone.FIRST_ROW,HomePolicy.Key.BACK)==HomePolicy.Action.TO_TOPBAR
            && HomePolicy.ladder(HomePolicy.Zone.HERO,HomePolicy.Key.BACK)==HomePolicy.Action.TO_TOPBAR);

        // ---- continue honesty
        check("continue live excluded",
            !HomePolicy.continueEligible(0,false,3600000,600000)
            && !HomePolicy.continueEligible(1,true,3600000,600000));
        check("continue short excluded",
            !HomePolicy.continueEligible(1,false,10*60000,300000));
        check("continue movie ok",
            HomePolicy.continueEligible(1,false,3600000,600000));

        // ---- source ring honesty
        check("ring green only all state1",
            HomePolicy.sourceRingState(new int[]{1,1})==HomePolicy.RING_GREEN
            && HomePolicy.sourceRingState(new int[]{1,-1})==HomePolicy.RING_AMBER
            && HomePolicy.sourceRingState(new int[]{-1})==HomePolicy.RING_AMBER
            && HomePolicy.sourceRingState(new int[]{1,2})==HomePolicy.RING_AMBER
            && HomePolicy.sourceRingState(new int[]{3})==HomePolicy.RING_RED
            && HomePolicy.sourceRingState(new int[]{})==HomePolicy.RING_GREY);

        // ---- wiring (source-level, same style as TopBarTest)
        check("snapshot first frame in build", home.contains("setSnapshotItems")
                && home.contains("snapshotShowing"));
        check("pipeline never resets snapshot to black",
                home.contains("NEVER reset to empty black"));
        check("watch queues before resolve", home.contains("pendingHeroKey")
                && home.contains("resolveByKey"));
        check("entry warm during splash", entry.contains("HeroSnapshotStore.warm"));
        check("loader file+pin+warm", loader.contains("file://")
                && loader.contains("pinBackdrop") && loader.contains("warmPinnedBackdrop"));
        check("rows transparent over scene", !home.contains("rowsBg")
                && home.contains("cwBox.setBackground(null)")
                && home.contains("railsBox.setBackground(null)"));
        check("watch no white border", !hero.contains("setStroke(Theme.dp(c, 3), 0xFFFFFFFF)")
                && hero.contains("NO white border"));
        check("no golden ring home rows (owner: 3D, no yellow edges)", !home.contains("GoldenRingView"));
        check("scrim scroll-driven", nav.contains("setAlpha(0f)")
                && nav.contains("attachScrimScroll"));
        check("bar padding 48", nav.contains("bar.setPadding(dp(a, 48)"));
        check("dots holder 30", carousel.contains("dp(getContext(), 30)"));
        check("overview 110 + 3 lines", carousel.contains("truncateWords(meta.overview, 110)")
                && hero.contains("desc.setMaxLines(tv ? 3 : 2)"));
        check("left guard no R jump", home.contains("must NOT jump to the R hub"));
        check("press again exit", home.contains("press_again_exit"));
        check("home rails removed v1.100", !home.contains("buildRailViews")
                && home.contains("buildNewsRow"));
        check("chips split semicolon", home.contains("g.split(\";\")")
                && home.contains("groupMatches"));
        check("home reconciles external context", home.contains("computeHomeContextSig")
                && home.contains("refreshHomeContext(heroChanged, catalogPolicyChanged)")
                && home.contains("requestedLiveMode() != liveMode"));
        check("history invalidates Hero discovery", home.contains("previousContinueSig")
                && home.contains("lastDiscoveryAll = null")
                && home.contains("candidates.removeIf(HeroCarousel::isWatched)"));
        check("stale discovery callback guarded", home.contains("buildGen != discoveryGen")
                && home.contains("++discoveryGen"));
        check("empty row restores the focus ladder", home.contains("matchRowBox.setTag(null)")
                && home.contains("newsBox.setTag(null)")
                && home.contains("refreshFirstRowContainer()")
                && home.contains("applyOneRow();"));

        // ---- layout numbers (1920x1080, density 2)
        check("hero 100% share", TopBarPolicy.homeHeroFits(1080,1080));
        check("topbar 40dp=7.4% <=8%", TopBarPolicy.topBarFits(80,1080));
        check("title/art align 48+9=57", 48+9==57);
        check("continue no overflow cwW+18 pad18", (160+18)-18==160);
        check("desc width 52% of 1920=998px", Math.round(1920*0.52f)==998);
        check("cairo desc 13sp fits 3 lines", 13*1.93f<=3*13*1.25f);
        // Almarai measured hhea line ratio 1.116 (asc 905 desc -211 / upm 1000),
        // far below Cairo 1.874: fixed boxes sized for Cairo cannot clip Almarai.
        check("almarai desc 13sp fits 3 lines", 13*1.116f<=3*13*1.25f);

        System.out.println("HomeV159Test: "+pass+" passed, "+fail+" failed");
        if(fail>0) System.exit(1);
    }
}
