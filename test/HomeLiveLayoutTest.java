package dev.layali.tv;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;

/** Home/Live owner-defect gates (2026-12-17): Hero/row overlap,
 *  logo fit, Live grid fill, 3D focus, RTL/LTR D-pad matrix.
 *  Usage: java dev.layali.tv.HomeLiveLayoutTest [projectRoot] */
public class HomeLiveLayoutTest {
    private static int pass, fail;
    private static String root = "";
    private static void check(String n, boolean ok) {
        if (ok) pass++; else { fail++; System.out.println("FAIL " + n); }
    }
    private static void eq(String n, int got, int want) {
        check(n + " got=" + got + " want=" + want, got == want);
    }
    static String read(String name) {
        String[] prefixes = {
            root + "src/main/java/dev/layali/tv/",
            root + "app/src/main/java/dev/layali/tv/",
            "src/main/java/dev/layali/tv/",
            "app/src/main/java/dev/layali/tv/"};
        for (String pre : prefixes) {
            Path p = Paths.get(pre + name);
            if (Files.exists(p)) {
                try {
                    return new String(Files.readAllBytes(p),
                            StandardCharsets.UTF_8);
                } catch (Exception ignored) {}
            }
        }
        return "";
    }

    public static void main(String[] args) {
        if (args.length > 0) root = args[0].endsWith("/") ? args[0] : args[0] + "/";

        // ---- D-pad matrix: rows (rails/chips), count=5
        // RTL (Arabic): item0 rightmost, Left = next, Right = previous.
        eq("rtl row 0 Left", FocusDirectionPolicy.rowTarget(0, 5, true, true), 1);
        eq("rtl row 0 Right edge", FocusDirectionPolicy.rowTarget(0, 5, true, false), -1);
        eq("rtl row 2 Left", FocusDirectionPolicy.rowTarget(2, 5, true, true), 3);
        eq("rtl row 2 Right", FocusDirectionPolicy.rowTarget(2, 5, true, false), 1);
        eq("rtl row 4 Left edge", FocusDirectionPolicy.rowTarget(4, 5, true, true), -1);
        // LTR (English/French): item0 leftmost, Right = next.
        eq("ltr row 0 Right", FocusDirectionPolicy.rowTarget(0, 5, false, false), 1);
        eq("ltr row 0 Left edge", FocusDirectionPolicy.rowTarget(0, 5, false, true), -1);
        eq("ltr row 2 Right", FocusDirectionPolicy.rowTarget(2, 5, false, false), 3);
        eq("ltr row 2 Left", FocusDirectionPolicy.rowTarget(2, 5, false, true), 1);
        eq("ltr row 4 Right edge", FocusDirectionPolicy.rowTarget(4, 5, false, false), -1);

        // ---- Live grid span=6 header=0 count=30
        eq("live rtl 0 Left", FocusDirectionPolicy.gridHorizontalTarget(0, 30, 6, 0, true, true), 1);
        eq("live rtl 0 Right edge", FocusDirectionPolicy.gridHorizontalTarget(0, 30, 6, 0, true, false), -1);
        eq("live rtl 5 Left no wrap", FocusDirectionPolicy.gridHorizontalTarget(5, 30, 6, 0, true, true), -1);
        eq("live rtl 5 Right", FocusDirectionPolicy.gridHorizontalTarget(5, 30, 6, 0, true, false), 4);
        eq("live ltr 5 Right no wrap", FocusDirectionPolicy.gridHorizontalTarget(5, 30, 6, 0, false, false), -1);
        eq("live ltr 6 Left edge", FocusDirectionPolicy.gridHorizontalTarget(6, 30, 6, 0, false, true), -1);
        eq("live down 0", FocusDirectionPolicy.gridVerticalTarget(0, 30, 6, 0, true), 6);
        eq("live up 6", FocusDirectionPolicy.gridVerticalTarget(6, 30, 6, 0, false), 0);
        eq("live up first row", FocusDirectionPolicy.gridVerticalTarget(3, 30, 6, 0, false), -1);
        eq("live down last row", FocusDirectionPolicy.gridVerticalTarget(27, 30, 6, 0, true), -1);
        check("live first row", FocusDirectionPolicy.isFirstGridRow(5, 6, 0)
                && !FocusDirectionPolicy.isFirstGridRow(6, 6, 0));

        // ---- Home grid span=6 header=1 (position 0 = header item)
        // Old handler wrapped pos6 -> pos7 (visual jump backwards).
        eq("home rtl 1 Left", FocusDirectionPolicy.gridHorizontalTarget(1, 31, 6, 1, true, true), 2);
        eq("home rtl 1 Right edge", FocusDirectionPolicy.gridHorizontalTarget(1, 31, 6, 1, true, false), -1);
        eq("home rtl 6 Left no wrap", FocusDirectionPolicy.gridHorizontalTarget(6, 31, 6, 1, true, true), -1);
        eq("home rtl 7 Right edge", FocusDirectionPolicy.gridHorizontalTarget(7, 31, 6, 1, true, false), -1);
        eq("home ltr 6 Right no wrap", FocusDirectionPolicy.gridHorizontalTarget(6, 31, 6, 1, false, false), -1);
        eq("home ltr 7 Left edge", FocusDirectionPolicy.gridHorizontalTarget(7, 31, 6, 1, false, true), -1);
        eq("home down 1", FocusDirectionPolicy.gridVerticalTarget(1, 31, 6, 1, true), 7);
        eq("home up 7", FocusDirectionPolicy.gridVerticalTarget(7, 31, 6, 1, false), 1);
        eq("home up first row ladder", FocusDirectionPolicy.gridVerticalTarget(4, 31, 6, 1, false), -1);

        // ---- Live geometry: integer rows exactly fill the height
        eq("live rows 290", FocusDirectionPolicy.liveRowsVisible(290), 2);
        eq("live plate 290", FocusDirectionPolicy.livePlateHeightDp(290), 105);
        check("live fill 290 exact", 2 * (105 + FocusDirectionPolicy.LIVE_CARD_CHROME_DP) == 290);
        eq("live rows 432", FocusDirectionPolicy.liveRowsVisible(432), 3);
        check("live fill 432 exact", 3 * (FocusDirectionPolicy.livePlateHeightDp(432)
                + FocusDirectionPolicy.LIVE_CARD_CHROME_DP) == 432);
        check("live plate larger than old 92", FocusDirectionPolicy.livePlateHeightDp(290) > 92);

        // ---- Source gates
        String home = read("HomeActivity.java") + read("HomeActivityLayer1.java") + read("HomeActivityLayer2.java") + read("HomeActivityLayer3.java") + read("HomeActivityLayer4.java") + read("HomeChannelsAdapter.java");
        String live = read("LiveActivity.java");
        String hero = read("CinematicHeroView.java");
        String art = read("ChannelArt.java");
        check("sources read", !home.isEmpty() && !live.isEmpty()
                && !hero.isEmpty() && !art.isEmpty());
        check("hero details fixed zone", home.contains("if (!rowsOver) clearFocusHero()")
                && hero.contains("desiredSceneOnly && !focusMode")
                && hero.contains("focusMode || rowsOverZone ? 262 : 84"));
        String browse = read("BrowseActivity.java");
        String layali = read("LayaliActivity.java");
        String player = read("PlayerActivity.java") + read("PlayerActivityLayer1.java") + read("PlayerActivityLayer2.java") + read("PlayerActivityLayer3.java") + read("PlayerActivityLayer4.java");
        check("browse details never fade", browse.contains("miniHero.setTextAlpha(1f)"));
        check("cancelDelayed owns wrapper", layali.contains("cancelDelayed(Runnable r)")
                && layali.contains("slot[2] = wrapper")
                && player.contains("cancelDelayed(retryTask)")
                && player.contains("cancelDelayed(sleepTask)")
                && !player.contains("h.removeCallbacks(retryTask)"));
        check("snapshot no explicit urls", !home.contains("HomeRowsSnapshot.save")
                && home.contains("HomeRowsSnapshot.clear(this)"));
        check("home spacer exact viewport", home.contains("heroSpacer.getLayoutParams().height = h"));
        check("home logo contained", home.contains("art.setLogoContain(true)"));
        check("home no ring/yellow square", !home.contains("GoldenRingView")
                && !home.contains("focusFxRing"));
        check("home 3d focus", home.contains("translationZ(has ? dp(32)"));
        check("home full opacity", !home.contains("setDimmed(hs"));
        check("home name below logo", home.contains("card.addView(name, nlp)"));
        check("home locale direction", home.contains("bar.setLayoutDirection(View.LAYOUT_DIRECTION_LOCALE)"));
        check("live grid fills", live.contains("new LinearLayout.LayoutParams(MATCH, 0, 1f)")
                && !live.contains("dp(158)"));
        check("live exact rows", live.contains("LiveGridPolicy.plateDp(availDp)"));
        check("live badges below plate", live.contains("nameRow.addView(num")
                && live.contains("nameRow.addView(qual"));
        check("live no ring", !live.contains("GoldenRingView")
                && !live.contains("focusFxRing"));
        check("live full opacity", !live.contains("setDimmed(hs"));
        check("live matrix dispatch", live.contains("gridHorizontalTarget")
                && live.contains("isFirstGridRow"));
        check("hero trophy not faded", !hero.contains("0.45f"));
        check("hero chips bounded", hero.contains("chip.setMaxWidth(Theme.dp(getContext(), 150))"));
        check("hero match title compact", hero.contains("title.setTextSize(tv ? 26 : 22)"));
        check("art contain fitCenter", art.contains("logoContain")
                && art.contains("ImageView.ScaleType.FIT_CENTER"));

        // v1.145 home composition TV: Hero -> Matches -> Trending -> Continue
        check("home tv visual order match,trend,cw",
            home.contains("discoveryBox.addView(matchRowBox, at,")
            && home.contains("discoveryBox.addView(trendBox, at + 1,")
            && home.contains("discoveryBox.addView(cwBox, at + 2,"));
        check("live flat focus no zoom (v1.145)",
            live.contains("Theme.focusFxFlat(ci.tv, 22)")
            && live.contains("Theme.flatFocusBorder")
            && !live.contains("scaleX(has ?")
            && !live.contains("setElevation(has ?"));
        check("live recycle reset flat",
            live.contains("onViewRecycled")
            && live.contains("Theme.resetFlatTransform(holder.itemView)"));
        check("home trend row", home.contains("buildTrendRow")
            && home.contains("home_trend")
            && !home.contains("buildNewsRow")
            && home.contains("detailsHero(c)"));
        check("home no rails build", !home.contains("buildRailViews(movies")
            && home.contains("HomeRowsSnapshot.clear(this)"));
        check("home no channel grid idle",
            home.contains("shown = homeIdle ? new ArrayList<>() : out"));
        check("cw clean poster", !home.contains("Title + remaining under the poster")
            && home.contains("Clean poster (owner 2026-12-20)"));
        check("cw hero top stays", home.contains("!heroCarousel.hasFocusOverride()"));
        check("cw hero remaining progress",
            home.contains("showFocused(target, heroActions, extra)"));
        System.out.println("HomeLiveLayoutTest " + pass + "/" + (pass + fail));
        if (fail > 0) System.exit(1);
    }
}
