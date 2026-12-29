package dev.layali.tv;
import java.nio.file.*;
import java.nio.charset.StandardCharsets;
/** Mobile redesign gate (owner decisions 2026-12-16, v1.42). */
public class MobileTest {
    static int pass, fail;
    static void check(String n, boolean ok){ if(ok)pass++; else {fail++; System.out.println("FAIL: "+n);} }
    static String read(String rel){ try{ String s=new String(Files.readAllBytes(Paths.get(rel)),StandardCharsets.UTF_8); return s+layers(rel); }catch(Exception e){return "";} }
    static String layers(String rel){ String s=""; for(String b:new String[]{"HomeActivity","PlayerActivity"}){ if(rel.endsWith("/"+b+".java")||rel.endsWith("\\"+b+".java")||rel.equals(b+".java")){ String base=rel.substring(0,rel.length()-(b+".java").length()); for(int i=1;i<=4;i++){ try{ java.nio.file.Path q=Paths.get(base+b+"Layer"+i+".java"); if(Files.exists(q)) s+=new String(Files.readAllBytes(q),StandardCharsets.UTF_8);}catch(Exception e){} } } } return s; }
    public static void main(String[] a){
        String pkg="app/src/main/java/dev/layali/tv/";
        String ui=read(pkg+"GridColumnsPolicy.java"), acct=read(pkg+"AccountActivity.java"),
          src=read(pkg+"SourcesActivity.java"), set=read(pkg+"SettingsActivity.java"),
          nav=read(pkg+"AppNav.java"), live=read(pkg+"LiveActivity.java"),
          browse=read(pkg+"BrowseActivity.java"), hero=read(pkg+"HeroCarousel.java"),
          detail=read(pkg+"DetailActivity.java"), guide=read(pkg+"GuideActivity.java"),
          player=read(pkg+"PlayerActivity.java"), theme=read(pkg+"Theme.java");
        check("phone columns by width", ui.contains("widthDp / PHONE_COL_DP") && ui.contains("PHONE_COL_DP = 110"));
        check("account phone single column", acct.contains("phone ? LinearLayout.VERTICAL") && acct.contains("phone ? 16 : 44"));
        check("sources list+add fullscreen form", src.contains("showPhoneForm") && src.contains("right.setVisibility(View.GONE)"));
        check("settings phone grouped list", set.contains("rowView(c, i)") && set.contains("int cols = gridCols"));
        // Phone model 2026-12-23: حسابي fifth, Settings inside Account.
        check("phone account fifth in bottom bar", nav.contains("addPhoneAccountItem(c, st, bar)")
                && !nav.contains("addPhoneAction"));
        check("bottom bar transparent kept", nav.contains("No background container: floating icons"));
        check("phone bars locale direction", live.contains("LAYOUT_DIRECTION_LOCALE") && browse.contains("LAYOUT_DIRECTION_LOCALE"));
        check("compact hero phone", hero.contains("Phone Hero compact")
                && hero.contains("PhonePolicy.heroShare(portrait)")
                && hero.contains("bindRich"));
        check("detail stacked portrait", detail.contains("phonePortrait"));
        check("guide phone name col", guide.contains("? 190 : 120"));
        check("player panels clamped", player.contains("widthPixels - dp(32)"));
        check("touch targets phone", theme.contains("setMinimumHeight(dp(c, 48))"));
        String home=read(pkg+"HomeActivity.java"), cine=read(pkg+"CinematicHeroView.java");
        check("phone hero not behind grid overlay", home.contains("fixedHero = tv && !liveMode"));
        check("hero swipe switches scene", hero.contains("manual(forward ? 1 : -1)") && hero.contains("requestDisallowInterceptTouchEvent"));
        check("hero scene tap plays", hero.contains("tapScene()") && hero.contains("actions.onPlay"));
        check("hero buttons keep own clicks", cine.contains("isPointOnAction"));
        check("browse phone hero touch", browse.contains("cyclePhoneHero") && browse.contains("openPhoneHero") && browse.contains("miniHero.setOnTouchListener"));
        check("all-watched snapshot binds nothing and says so", hero.contains("public boolean setSnapshotItems") && hero.contains("metaOverrides.clear()"));
        check("snapshot flag only when bound", home.contains("snap != null && heroCarousel.setSnapshotItems(snap, heroActions)"));
        check("no dead hero actions before bind", cine.contains("watchButton.setVisibility(View.GONE)"));
        check("phone hero content fits actions", cine.contains("(tv ? 0.52f : 0.92f)"));
        check("version 1.140/141", read("version.properties").contains("versionName=1.140"));
        System.out.println("MobileTest: "+pass+" passed, "+fail+" failed");
        if(fail>0) System.exit(1);
    }
}
