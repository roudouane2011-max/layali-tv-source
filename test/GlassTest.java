package dev.layali.tv;
import java.nio.file.*;
import java.nio.charset.StandardCharsets;
/** Simple-glass + diag scroll + movies fixes (v1.15 owner rules). */
public class GlassTest {
    static int pass, fail;
    static void check(String n, boolean ok){ if(ok)pass++; else {fail++; System.out.println("FAIL: "+n);} }
    static String read(String rel){ try{return new String(Files.readAllBytes(Paths.get(rel)),StandardCharsets.UTF_8);}catch(Exception e){return "";} }
    public static void main(String[] a){
        String pkg="app/src/main/java/dev/layali/tv/";
        String theme=read(pkg+"Theme.java"), tokens=read(pkg+"design/DesignTokens.java"), nav=read(pkg+"AppNav.java"),
               diag=read(pkg+"DiagActivity.java"), set=read(pkg+"SettingsActivity.java"),
               browse=read(pkg+"BrowseActivity.java"), detail=read(pkg+"DetailActivity.java");
        check("surfaces translucent glass", tokens.contains("SURFACE = 0x127800CE") && tokens.contains("SURFACE_HI = 0x1F7800CE"));
        check("stitch purple glow", theme.contains("glassFocus") && theme.contains("GLOW"));
        check("current section gold glyph", nav.contains("on ? Theme.ACCENT : Theme.MUTED"));
        check("tv top text bar, glass sidebar reverted (v1.145)",
                !nav.contains("SIDEBAR_GLASS")
                && nav.contains("Gravity.TOP")
                && nav.contains("addSection(a, st, bar, R.string.nav_home, TAB_HOME)"));
        check("diag scrollable focus", diag.contains("sv.setFocusable(true)") && diag.contains("smoothScrollBy") && !diag.contains("sv.setFocusable(false)"));
        check("settings grid no tile disc", set.contains("setBackground(null)") && set.contains("GoldenRingView") && set.contains("int cols = gridCols"));
        check("settings icon per row", set.contains("ic_set_speed") && set.contains("ic_set_fit") && set.contains("ic_set_display"));
        check("movies mini hero live", browse.contains("MiniHeroView") && browse.contains("MINI_HERO_SHARE"));
        check("movies dedupe", browse.contains("dedupeByTitle"));
        check("chip down enters grid", browse.contains("Down enters grid"));
        check("detail compact buttons", detail.contains("tv ? 190") && !detail.contains("actions.addView(play, new LinearLayout.LayoutParams(0, WRAP, 1f))"));
        check("gold only current, focus white", theme.contains("current ? ACCENT : TEXT") && theme.contains("current ? GOLD : TEXT") && !theme.contains("icon.setColorFilter(ACCENT); // gold"));
        check("version 1.150/151", read("version.properties").contains("versionName=1.150"));
        check("fav section gold moves", browse.contains("TAB_FAV"));
        System.out.println("GlassTest: "+pass+" passed, "+fail+" failed");
        if(fail>0) System.exit(1);
    }
}

