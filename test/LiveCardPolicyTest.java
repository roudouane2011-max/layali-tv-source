package dev.layali.tv;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Live card policy (docs/LIVE-UI-REPORT-AR.md, 2026-12-28 repairs).
 *
 * Pins the behaviour LiveActivity used to inline, in two directions:
 *  <ul>
 *    <li>bug-for-bug pins of what the old code did right (so the extraction
 *        renamed no channel and dropped no card);</li>
 *    <li>pins of the defects being fixed (chip counts that ignored
 *        hideUnavailable, search that missed hamza/alef variants, patterns
 *        compiled per bind), so a "cleanup" cannot undo them.</li>
 *  </ul>
 * Pure JVM. Channel is pure, so real objects are used instead of mocks.
 */
public final class LiveCardPolicyTest {
    private static int passed, failed;

    private static void check(String name, boolean ok) {
        if (ok) passed++;
        else { failed++; System.out.println("FAIL: " + name); }
    }

    /** url carries /live/ so kind() resolves to KIND_LIVE without Android. */
    private static Channel live(String name, String group) {
        return new Channel(name, "http://host/live/" + name.hashCode() + "/1.ts", group, "");
    }

    private static final Set<String> NO_FAVS = new HashSet<String>();
    private static final Set<String> EMPTY = new HashSet<String>();

    public static void main(String[] args) {
        // ---------- displayName: exactly the old three passes, compiled once ----------
        check("tags removed",
                "beIN Sports 1".equals(LiveCardPolicy.displayName("beIN Sports 1 HD")));
        check("multiple tags removed",
                "Sky News".equals(LiveCardPolicy.displayName("Sky News FHD ENGLISH")));
        check("parenthesised tail removed",
                "MBC 1".equals(LiveCardPolicy.displayName("MBC 1 (الهند)")));
        check("whitespace collapsed and trimmed",
                "National Geo".equals(LiveCardPolicy.displayName("  National   Geo  ")));
        // Old code fell back to the raw name when the strip emptied it; a channel
        // literally named "HD" must not render as a blank card.
        check("pure tag name keeps its name",
                "HD".equals(LiveCardPolicy.displayName("HD")));
        check("pure parens keep their name",
                "(backup)".equals(LiveCardPolicy.displayName("(backup)")));
        check("null name is empty not crash",
                "".equals(LiveCardPolicy.displayName(null)));
        // "UHD" is a tag of its own; the \b guard means the "HD" inside it can
        // never be eaten alone and leave a stray "Canal U".
        check("UHD removed whole, no stray letter",
                "Canal".equals(LiveCardPolicy.displayName("Canal UHD")));
        check("lowercase tag eaten case-insensitively",
                "Canal".equals(LiveCardPolicy.displayName("Canal hd")));
        check("HD inside a word is not a tag",
                "MHDeep".equals(LiveCardPolicy.displayName("MHDeep")));

        // ---------- numberLabel: the printed number must be the typed one ----------
        check("first card is channel 1", "1".equals(LiveCardPolicy.numberLabel(0)));
        check("index 41 is channel 42", "42".equals(LiveCardPolicy.numberLabel(41)));
        check("negative index does not print 0",
                "1".equals(LiveCardPolicy.numberLabel(-1)));
        check("western digits only",
                LiveCardPolicy.numberLabel(11).equals("12"));

        // ---------- the single predicate: grid and counts cannot disagree ----------
        Channel good = live("News 24", "News");
        Channel dead = live("Dead News", "News");
        Set<String> favKeys = new HashSet<>(Arrays.asList(good.key()));

        check("live channel matches an unfiltered grid",
                LiveCardPolicy.matches(good, "", null, false, true, false, EMPTY, false));
        check("non-live never shows on the live grid",
                !LiveCardPolicy.matches(
                        new Channel("Movie", "http://host/movie/x.mp4", "VOD", ""),
                        "", null, false, false, false, EMPTY, false));
        check("hideBad drops a dead url (StoreSettings default is ON)",
                !LiveCardPolicy.matches(good, "", null, false, true, false, EMPTY, true));
        check("hideBad off keeps it visible",
                LiveCardPolicy.matches(good, "", null, false, false, false, EMPTY, true));
        check("adult verdict excludes",
                !LiveCardPolicy.matches(good, "", null, false, true, true, EMPTY, false));
        check("category narrows",
                LiveCardPolicy.matches(good, "", "News", false, true, false, EMPTY, false)
                        && !LiveCardPolicy.matches(good, "", "Sports", false, true, false, EMPTY, false));
        check("null category means all",
                LiveCardPolicy.matches(good, "", null, false, true, false, EMPTY, false));
        check("favOnly needs the key",
                LiveCardPolicy.matches(good, "", null, true, true, false, favKeys, false)
                        && !LiveCardPolicy.matches(dead, "", null, true, true, false, favKeys, false));
        check("favOnly with a null set hides everything",
                !LiveCardPolicy.matches(good, "", null, true, true, false, null, false));
        check("null channel is not a card",
                !LiveCardPolicy.matches(null, "", null, false, false, false, EMPTY, false));

        // The defect being fixed: a dead channel counted into the sidebar number
        // while the grid hid it. Both paths now honour hideBad.
        check("count honours hideBad",
                !LiveCardPolicy.matchesForCount(good, true, false, true));
        check("count honours adult",
                !LiveCardPolicy.matchesForCount(good, false, true, false));
        check("count ignores category/search narrowing (chip would vanish)",
                LiveCardPolicy.matchesForCount(good, false, false, false));

        // ---------- Arabic search must agree with SearchActivity ----------
        Channel asad = live("قناة الأسد", "افلام");
        check("query is normalized", !"أسد".equals(LiveCardPolicy.query(" أسد ")));
        check("hamza/alef-insensitive match (the P0-4 bug)",
                LiveCardPolicy.matches(asad, LiveCardPolicy.query("اسد"),
                        null, false, false, false, EMPTY, false));
        check("diacritics folded",
                asad.nname().contains(LiveCardPolicy.query("أَسد")));
        check("latin case folded",
                LiveCardPolicy.matches(live("News 24", "News"),
                        LiveCardPolicy.query("news"), null, false, false, false, EMPTY, false));
        check("normalized form is stable across calls",
                asad.nname().equals(asad.nname()));
        check("nname differs from the raw lowercase form",
                !asad.nname().equals(asad.lname));
        check("empty query matches everything",
                LiveCardPolicy.matches(asad, "", null, false, false, false, EMPTY, false));

        // ---------- favourite prefix ----------
        check("star only for favourites",
                LiveCardPolicy.nameWithFav("MBC 1", true).startsWith("\u2605")
                        && !LiveCardPolicy.nameWithFav("MBC 1", false).contains("\u2605"));

        // ---------- subline: order and joining, localization by the caller ----------
        String sub = LiveCardPolicy.subline("News", "Bein", "HD",
                "غير متصل", "غير متاح", true, false);
        check("subline starts with the category", sub.startsWith("News"));
        check("subline names the origin source (P1-9)", sub.contains("Bein"));
        check("subline keeps the quality tag", sub.contains("HD"));
        check("disconnected wins over offline",
                sub.contains("غير متصل") && !sub.contains("غير متاح"));
        check("offline shown when not disconnected",
                LiveCardPolicy.subline("News", "", "", "غير متصل", "غير متاح", false, true)
                        .contains("غير متاح"));
        check("no category renders the placeholder",
                LiveCardPolicy.subline("", "", "", null, null, false, false)
                        .equals(LiveCardPolicy.NO_CATEGORY));
        check("null labels are skipped, no dangling separator",
                !LiveCardPolicy.subline("News", null, null, "x", "y", true, true)
                        .endsWith(LiveCardPolicy.SEP));
        check("disconnected=false omits the label",
                !LiveCardPolicy.subline("News", "", "", "x", "y", false, false).contains("x"));

        // ---------- chips need a category ----------
        check("blank category is not a chip",
                !LiveCardPolicy.hasCategory(live("X", "")));
        check("whitespace-only category is not a chip",
                !LiveCardPolicy.hasCategory(live("X", "   ")));
        check("named category is a chip",
                LiveCardPolicy.hasCategory(good));
        check("null channel is not a chip", !LiveCardPolicy.hasCategory(null));

        check("plain source name unchanged", "Main".equals(LiveCardPolicy.safeOrigin("Main")));
        check("url keeps host:port only",
                "aabb.is:2095".equals(LiveCardPolicy.safeOrigin("http://aabb.is:2095/get.php?username=u1&password=p1")));
        check("credentials in userinfo dropped",
                "h.tv".equals(LiveCardPolicy.safeOrigin("https://user:secret@h.tv/x/y")));
        check("null is empty", "".equals(LiveCardPolicy.safeOrigin(null)));
        check("no password leaks", !LiveCardPolicy.safeOrigin("http://a.tv/get.php?password=p1").contains("p1"));

        // ---- v1.145 flat focus wiring: cards/chips/R, recycle reset
        String live = "", nav = "", theme = "";
        try {
            String pkg = "app/src/main/java/dev/layali/tv/";
            live = new String(Files.readAllBytes(
                    Paths.get(pkg + "LiveActivity.java")), StandardCharsets.UTF_8);
            nav = new String(Files.readAllBytes(
                    Paths.get(pkg + "AppNav.java")), StandardCharsets.UTF_8);
            theme = new String(Files.readAllBytes(
                    Paths.get(pkg + "Theme.java")), StandardCharsets.UTF_8);
        } catch (Exception ignored) {}
        check("live card flat, no zoom transforms",
                live.contains("Theme.resetFlatTransform(v)")
                        && live.contains("Theme.flatFocusBorder")
                        && !live.contains("scaleX(has ?")
                        && !live.contains("translationY(has ?")
                        && !live.contains("setElevation(has ?"));
        check("live chips + R flat",
                live.contains("Theme.focusFxFlat(ci.tv, 22)")
                        && live.contains("Theme.focusFxFlat(accountHub, 16)")
                        && nav.contains("st.liveNoZoom")
                        && nav.contains("Theme.flatFocusBorder(a, 16)"));
        check("flat border is inset inside bounds",
                theme.contains("InsetDrawable")
                        && theme.contains("focusFxFlat"));
        check("recycle reset clears bg/foreground/transform",
                live.contains("onViewRecycled")
                        && live.contains("holder.itemView.setBackground(null)")
                        && live.contains("holder.itemView.setForeground(null)"));

        // v1.153 beIN shelves + identity across sources
        check("bein 4k shelf", LiveCardPolicy.BEIN_4K.equals(
                LiveCardPolicy.beinShelf(new Channel(
                        "beIN Sports 1 4K", "http://x/1.ts", "Sports", ""))));
        check("bein hd shelf", LiveCardPolicy.BEIN_HD.equals(
                LiveCardPolicy.beinShelf(new Channel(
                        "BEIN SPORTS 2 HD", "http://x/2.ts", "beIN", ""))));
        check("bein sd shelf", LiveCardPolicy.BEIN_SD.equals(
                LiveCardPolicy.beinShelf(new Channel(
                        "beIN Sports 3", "http://x/3.ts", "Sports", ""))));
        check("bein entertainment shelf", LiveCardPolicy.BEIN_ENT.equals(
                LiveCardPolicy.beinShelf(new Channel(
                        "beIN Movies 1 HD", "http://x/4.ts", "Movies", ""))));
        check("bein concatenated shelf", LiveCardPolicy.BEIN_HD.equals(
                LiveCardPolicy.beinShelf(new Channel(
                        "BEINSPORTS 1 HD", "http://x/6.ts", "", ""))));
        check("bein arabic shelf", LiveCardPolicy.BEIN_SD.equals(
                LiveCardPolicy.beinShelf(new Channel(
                        "\u0628\u064a\u0646 \u0633\u0628\u0648\u0631\u062a 1",
                        "http://x/7.ts", "", ""))));
        check("bein no-category shelf", LiveCardPolicy.BEIN_4K.equals(
                LiveCardPolicy.beinShelf(new Channel(
                        "beIN Sports 4K", "http://x/8.ts", "", ""))));
        check("non-bein no shelf", LiveCardPolicy.beinShelf(new Channel(
                "Sky Sports HD", "http://x/5.ts", "Sports", "")) == null);
        check("identity renamed copy matches", IdentityPolicy.sameWork(
                new Channel("Mutiny 2026 Arabic", "http://x/m.mkv", "Movies", ""),
                new Channel("Mutiny (2026) VOSTFR", "http://y/m.mkv", "Films", "")));
        check("identity year guard", !IdentityPolicy.sameWork(
                new Channel("Mutiny 2026", "http://x/m.mkv", "Movies", ""),
                new Channel("Mutiny 1999", "http://y/m.mkv", "Movies", "")));
        check("identity episode guard", !IdentityPolicy.sameWork(
                new Channel("Show S01E02", "http://x/s.mkv", "Series", ""),
                new Channel("Show S01E03", "http://y/s.mkv", "Series", "")));

        System.out.println("LiveCardPolicyTest: " + passed + " passed, " + failed + " failed");
        if (failed > 0) System.exit(1);
    }
}
