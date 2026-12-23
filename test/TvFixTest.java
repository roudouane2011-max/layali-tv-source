package dev.layali.tv;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.util.Arrays;
import java.util.List;

/**
 * TV field-fix fixtures (2026-12-15): persistent artwork cache policy,
 * focus-overflow geometry, and source gates for the clip/caller-runs defects.
 */
public class TvFixTest {
    static int pass, fail;

    static void check(String what, boolean ok) {
        if (ok) pass++;
        else { fail++; System.out.println("FAIL: " + what); }
    }

    static String read(String rel) {
        try {
            String s = new String(Files.readAllBytes(Paths.get(rel)), StandardCharsets.UTF_8);
            for (String b : new String[]{"HomeActivity","PlayerActivity"})
                if (rel.endsWith(b + ".java")) {
                    String base = rel.substring(0, rel.length() - (b + ".java").length());
                    for (int i = 1; i <= 4; i++) {
                        java.nio.file.Path q = Paths.get(base + b + "Layer" + i + ".java");
                        if (Files.exists(q)) s += new String(Files.readAllBytes(q), StandardCharsets.UTF_8);
                    }
                }
            return s;
        } catch (Exception e) {
            return "";
        }
    }

    public static void main(String[] a) {
        // --- disk cache file names: stable across restart, URL never in name
        String key = "http://example.com/logo.png#256x256";
        check("cache name stable", ImageCachePolicy.fileNameFor(key)
                .equals(ImageCachePolicy.fileNameFor(key)));
        check("cache name hides url", !ImageCachePolicy.fileNameFor(key).contains("example"));
        check("different size bucket different file",
                !ImageCachePolicy.fileNameFor(key)
                        .equals(ImageCachePolicy.fileNameFor("http://example.com/logo.png#512x512")));

        // --- decode bounds: downsample, never below requested, never full-size
        check("poster 1000x1500 to card", ImageCachePolicy.sampleSize(1000, 1500, 300, 450) == 2);
        check("logo 512 to icon", ImageCachePolicy.sampleSize(512, 512, 128, 128) == 4);
        check("small image untouched", ImageCachePolicy.sampleSize(100, 100, 128, 128) == 1);
        check("decoded never below request",
                1000 / ImageCachePolicy.sampleSize(1000, 1500, 300, 450) >= 300);

        // --- eviction: under cap = nothing; over cap = oldest first to target
        List<ImageCachePolicy.Entry> small = Arrays.asList(
                new ImageCachePolicy.Entry("a.img", 10, 1),
                new ImageCachePolicy.Entry("b.img", 10, 2));
        check("under cap no eviction",
                ImageCachePolicy.evictionPlan(small, 100, 90, "b.img").isEmpty());
        List<ImageCachePolicy.Entry> big = Arrays.asList(
                new ImageCachePolicy.Entry("old.img", 60, 1),
                new ImageCachePolicy.Entry("mid.img", 60, 2),
                new ImageCachePolicy.Entry("new.img", 60, 3));
        List<String> plan = ImageCachePolicy.evictionPlan(big, 100, 90, "new.img");
        check("evicts oldest first", plan.size() == 2
                && plan.get(0).equals("old.img") && plan.get(1).equals("mid.img"));
        check("just-written never evicted", !plan.contains("new.img"));

        // --- focus geometry: reserved headroom absorbs the 1.06 zoom
        // Browse grid: top padding 14dp + item margin 6dp; card ~305dp tall.
        check("browse headroom covers focus zoom",
                ImageCachePolicy.headroomCovers(20, 305, 1.06f));
        // Search rail: hsv top padding 10dp; card ~275dp tall.
        check("search headroom covers focus zoom",
                ImageCachePolicy.headroomCovers(10, 275, 1.06f));
        check("no scale no overflow", ImageCachePolicy.focusOverflowPx(300, 1f) == 0);

        // --- source gates: the defects cannot quietly return
        String pkg = "app/src/main/java/dev/layali/tv/";
        String loader = read(pkg + "ImageLoader.java");
        check("loader has disk cache", loader.contains("getCacheDir()")
                && loader.contains("\"artwork\""));
        check("loader never runs on caller thread", !loader.contains("CallerRunsPolicy"));
        check("loader dedupes in-flight", loader.contains("IN_FLIGHT"));
        for (String screen : new String[]{"BrowseActivity.java", "HomeActivity.java",
                "LiveActivity.java", "SearchActivity.java", "SourcesActivity.java"}) {
            String s = read(pkg + screen);
            check(screen + " clips scroll containers",
                    s.contains("clipToBounds") && !s.contains("noClip(grid)")
                            && !s.contains("noClip(hs)") && !s.contains("noClip(hsv)"));
        }
        check("version bumped", read("version.properties")
                .contains("versionCode=116"));
        String entry = read(pkg + "EntryActivity.java");
        check("splash animated full screen, no spinner", entry.contains("new SplashView(this)")
                && entry.contains("root.addView(splashView, new FrameLayout.LayoutParams(MATCH, MATCH))")
                && !entry.contains("ProgressBar"));
        check("splash theme wired", read("app/src/main/AndroidManifest.xml")
                .contains("@style/SplashTheme"));
        // Window background must never stretch the square icon full-screen
        // (2026-12-15 field defect: oval crescent/stars, no wordmark).
        String splashBg = read("app/src/main/res/drawable/splash_bg.xml");
        check("splash bg plain colour, no fill stretch",
                !splashBg.contains("fill_horizontal") && !splashBg.contains("fill_vertical")
                        && !splashBg.contains("ic_launcher"));
        check("android12 splash api", read("app/src/main/res/values-v31/themes.xml")
                .contains("windowSplashScreenAnimatedIcon"));
        // Owner identity (2026-12-20): solid cinematic black, no image background.
        check("identity background wired", read(pkg + "Theme.java")
                .contains("new ColorDrawable(BG)") && !read(pkg + "Theme.java")
                .contains("CoverDrawable"));
        check("top bar transparent over one background", read(pkg + "AppNav.java")
                .contains("bar.setBackground(null)")
                && read(pkg + "AppNav.java").contains("content.setBackground(null)"));
        check("refresh icon top beside search, lavender search icon", read(pkg + "HomeActivity.java")
                .contains("R.drawable.ic_refresh") && read(pkg + "HomeActivity.java")
                .contains("searchIcon.setTint(Theme.BRAND_SOFT)")
                && !read(pkg + "HomeActivity.java").contains("refreshBtn"));
        check("splash literal design", read(pkg + "SplashView.java")
                .contains("0xFF0D0D0F") && read(pkg + "SplashView.java")
                .contains("0xFF050505") && read(pkg + "SplashView.java")
                .contains("Loading streams"));
        check("splash fade transition", entry.contains("R.anim.splash_fade_in"));

        // --- rail focus transition table
        check("rail down stays on rail", RailFocusPolicy.transition(
                RailFocusPolicy.Zone.RAIL, RailFocusPolicy.Key.DOWN, false, true)
                == RailFocusPolicy.Action.RAIL_NEXT);
        check("rail up stays on rail", RailFocusPolicy.transition(
                RailFocusPolicy.Zone.RAIL, RailFocusPolicy.Key.UP, false, false)
                == RailFocusPolicy.Action.RAIL_PREV);
        check("rail right enters content", RailFocusPolicy.transition(
                RailFocusPolicy.Zone.RAIL, RailFocusPolicy.Key.RIGHT, false, false)
                == RailFocusPolicy.Action.ENTER_CONTENT);
        check("rail ok on active enters", RailFocusPolicy.transition(
                RailFocusPolicy.Zone.RAIL, RailFocusPolicy.Key.OK, false, true)
                == RailFocusPolicy.Action.ENTER_CONTENT);
        check("rail ok on other switches", RailFocusPolicy.transition(
                RailFocusPolicy.Zone.RAIL, RailFocusPolicy.Key.OK, false, false)
                == RailFocusPolicy.Action.SWITCH_SECTION);
        check("rail left stays", RailFocusPolicy.transition(
                RailFocusPolicy.Zone.RAIL, RailFocusPolicy.Key.LEFT, false, true)
                == RailFocusPolicy.Action.STAY);
        check("content left first column returns", RailFocusPolicy.transition(
                RailFocusPolicy.Zone.CONTENT, RailFocusPolicy.Key.LEFT, false, true)
                == RailFocusPolicy.Action.RETURN_TO_RAIL);
        check("content left with neighbour moves", RailFocusPolicy.transition(
                RailFocusPolicy.Zone.CONTENT, RailFocusPolicy.Key.LEFT, true, true)
                == RailFocusPolicy.Action.DEFAULT);
        check("content back returns to rail", RailFocusPolicy.transition(
                RailFocusPolicy.Zone.CONTENT, RailFocusPolicy.Key.BACK, true, true)
                == RailFocusPolicy.Action.RETURN_TO_RAIL);
        check("rail back exits default", RailFocusPolicy.transition(
                RailFocusPolicy.Zone.RAIL, RailFocusPolicy.Key.BACK, false, true)
                == RailFocusPolicy.Action.DEFAULT);
        check("appnav installs top bar focus", read(pkg + "AppNav.java")
                .contains("installTopBarFocus"));

        // --- logo fit: never crop a logo, bounds inside card
        check("wide logo in live tile contained", !LogoFitPolicy.mayCrop(800, 200, 320, 180));
        check("square logo contained", !LogoFitPolicy.mayCrop(512, 512, 320, 180));
        check("tall logo in live tile contained", !LogoFitPolicy.mayCrop(200, 800, 320, 180));
        check("portrait poster in poster tile may crop", LogoFitPolicy.mayCrop(500, 750, 140, 210));
        check("wide art in poster tile contained", !LogoFitPolicy.mayCrop(800, 450, 140, 210));
        int[] wide = LogoFitPolicy.containedSize(800, 200, 320, 180, 12);
        check("wide contained bounds", wide[0] <= 296 && wide[1] <= 156);
        int[] tall = LogoFitPolicy.containedSize(200, 800, 320, 180, 12);
        check("tall contained bounds", tall[0] <= 296 && tall[1] <= 156);
        int[] square = LogoFitPolicy.containedSize(512, 512, 150, 225, 12);
        check("square contained bounds", square[0] <= 126 && square[1] <= 201);
        check("channelart uses logo policy", read(pkg + "ChannelArt.java")
                .contains("LogoFitPolicy.mayCrop"));

        System.out.println("TvFixTest: " + pass + " passed, " + fail + " failed");
        if (fail > 0) System.exit(1);
    }
}

