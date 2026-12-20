package dev.layali.tv;
import java.nio.file.*;
import java.nio.charset.StandardCharsets;
/** Black-gold identity gate (owner 2026-12-17: اعتمد الهويه كلها). */
public class IdentityTest {
    static int pass, fail;
    static void check(String n, boolean ok){ if(ok)pass++; else {fail++; System.out.println("FAIL: "+n);} }
    static String read(String rel){ try{return new String(Files.readAllBytes(Paths.get(rel)),StandardCharsets.UTF_8);}catch(Exception e){return "";} }
    public static void main(String[] a) throws Exception {
        String pkg="app/src/main/java/dev/layali/tv/";
        String theme=read(pkg+"Theme.java"), splash=read(pkg+"SplashView.java");
        check("bg black 08090D", theme.contains("BG = 0xFF08090D"));
        check("gold D6A52C one hex", theme.contains("GOLD = 0xFFD6A52C") && theme.contains("BRAND = 0xFFD6A52C"));
        check("surface elevated 171717", theme.contains("BG_ELEVATED = 0xFF171717"));
        check("splash live bar model fractions", splash.contains("0.813f") && splash.contains("0.432f"));
        check("splash label order model", splash.contains("Loading streams"));
        check("colors xml black", read("app/src/main/res/values/colors.xml").contains("#08090D"));
        // No explicit purple brand hex anywhere in app code.
        String[] banned={"1D0321","180324","3B0B3E","4A154E","C4B5FD","8B5CF6","6D28D9","C084FC","A855F7","F5C518"};
        boolean clean=true;
        try (java.util.stream.Stream<Path> st=Files.walk(Paths.get("app/src/main/java"))) {
            for (Path pth : (Iterable<Path>)st.filter(p->p.toString().endsWith(".java"))::iterator) {
                String s=new String(Files.readAllBytes(pth),StandardCharsets.UTF_8);
                for (String b: banned) if (s.contains(b)) { clean=false; System.out.println("PURPLE "+b+" in "+pth); }
            }
        }
        check("no purple brand hex in code", clean);
        check("typographic name tile", read(pkg+"ChannelArt.java").contains("showNameTile")
                && read(pkg+"ChannelArt.java").contains("unclear logo: name tile instead"));
        check("no title under poster browse", !read(pkg+"BrowseActivity.java").contains("card.addView(name"));
        check("progress flush poster bottom", read(pkg+"HomeActivity.java").contains("flush with the poster's bottom edge"));
        check("cinematic stadium", read(pkg+"StadiumSceneView.java").contains("Cinematic night stadium"));
        check("phone hero full screen", read(pkg+"HeroCarousel.java").contains("Phone Hero full screen"));
        check("watched leaves hero", read(pkg+"HomeActivity.java").contains("candidates.removeIf(HeroCarousel::isWatched)"));
        check("hero movies series only", read(pkg+"BrowseActivity.java").contains("boolean vodMode"));
        check("one visible row home", read(pkg+"HomeActivity.java").contains("One visible row"));
        check("wide match card", read(pkg+"HomeActivity.java").contains("wide match card"));
        check("3d focus no ring", theme.contains("3D lift") && theme.contains("translationZ"));
        check("smaller posters columns", read(pkg+"UiAdaptive.java").contains("/ 96"));
        check("continue poster bounds", read(pkg+"HomeActivity.java").contains("plate IS the poster bounds"));
        check("selected detail hero upper", read(pkg+"HomeActivity.java").contains("showSelectedDetail"));
        check("match chips survive republish", read(pkg+"Catalog.java").contains("lastProgressivePublishMs"));
        check("version 1.93/93", read("app/src/main/AndroidManifest.xml").contains("versionName=\"1.93\"")
                && read("app/src/main/AndroidManifest.xml").contains("versionCode=\"94\""));
        System.out.println("IdentityTest: "+pass+" passed, "+fail+" failed");
        if(fail>0) System.exit(1);
    }
}
