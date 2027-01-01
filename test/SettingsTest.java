package dev.layali.tv;
import java.nio.file.*;
import java.nio.charset.StandardCharsets;
/** Settings redesign + unified account gate (owner 2026-12-15, v1.32). */
public class SettingsTest {
    static int pass, fail;
    static void check(String n, boolean ok){ if(ok)pass++; else {fail++; System.out.println("FAIL: "+n);} }
    static String read(String rel){ try{ String s=new String(Files.readAllBytes(Paths.get(rel)),StandardCharsets.UTF_8); return s+layers(rel); }catch(Exception e){return "";} }
    static String layers(String rel){ String s=""; for(String b:new String[]{"HomeActivity","PlayerActivity"}){ if(rel.endsWith("/"+b+".java")||rel.endsWith("\\"+b+".java")||rel.equals(b+".java")){ String base=rel.substring(0,rel.length()-(b+".java").length()); for(int i=1;i<=4;i++){ try{ java.nio.file.Path q=Paths.get(base+b+"Layer"+i+".java"); if(Files.exists(q)) s+=new String(Files.readAllBytes(q),StandardCharsets.UTF_8);}catch(Exception e){} } } } return s; }
    static boolean has(String[] a,String v){ for(String x:a) if(x.equals(v)) return true; return false; }
    public static void main(String[] a){
        check("5 categories", SettingsPolicy.CATEGORY_COUNT==5 && SettingsPolicy.ROWS.length==5);
        check("playback rows", has(SettingsPolicy.ROWS[0],"abr")&&has(SettingsPolicy.ROWS[0],"buffer")&&has(SettingsPolicy.ROWS[0],"screenmode"));
        check("audio rows + subsize", has(SettingsPolicy.ROWS[1],"audiolang")&&has(SettingsPolicy.ROWS[1],"nav:subsources")&&has(SettingsPolicy.ROWS[1],"sublang")&&has(SettingsPolicy.ROWS[1],"subfont")&&has(SettingsPolicy.ROWS[1],"subsize"));
        check("content rows", has(SettingsPolicy.ROWS[2],"epgauto")&&has(SettingsPolicy.ROWS[2],"hidebad")&&has(SettingsPolicy.ROWS[2],"hideadult"));
        check("sources first", SettingsPolicy.ROWS[3][0].equals("nav:sources")&&has(SettingsPolicy.ROWS[3],"nav:health"));
        check("system rows + new", has(SettingsPolicy.ROWS[4],"displaymode")&&has(SettingsPolicy.ROWS[4],"applang")&&has(SettingsPolicy.ROWS[4],"nav:diag")&&has(SettingsPolicy.ROWS[4],"act:update")&&has(SettingsPolicy.ROWS[4],"act:about")&&has(SettingsPolicy.ROWS[4],"act:cache"));
        boolean noAcct=true; for(String[] r:SettingsPolicy.ROWS) for(String k:r) if(k.contains("account")||k.contains("profile")||k.contains("telemetry")) noAcct=false;
        check("no account/profile/telemetry rows in settings", noAcct);
        check("subsize medium preserves 22/17", SettingsPolicy.subtitleDp(1,true)==22&&SettingsPolicy.subtitleDp(1,false)==17);
        check("subsize range", SettingsPolicy.subtitleDp(0,true)==18&&SettingsPolicy.subtitleDp(3,true)==30);
        check("lang codes", SettingsPolicy.langCode(0).equals("ar")&&SettingsPolicy.langCode(1).equals("en"));
        check("cache whitelist", SettingsPolicy.isClearableCatalogueFile("xt_vod_streams_x.json")&&SettingsPolicy.isClearableCatalogueFile("pl_1.m3u")&&!SettingsPolicy.isClearableCatalogueFile("layali.db")&&!SettingsPolicy.isClearableCatalogueFile("guard.log"));
        check("cycle wraps", SettingsPolicy.cycle(0,-1,3)==2&&SettingsPolicy.cycle(2,1,3)==0);
        String pkg="app/src/main/java/dev/layali/tv/";
        String set=read(pkg+"SettingsActivity.java"), diag=read(pkg+"DiagActivity.java"),
               nav=read(pkg+"AppNav.java"), player=read(pkg+"PlayerActivity.java"),
               theme=read(pkg+"Theme.java"), live=read(pkg+"LiveActivity.java"),
               browse=read(pkg+"BrowseActivity.java");
        check("settings full grid gold ring icon", set.contains("Theme.GOLD")&&set.contains("GoldenRingView")&&set.contains("setBackground(null)")&&set.contains("int cols = gridCols")&&set.contains("rowView"));
        check("settings no account cell", !set.contains("AccountActivity.class")&&set.contains("m_kidspin"));
        check("real version not hardcoded", set.contains("versionName")&&!set.contains("Layali 1.15"));
        check("diag merged telemetry", diag.contains("set_telemetry")&&diag.contains("set_telemetry_send_now")&&diag.contains("telemetryLastLine"));
        check("player uses subsize", player.contains("SettingsPolicy.subtitleDp"));
        check("rail clean", nav.contains("TAB_HOME")&&nav.contains("ic_nav_settings")&&nav.contains("AccountActivity.class"));
        check("subsproxy adjustable in settings", set.contains("\"subsproxy\"")
                && set.contains("v_proxy_first") && set.contains("v_keys_first")
                && read(pkg+"SubsHub.java").contains("SubsProxyClient.mode()")
                && read(pkg+"SubsProxyClient.java").contains("api.elgoleadevl.com/layali/subs"));
        check("version 1.152/153", read("version.properties").contains("versionName=1.152")
                && read("version.properties").contains("versionCode=153"));
        check("cat quran first variants", CategoryOrderPolicy.rank("Quran")==0&&CategoryOrderPolicy.rank("القرآن الكريم")==0&&CategoryOrderPolicy.rank("قران")==0&&CategoryOrderPolicy.rank("QURAN TV")==0);
        check("cat nature after quran", CategoryOrderPolicy.rank("Nature")==5&&CategoryOrderPolicy.rank("الطبيعة والمناظر")==5&&CategoryOrderPolicy.rank("Landscapes")==5);
        check("cat bein sports variants", CategoryOrderPolicy.rank("beIN SPORTS")==10&&CategoryOrderPolicy.rank("Bein Sport HD")==10&&CategoryOrderPolicy.rank("بين سبورت")==10&&CategoryOrderPolicy.rank("BEIN Sports Arabic")==10);
        check("cat bein ent variants", CategoryOrderPolicy.rank("beIN Entertainment")==20&&CategoryOrderPolicy.rank("بين انترتينمنت")==20&&CategoryOrderPolicy.rank("beIN Series")==20);
        check("cat arab algerian", CategoryOrderPolicy.rank("Algerian Channels")==30&&CategoryOrderPolicy.rank("قنوات الجزائر")==30&&CategoryOrderPolicy.rank("Arabic")==30&&CategoryOrderPolicy.rank("عربي")==30);
        check("cat rest", CategoryOrderPolicy.rank("France")==40&&CategoryOrderPolicy.rank("Kids")==40&&CategoryOrderPolicy.rank("Romania")==40&&CategoryOrderPolicy.rank("Oman")==30);
        java.util.List<String> in=java.util.Arrays.asList("France","Arabic","beIN Entertainment","Kids","بين سبورت","Algeria","القرآن الكريم");
        java.util.List<String> out=CategoryOrderPolicy.order(in,null);
        check("cat order + none hidden", out.size()==7&&out.get(0).equals("القرآن الكريم")&&out.get(1).equals("بين سبورت")&&out.get(2).equals("beIN Entertainment")&&(out.get(3).equals("Arabic")||out.get(3).equals("Algeria"))&&out.contains("France")&&out.contains("Kids"));
        check("ring clearance inside card", live.contains("card.setPadding(dp(9), dp(6), dp(9), 0)")&&browse.contains("card.setPadding(dp(9), dp(9), dp(9), 0)")&&live.contains("plate.setClipToPadding(false)"));
        check("3d lift replaces ring", theme.contains("3D lift")&&theme.contains("translationZ"));
        check("no settings icon in tv top bar", !nav.contains("addSection(a, st, bar, R.string.btn_settings"));
        check("diagnostics pinned first, one entry", set.indexOf("R.string.set_diag,")>0&&set.indexOf("R.string.set_diag,")<set.indexOf("R.string.m_quality,")&&set.split("R.string.set_diag,",-1).length==2);
        check("grid model 27 + preserved", set.contains("m_quality")&&set.contains("m_catorder")&&set.contains("m_reset")&&set.contains("set_buffer")&&set.contains("set_display_ui"));
        check("no standalone add-source in settings", !set.contains("m_addsource")&&!set.contains("SourceActivity.class"));
        int iAbout=set.indexOf("R.string.set_about,"), iReset=set.indexOf("R.string.m_reset,"), iUpd=set.indexOf("R.string.set_update_check,");
        check("about/reset/update at very end", iAbout>0&&iAbout<iReset&&iReset<iUpd&&set.indexOf("out.add(disp);")<iAbout);
        check("compose proof page + rollback switch", set.contains("composeui")&&set.contains("renderCompose")&&set.contains("SettingsComposeKt"));
        check("compose screen shares cells", read(pkg+"settings/SettingsCompose.kt").contains("DesignTokens")&&read(pkg+"settings/SettingsCompose.kt").contains("SettingsActivity.Cell"));
        String store=read(pkg+"StoreSettings.java"), comp=read(pkg+"settings/SettingsCompose.kt");
        check("toggle single prefs apply", store.contains("putInt(\"sync_dirty\", 1).apply()"));
        check("no global compose refresh", !comp.contains("refresh++")&&comp.contains("mutableStateOf(valueText(cell))"));
        check("toggle timing logged", set.contains("toggleMs="));
        // TV Compose focus bridge (audit 2026-12-24): AppNav must not
        // steal UP/BACK from the Compose page; indicator dies with
        // container focus; back pill carries no gold fill.
        check("compose tv bridge in appnav", nav.contains("composeTvActive()")
                && nav.contains("composeUpExitsToBar()"));
        check("compose bridge reports focus", set.contains("composeHasFocus")
                && comp.contains("onFocusChange"));
        check("compose indicator gated on container focus",
                comp.contains("containerFocused && focused == idx")
                && comp.contains("containerFocused && focused == cells.size"));
        check("compose back pill no gold fill",
                !comp.contains("if (isFocused) Color(DesignTokens.GOLD) else Color(DesignTokens.SURFACE)")
                && !comp.contains("ON_GOLD"));
        String sources=read(pkg+"SourcesActivity.java");
        check("sources list arrow exits", sources.contains("towardForm")
                && sources.contains("focusForm()")
                && sources.contains("searchField.requestFocus()"));
        System.out.println("SettingsTest: "+pass+" passed, "+fail+" failed");
        if(fail>0) System.exit(1);
    }
}
