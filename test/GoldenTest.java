package dev.layali.tv;
import java.nio.file.*;
import java.nio.charset.StandardCharsets;
/** Unified golden accent + selected-category-stays-gold (owner 2026-12-15). */
public class GoldenTest {
    static int pass, fail;
    static void check(String n, boolean ok){ if(ok)pass++; else {fail++; System.out.println("FAIL: "+n);} }
    static String read(String rel){ try{ String s=new String(Files.readAllBytes(Paths.get(rel)),StandardCharsets.UTF_8); return s+layers(rel); }catch(Exception e){return "";} }
    static String layers(String rel){ String s=""; for(String b:new String[]{"HomeActivity","PlayerActivity"}){ if(rel.endsWith("/"+b+".java")||rel.endsWith("\\"+b+".java")||rel.equals(b+".java")){ String base=rel.substring(0,rel.length()-(b+".java").length()); for(int i=1;i<=4;i++){ try{ java.nio.file.Path q=Paths.get(base+b+"Layer"+i+".java"); if(Files.exists(q)) s+=new String(Files.readAllBytes(q),StandardCharsets.UTF_8);}catch(Exception e){} } } } return s; }
    public static void main(String[] a){
        String pkg="app/src/main/java/dev/layali/tv/";
        String theme=read(pkg+"Theme.java"), tokens=read(pkg+"design/DesignTokens.java"), nav=read(pkg+"AppNav.java"),
               browse=read(pkg+"BrowseActivity.java"), player=read(pkg+"PlayerActivity.java");
        check("one gold hex", tokens.contains("GOLD = 0xFFD6A52C")
                && theme.contains("ACCENT = GOLD") && theme.contains("ACCENT_SOFT = GOLD")
                && !theme.contains("0xFFFFD964"));
        check("focus 150ms scale 1.06", tokens.contains("FOCUS_MS = 150")
                && tokens.contains("FOCUS_SCALE = 1.06f")
                && !theme.contains("setDuration(100)") && !theme.contains("scaleX(1.15f)"));
        check("selected gold survives blur", theme.contains("tv.getCurrentTextColor() == GOLD")
                && theme.contains("never restore"));
        check("selection cancels colour anim", theme.contains("cancelTextAnim(t);")
                && theme.contains("animateTextColor"));
        check("chip active is gold", theme.contains("t.setTextColor(active ? GOLD : TEXT)"));
        check("top bar current gold, focus white", nav.contains("on ? Theme.ACCENT")
                && theme.contains("current ? ACCENT : TEXT"));
        check("page title gold", browse.contains("Theme.ACCENT_SOFT, true"));
        check("player symbol gold focus 150ms", player.contains("has ? Theme.ACCENT : Color.WHITE")
                && player.contains("Theme.FOCUS_MS") && !player.contains("1.18f"));
        check("no fill frame glow on focus", theme.contains("view.setBackground(null)")
                && !theme.contains("RADIAL_GRADIENT"));
        check("version 1.135/136", read("version.properties").contains("versionName=1.135")
                && read("version.properties").contains("versionCode=136"));
        System.out.println("GoldenTest: "+pass+" passed, "+fail+" failed");
        if(fail>0) System.exit(1);
    }
}

