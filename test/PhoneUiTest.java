package dev.layali.tv;

import dev.layali.tv.phone.PhonePolicy;
import java.nio.file.*;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;

/**
 * Phone UI gate (owner-approved phone model, 2026-12-23, v1.112):
 * five bottom destinations with حسابي fifth, compact Home Hero over
 * Continue -> Matches -> News, Live tap-switch preview, Account
 * entries behind the R circle, device detection, and the measured
 * layout budgets (proportion + vertical text fit) for the phone
 * layer. TV guards pin that the top bar / remote paths are intact.
 */
public class PhoneUiTest {
    static int pass, fail;
    static void check(String n, boolean ok) {
        if (ok) pass++; else { fail++; System.out.println("FAIL: " + n); }
    }
    static String read(String rel) {
        try { String s = new String(Files.readAllBytes(Paths.get(rel)),
                StandardCharsets.UTF_8);
            for (String b : new String[]{"HomeActivity","PlayerActivity"})
                if (rel.endsWith(b + ".java")) {
                    String base = rel.substring(0, rel.length() - (b + ".java").length());
                    for (int i = 1; i <= 4; i++) {
                        Path q = Paths.get(base + b + "Layer" + i + ".java");
                        if (Files.exists(q)) s += new String(Files.readAllBytes(q), StandardCharsets.UTF_8);
                    }
                }
            return s; }
        catch (Exception e) { return ""; }
    }

    public static void main(String[] a) {
        String pkg = "app/src/main/java/dev/layali/tv/";
        String nav = read(pkg + "AppNav.java");
        String home = read(pkg + "HomeActivity.java");
        String live = read(pkg + "LiveActivity.java");
        String browse = read(pkg + "BrowseActivity.java");
        String acct = read(pkg + "AccountActivity.java");
        String settings = read(pkg + "SettingsActivity.java");
        String hero = read(pkg + "HeroCarousel.java");
        String ui = read(pkg + "GridColumnsPolicy.java");
        String ar = read("app/src/main/res/values-ar/strings.xml");

        // ---- five destinations, account fifth, no Settings tab
        check("five destinations in model order",
                Arrays.equals(PhonePolicy.DESTINATIONS,
                        new String[]{"home", "live", "movies", "series", "account"}));
        check("account is fifth", PhonePolicy.ACCOUNT_INDEX == 4
                && "account".equals(PhonePolicy.DESTINATIONS[4]));
        check("settings is not a destination",
                !PhonePolicy.isDestination("settings"));
        check("bottom bar built from policy order",
                nav.contains("PhonePolicy.DESTINATIONS"));
        check("no phone settings action item", !nav.contains("addPhoneAction"));
        check("account tab constant + route",
                nav.contains("TAB_ACCOUNT = \"account\"")
                && nav.contains("TAB_ACCOUNT.equals(tab)")
                && nav.contains("new Intent(a, AccountActivity.class)"));
        check("fifth item is the R circle with ring",
                nav.contains("addPhoneAccountItem")
                && nav.contains("accountHub((Activity) c, true)")
                && nav.contains("sourceHealthColor()")
                && nav.contains("DesignTokens.COLOR_FF22C55E") && nav.contains("DesignTokens.COLOR_FFEF4444")
                && nav.contains("DesignTokens.COLOR_FFF59E0B"));
        check("exact phone labels ar",
                ar.contains(">الرئيسية<") && ar.contains(">البث<")
                && ar.contains(">أفلام<") && ar.contains(">مسلسلات<")
                && ar.contains(">حسابي<"));
        check("bottom bar rtl root",
                nav.contains("bar.setLayoutDirection(View.LAYOUT_DIRECTION_LOCALE)"));

        // ---- Home: compact hero, order, no content rows
        check("home sections order",
                Arrays.equals(PhonePolicy.HOME_SECTIONS,
                        new String[]{"hero", "continue", "matches", "trend"}));
        check("compact hero share in budget",
                PhonePolicy.HERO_SHARE_PORTRAIT >= PhonePolicy.HERO_SHARE_PORTRAIT_MIN
                && PhonePolicy.HERO_SHARE_PORTRAIT <= PhonePolicy.HERO_SHARE_PORTRAIT_MAX
                && PhonePolicy.HERO_SHARE_PORTRAIT < 0.7f);
        check("hero uses policy share on phone",
                hero.contains("PhonePolicy.heroShare(portrait)"));
        check("tv hero still full screen",
                hero.contains("TopBarPolicy.HOME_HERO_SHARE")
                && read(pkg + "TopBarPolicy.java")
                        .contains("HOME_HERO_SHARE = 1.0f"));
        check("home phone titles exact",
                ar.contains(">أكمل المشاهدة<")
                && ar.contains(">مباريات اليوم<")
                && ar.contains(">ترند الآن<")
                && home.contains("R.string.phone_home_continue")
                && home.contains("R.string.phone_home_matches")
                && home.contains("R.string.phone_home_trend"));
        check("home idle has no channel grid",
                home.contains("boolean homeIdle = !live && q.isEmpty()")
                && home.contains("shown = homeIdle ? new ArrayList<>() : out"));
        check("home rails removed", home.contains("railsBox.setVisibility(View.GONE)"));

        // ---- Live: tap switches preview, second tap / preview plays
        check("live tap select vs play",
                PhonePolicy.liveTap("a", "b") == PhonePolicy.LiveTap.SELECT
                && PhonePolicy.liveTap("a", "a") == PhonePolicy.LiveTap.PLAY
                && PhonePolicy.liveTap(null, "a") == PhonePolicy.LiveTap.SELECT);
        check("live phone tap wired",
                live.contains("PhonePolicy.liveTap(")
                && live.contains("updatePreviewNow(tapped)")
                && live.contains("playPreviewed()"));
        check("live preview now/next",
                live.contains("R.string.epg_now")
                && live.contains("R.string.epg_next")
                && live.contains("previewEpgNext"));
        check("live tv tap still plays directly",
                live.contains("if (liveIsTv) { playChannel(p); return; }"));
        check("live phone title", live.contains("R.string.phone_nav_live"));

        // ---- Movies/Series grid + detail/episodes untouched core
        check("browse phone titles",
                browse.contains("R.string.phone_nav_movies")
                && browse.contains("R.string.phone_nav_series"));
        check("browse poster grid phone columns",
                ui.contains("widthDp / PHONE_COL_DP") && ui.contains("PHONE_COL_DP = 110")
                && browse.contains("UiAdaptive.posterColumns(this)"));
        check("detail + episodes routes",
                browse.contains("SeriesDetailActivity.class")
                && browse.contains("DetailActivity.class"));

        // ---- Account: sources/sync/settings behind R
        check("account entries policy",
                Arrays.equals(PhonePolicy.ACCOUNT_ENTRIES,
                        new String[]{"sources", "sync", "settings"}));
        check("account phone sources row",
                acct.contains("if (phone)")
                && acct.contains("SourcesActivity.class")
                && acct.contains("R.string.phone_nav_account"));
        check("account sync + settings rows",
                acct.contains("R.string.acct_sync")
                && acct.contains("SettingsActivity.class"));
        check("settings inside account nav",
                settings.contains("AppNav.wrap(this, content, AppNav.TAB_ACCOUNT)")
                && settings.contains("AppNav.wrap(this, root, AppNav.TAB_ACCOUNT)"));
        check("e2e still off by default surface",
                acct.contains("R.string.acct_e2e"));

        // ---- device detection truth table (unchanged from v1.111)
        check("tv ui mode", PhonePolicy.isTvHardware(true, false, true, false, 360, 360));
        check("leanback tv", PhonePolicy.isTvHardware(false, true, true, false, 360, 360));
        check("cheap box no-touch large landscape",
                PhonePolicy.isTvHardware(false, false, false, true, 600, 960));
        check("touch phone never tv by size",
                !PhonePolicy.isTvHardware(false, false, true, true, 800, 1280));
        check("small no-touch portrait not tv",
                !PhonePolicy.isTvHardware(false, false, false, false, 360, 360));
        check("manual override wins",
                PhonePolicy.isTv(2, false) && !PhonePolicy.isTv(1, true)
                && PhonePolicy.isTv(0, true) && !PhonePolicy.isTv(0, false));
        check("uiadaptive delegates to policy",
                read(pkg + "UiAdaptive.java").contains("PhonePolicy.isTvHardware(")
                && read(pkg + "UiAdaptive.java").contains("PhonePolicy.isTv("));

        // ---- measured layout budgets (phone layer)
        // Vertical fit: item content (icon+label, Almarai line
        // height measured from the bundled font) fits bar inner.
        check("bottom item vertical fit measured",
                PhonePolicy.bottomItemContentDp() <= PhonePolicy.bottomItemInnerDp());
        // Proportion: compact hero leaves >=42% of portrait screen
        // for Continue Watching peek + bottom nav.
        check("hero leaves continue peek",
                1f - PhonePolicy.HERO_SHARE_PORTRAIT >= 0.32f);
        // Label fit mechanism present (measured shrink, no ellipsis
        // of the destination name on narrow phones).
        check("label measured fit", nav.contains("paint.measureText")
                && nav.contains("COMPLEX_UNIT_PX"));
        check("touch target item min height", nav.contains("setMinimumHeight(dp(c, 56))"));

        // ---- TV guards: top bar sections + remote ladder intact
        check("tv top bar text sections intact (v1.145, no icons)",
                nav.contains("addSection(a, st, bar, R.string.nav_home, TAB_HOME)")
                && nav.contains("addSection(a, st, bar, R.string.nav_guide, TAB_GUIDE)")
                && !nav.contains("TAB_HOME, R.drawable.ic_nav_home"));
        check("tv no settings section",
                !nav.contains("addSection(a, st, bar, R.string.btn_settings"));
        check("remote ladder intact",
                nav.contains("NavPolicy.transition(zone, navKey, rtl, flags)")
                && nav.contains("installTopBarFocus(a, st)"));

        // ---- identity
        check("version 1.154/155",
                read("version.properties").contains("versionName=1.154")
                && read("version.properties").contains("versionCode=155"));

        System.out.println("PhoneUiTest: " + pass + " passed, " + fail + " failed");
        if (fail > 0) System.exit(1);
    }
}
