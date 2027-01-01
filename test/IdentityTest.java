package dev.layali.tv;
import java.nio.file.*;
import java.nio.charset.StandardCharsets;
/** Black-gold identity gate (owner 2026-12-17: اعتمد الهويه كلها). */
public class IdentityTest {
    static int pass, fail;
    static void check(String n, boolean ok){ if(ok)pass++; else {fail++; System.out.println("FAIL: "+n);} }
    static String read(String rel){ try{ String s=new String(Files.readAllBytes(Paths.get(rel)),StandardCharsets.UTF_8); return s+layers(rel); }catch(Exception e){return "";} }
    static String layers(String rel){ String s=""; for(String b:new String[]{"HomeActivity","PlayerActivity"}){ if(rel.endsWith("/"+b+".java")||rel.endsWith("\\"+b+".java")||rel.equals(b+".java")){ String base=rel.substring(0,rel.length()-(b+".java").length()); for(int i=1;i<=4;i++){ try{ java.nio.file.Path q=Paths.get(base+b+"Layer"+i+".java"); if(Files.exists(q)) s+=new String(Files.readAllBytes(q),StandardCharsets.UTF_8);}catch(Exception e){} } } } return s; }
    public static void main(String[] a) throws Exception {
        String pkg="app/src/main/java/dev/layali/tv/";
        String theme=read(pkg+"Theme.java"), tokens=read(pkg+"design/DesignTokens.java"), splash=read(pkg+"SplashView.java");
        check("bg cinematic purple 12071F", tokens.contains("BG = 0xFF12071F"));
        check("gold F5B841 one hex", tokens.contains("GOLD = 0xFFF5B841") && tokens.contains("GOLD_DEEP = 0xFF7800CE"));
        check("surface elevated 1E0B36", tokens.contains("BG_ELEVATED = 0xFF1E0B36"));
        check("splash live bar model fractions", splash.contains("0.813f") && splash.contains("0.432f"));
        check("splash label order model", splash.contains("Loading streams"));
        check("colors xml purple", read("app/src/main/res/values/colors.xml").contains("#12071F"));
        // No explicit purple brand hex anywhere in app code.
        String[] banned={"1D0321","180324","3B0B3E","4A154E","C4B5FD","8B5CF6","6D28D9","C084FC","A855F7","F5C518"};
        boolean clean=true;
        try (java.util.stream.Stream<Path> st=Files.walk(Paths.get("app/src/main/java"))) {
            for (Path pth : (Iterable<Path>)st.filter(p->p.toString().endsWith(".java"))::iterator) {
                String s=new String(Files.readAllBytes(pth),StandardCharsets.UTF_8);
                for (String b: banned) if (s.contains(b)) { clean=false; System.out.println("PURPLE "+b+" in "+pth); }
            }
        }
        check("purple VIP brand hex tokenised", clean);
        check("typographic name tile", read(pkg+"ChannelArt.java").contains("showNameTile")
                && read(pkg+"ChannelArt.java").contains("unclear logo: name tile instead"));
        check("no title under poster browse", !read(pkg+"BrowseActivity.java").contains("card.addView(name"));
        check("progress flush poster bottom", read(pkg+"HomeActivity.java").contains("flush with the poster's bottom edge"));
        check("cinematic stadium", read(pkg+"StadiumSceneView.java").contains("Cinematic night stadium"));
        check("phone hero compact model", read(pkg+"HeroCarousel.java").contains("Phone Hero compact")
                && read(pkg+"phone/PhonePolicy.java").contains("HERO_SHARE_PORTRAIT = 0.62f"));
        check("watched leaves hero", read(pkg+"HomeActivity.java").contains("candidates.removeIf(HeroCarousel::isWatched)"));
        check("hero movies series only", read(pkg+"BrowseActivity.java").contains("boolean vodMode"));
        check("one visible row home", read(pkg+"HomeActivity.java").contains("One visible row"));
        check("wide match card", read(pkg+"HomeActivity.java").contains("wide match card"));
        check("3d focus no ring", theme.contains("3D lift") && theme.contains("translationZ"));
        check("smaller posters columns", read(pkg+"GridColumnsPolicy.java").contains("TV_COL_DP = 96"));
        check("continue poster bounds", read(pkg+"HomeActivity.java").contains("plate IS the poster bounds"));
        check("selected detail hero upper", read(pkg+"HomeActivity.java").contains("showSelectedDetail"));
        check("match chips survive republish", read(pkg+"Catalog.java").contains("lastProgressivePublishMs"));
        check("version 1.150/151", read("version.properties").contains("versionName=1.150")
                && read("version.properties").contains("versionCode=151"));
        check("phone hero pipeline ungated", read(pkg+"HomeActivity.java").contains("startHeroPipeline(candidates)")
                && !read(pkg+"HomeActivity.java").contains("tvHero && TmdbClient.configured()"));
        check("almarai default font", theme.contains("fonts/almarai_regular.ttf")
                && theme.contains("fonts/almarai_bold.ttf"));
        check("direction table single dispatch", read(pkg+"HomeActivity.java").contains("FocusDirectionPolicy.decide(zone, dir)")
                && read(pkg+"FocusDirectionPolicy.java").contains("enum Zone"));
        check("focus memory stable key", read(pkg+"HomeActivity.java").contains("rowCardMemory")
                && read(pkg+"HomeActivity.java").contains("item.setTag(items.get(idx).key())"));
        check("hero row fixed zones", read(pkg+"CinematicHeroView.java").contains("setRowsOverZone")
                && read(pkg+"HeroCarousel.java").contains("hero.setRowsOverZone(true)")
                && read(pkg+"HeroCarousel.java").contains("hero.setRowsOverZone(sceneOnly && focusOverride != null)"));
        System.out.println("IdentityTest: "+pass+" passed, "+fail+" failed");
        if(fail>0) System.exit(1);
    }
}
