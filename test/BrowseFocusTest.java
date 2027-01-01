package dev.layali.tv;
import java.nio.file.*;
import java.nio.charset.StandardCharsets;
/** Movies/Series one-row grid, poster 3D focus, RTL/LTR D-pad matrix,
 *  episode picker navigation (owner defects 2026-12-17). */
public class BrowseFocusTest {
    static int pass, fail;
    static void check(String n, boolean ok){ if(ok)pass++; else {fail++; System.out.println("FAIL: "+n);} }
    static String read(String rel){ try{return new String(Files.readAllBytes(Paths.get(rel)),StandardCharsets.UTF_8);}catch(Exception e){return "";} }
    public static void main(String[] a){
        int L=BrowseFocusPolicy.LEFT, R=BrowseFocusPolicy.RIGHT,
            U=BrowseFocusPolicy.UP, D=BrowseFocusPolicy.DOWN;
        // ---- visual direction matrix: Arabic RTL vs French/English LTR
        // Grid 8 cols x 3 rows (24), focus pos 9 (row1,col1 logical).
        check("ar Left = next poster", BrowseFocusPolicy.gridTarget(9,24,8,true,L)==10);
        check("ar Right = prev poster", BrowseFocusPolicy.gridTarget(9,24,8,true,R)==8);
        check("fr Right = next poster", BrowseFocusPolicy.gridTarget(9,24,8,false,R)==10);
        check("fr Left = prev poster", BrowseFocusPolicy.gridTarget(9,24,8,false,L)==8);
        // Row edges stay (no wrap, no sideways exit), both languages.
        check("ar Right at row start stays", BrowseFocusPolicy.gridTarget(8,24,8,true,R)==BrowseFocusPolicy.STAY);
        check("ar Left at row end stays", BrowseFocusPolicy.gridTarget(15,24,8,true,L)==BrowseFocusPolicy.STAY);
        check("fr Left at row start stays", BrowseFocusPolicy.gridTarget(8,24,8,false,L)==BrowseFocusPolicy.STAY);
        check("fr Right at row end stays", BrowseFocusPolicy.gridTarget(15,24,8,false,R)==BrowseFocusPolicy.STAY);
        check("first poster ar Right stays", BrowseFocusPolicy.gridTarget(0,24,8,true,R)==BrowseFocusPolicy.STAY);
        check("first poster fr Left stays", BrowseFocusPolicy.gridTarget(0,24,8,false,L)==BrowseFocusPolicy.STAY);
        // Up/Down exactly one row.
        check("down one row", BrowseFocusPolicy.gridTarget(9,24,8,true,D)==17);
        check("up one row", BrowseFocusPolicy.gridTarget(17,24,8,false,U)==9);
        check("up first row exits to sort", BrowseFocusPolicy.gridTarget(3,24,8,true,U)==BrowseFocusPolicy.EXIT_UP);
        check("down last row stays", BrowseFocusPolicy.gridTarget(20,24,8,false,D)==BrowseFocusPolicy.STAY);
        // Partial last row: no poster in the same column below = STAY,
        // never clamp sideways to the row's last poster (RTL drift
        // defect 2026-12-24; the old test codified the clamp).
        check("down into partial row refuses", BrowseFocusPolicy.gridTarget(14,19,8,true,D)==BrowseFocusPolicy.STAY);
        check("down into partial row refuses ltr", BrowseFocusPolicy.gridTarget(15,19,8,false,D)==BrowseFocusPolicy.STAY);
        check("down to last poster same col", BrowseFocusPolicy.gridTarget(10,19,8,true,D)==18);
        check("down partial same col", BrowseFocusPolicy.gridTarget(9,19,8,false,D)==17);
        check("empty grid stays", BrowseFocusPolicy.gridTarget(0,0,8,true,D)==BrowseFocusPolicy.STAY);
        // One direction core (unified 2026-12-24): Browse and
        // NavPolicy must agree with FocusDirectionPolicy everywhere,
        // including partial last rows (the old clamp diverged here).
        boolean agree=true;
        for (int count : new int[]{1,7,19,24,72,73})
          for (int span : new int[]{1,4,6,8,10})
            for (int pos=0; pos<count; pos++)
              for (boolean rtl : new boolean[]{true,false}) {
                int bd=BrowseFocusPolicy.gridTarget(pos,count,span,rtl,D);
                int fd=FocusDirectionPolicy.gridVerticalTarget(pos,count,span,0,true);
                if (bd != (fd<0?BrowseFocusPolicy.STAY:fd)) agree=false;
                int bl=BrowseFocusPolicy.gridTarget(pos,count,span,rtl,L);
                int fl=FocusDirectionPolicy.gridHorizontalTarget(pos,count,span,0,rtl,true);
                if (bl != (fl<0?BrowseFocusPolicy.STAY:fl)) agree=false;
                if (NavPolicy.gridTarget(pos,count,span,0,NavPolicy.Key.DOWN,rtl)!=fd) agree=false;
                if (NavPolicy.gridTarget(pos,count,span,0,NavPolicy.Key.LEFT,rtl)!=fl) agree=false;
                if (BrowseFocusPolicy.stripTarget(pos,count,rtl,L)
                        != FocusDirectionPolicy.rowTarget(pos,count,rtl,true)
                        && !(BrowseFocusPolicy.stripTarget(pos,count,rtl,L)==BrowseFocusPolicy.STAY
                             && FocusDirectionPolicy.rowTarget(pos,count,rtl,true)<0)) agree=false;
              }
        check("one direction core agreement", agree);
        check("rowTarget out of range refuses",
                FocusDirectionPolicy.rowTarget(5,5,true,false)==-1
                && NavPolicy.rowTarget(5,5,true,false)==-1);
        // Strips: categories / sort / seasons, same visual rule.
        check("ar chip Left next", BrowseFocusPolicy.stripTarget(2,10,true,L)==3);
        check("ar chip Right prev", BrowseFocusPolicy.stripTarget(2,10,true,R)==1);
        check("fr chip Right next", BrowseFocusPolicy.stripTarget(2,10,false,R)==3);
        check("fr chip Left prev", BrowseFocusPolicy.stripTarget(2,10,false,L)==1);
        check("chip ends stay ar", BrowseFocusPolicy.stripTarget(0,10,true,R)==BrowseFocusPolicy.STAY
                && BrowseFocusPolicy.stripTarget(9,10,true,L)==BrowseFocusPolicy.STAY);
        check("chip ends stay fr", BrowseFocusPolicy.stripTarget(0,10,false,L)==BrowseFocusPolicy.STAY
                && BrowseFocusPolicy.stripTarget(9,10,false,R)==BrowseFocusPolicy.STAY);
        // Episode list vertical.
        check("episode down", BrowseFocusPolicy.episodeTarget(3,20,D)==4);
        check("episode up", BrowseFocusPolicy.episodeTarget(3,20,U)==2);
        check("episode ends stay", BrowseFocusPolicy.episodeTarget(0,20,U)==BrowseFocusPolicy.STAY
                && BrowseFocusPolicy.episodeTarget(19,20,D)==BrowseFocusPolicy.STAY);
        // ---- SEQUENCE (owner defect 2026-12-24): Down to the row
        // below, then Right (RTL first column) must STAY in the new
        // row in every landing state: pending with stale focus on
        // the old poster, pending with a recycled holder (-1),
        // focus dropped with only lastPos known, and landed.
        // Simulated exactly as handleBrowseKey resolves its base.
        int downRtl = BrowseFocusPolicy.gridTarget(0,72,8,true,D);
        check("seq rtl down lands row1 col0", downRtl==8);
        for (int[] st : new int[][]{{8,0,0},{8,-1,0},{-1,-1,8},{-1,8,8}}) {
            int base = BrowseFocusPolicy.gridBasePos(st[0],st[1],st[2],72);
            int to = BrowseFocusPolicy.gridTarget(base,72,8,true,R);
            check("seq rtl down+right stays row1 p"+st[0]+" f"+st[1],
                    base==8 && to==BrowseFocusPolicy.STAY && base/8==1);
        }
        int downLtr = BrowseFocusPolicy.gridTarget(0,72,8,false,D);
        check("seq ltr down lands row1 col0", downLtr==8);
        for (int[] st : new int[][]{{8,0,0},{8,-1,0},{-1,-1,8},{-1,8,8}}) {
            int base = BrowseFocusPolicy.gridBasePos(st[0],st[1],st[2],72);
            int to = BrowseFocusPolicy.gridTarget(base,72,8,false,L);
            check("seq ltr down+left stays row1 p"+st[0]+" f"+st[1],
                    base==8 && to==BrowseFocusPolicy.STAY && base/8==1);
        }
        // Mid-row: Down then edge-ward steps stay in the new row.
        int mid = BrowseFocusPolicy.gridTarget(1,72,8,true,D); // 9
        int midR = BrowseFocusPolicy.gridTarget(mid,72,8,true,R); // 8
        check("seq rtl down+right+right stays row1",
                mid==9 && midR==8
                && BrowseFocusPolicy.gridTarget(midR,72,8,true,R)
                        ==BrowseFocusPolicy.STAY);
        check("gridBasePos empty grid", BrowseFocusPolicy.gridBasePos(0,0,0,0)==-1);
        check("gridBasePos pending wins over stale focus",
                BrowseFocusPolicy.gridBasePos(16,8,8,72)==16);
        // Deferred re-assert guard: only a dropped focus, latest
        // generation, no landing in flight may be re-asserted.
        check("reassert dropped focus allowed",
                BrowseFocusPolicy.reassertAllowed(true,-1,8,-1,true));
        check("reassert user moved refused",
                !BrowseFocusPolicy.reassertAllowed(true,-1,0,8,false));
        check("reassert landing pending refused",
                !BrowseFocusPolicy.reassertAllowed(true,8,0,-1,true));
        check("reassert stale generation refused",
                !BrowseFocusPolicy.reassertAllowed(false,-1,8,-1,true));
        check("reassert already there no-op",
                !BrowseFocusPolicy.reassertAllowed(true,-1,8,8,false));
        // ---- one visible poster row geometry (960dp TV, 8 cols, 48 pad)
        float plateW = BrowseFocusPolicy.plateWidthDp(960,48,8);
        check("plate width 80dp", Math.abs(plateW-80f)<0.01f);
        float gridH = BrowseFocusPolicy.oneRowGridHeightDp(960,48,8);
        check("one row visible 960/8", BrowseFocusPolicy.visiblePosterRows(gridH,plateW)==1);
        check("old 252dp showed 2nd row peek", BrowseFocusPolicy.visiblePosterRows(252,plateW)==2);
        for (int w : new int[]{800,960,1280,1920}) {
            for (int span : new int[]{6,8,10}) {
                float pw = BrowseFocusPolicy.plateWidthDp(w,48,span);
                float gh = BrowseFocusPolicy.oneRowGridHeightDp(w,48,span);
                check("one row "+w+"/"+span, BrowseFocusPolicy.visiblePosterRows(gh,pw)==1);
            }
        }
        check("shadow room below next poster top",
                BrowseFocusPolicy.ONE_ROW_EXTRA_DP
                < BrowseFocusPolicy.CARD_MARGIN_TOP_DP+BrowseFocusPolicy.CARD_PAD_DP);
        // Focused poster (scale 1.10, rise 8dp) stays inside viewport.
        float posterTop = BrowseFocusPolicy.GRID_PAD_TOP_DP
                + BrowseFocusPolicy.CARD_MARGIN_TOP_DP + BrowseFocusPolicy.CARD_PAD_DP;
        float overflowTop = plateW*1.5f*0.05f + 8f;
        check("focused top inside grid", posterTop-overflowTop>=0);
        float posterBottom = posterTop + plateW*1.5f;
        check("focused bottom inside grid", posterBottom+plateW*1.5f*0.05f<=gridH);
        // ---- source gates: no yellow edge / ring on Browse posters
        String pkg="app/src/main/java/dev/layali/tv/";
        String browse=read(pkg+"BrowseActivity.java"),
               series=read(pkg+"SeriesDetailActivity.java");
        if (browse.isEmpty()) { // flattened source tree layout
            browse=read("src/main/java/dev/layali/tv/BrowseActivity.java");
            series=read("src/main/java/dev/layali/tv/SeriesDetailActivity.java");
        }
        check("browse no golden ring", !browse.contains("new GoldenRingView"));
        check("browse no focusFxRing call", !browse.contains("Theme.focusFxRing(card"));
        check("browse poster 3D lift", browse.contains("posterFocusFx(card)")
                && browse.contains("setElevation(has ? dp(28) : 0f)")
                && browse.contains("translationZ(has ? dp(32) : 0f)"));
        check("browse poster rounded clip", browse.contains("plate.setClipToOutline(true)"));
        check("browse no foreground edge", browse.contains("card.setForeground(null)"));
        check("browse one-row sizing", browse.contains("sizeOneRowGrid()")
                && browse.contains("grid.setClipChildren(fullHero)"));
        check("browse row-aligned focus", browse.contains("scrollToPositionWithOffset((target / span) * span, 0)"));
        check("browse visual matrix wired", browse.contains("BrowseFocusPolicy.gridTarget(")
                && browse.contains("BrowseFocusPolicy.stripTarget("));
        // Total-consume contract + deferred guards (2026-12-24):
        // no geometric fallthrough from Browse content, base
        // resolved from pending intent, re-asserts position-guarded.
        check("browse arrows never fall to platform",
                browse.contains("NEVER fall through")
                && browse.contains("BrowseFocusPolicy.gridBasePos(")
                && browse.contains("AppNav.isTopBarFocus(this, f)")
                && !browse.contains("if (f == null && pendingGridPos < 0) return false;")
                && !browse.contains("if (base < 0) return false;")
                && !browse.contains("if (idx < 0) return false;"));
        check("browse notify reassert position-guarded",
                browse.contains("BrowseFocusPolicy.reassertAllowed(")
                && !browse.contains("focusedGridPos() != focusPos)) {"));
        check("browse heal focus-capture guarded",
                browse.contains("focusAtSchedule")
                && browse.contains("now != focusAtSchedule"));
        check("browse chip restore only dropped focus",
                browse.contains("Restore only a focus the rebuild"));
        check("browse entry pos tracks landed row",
                browse.contains("gridEntryPos = pos;"));
        String layali=read(pkg+"LayaliActivity.java");
        check("base router recycled holder consumes",
                layali.contains("binding position -1"));
        // Lost-focus fix (2026-12-27): consume + restore on TV, never
        // platform geometric search; monotonic landing expiry; the
        // header scan has no 8-item cap.
        check("base router lost focus consume restore",
                layali.contains("NavPolicy.lostFocusAction(")
                && layali.contains("LOST_FOCUS_CONSUME_RESTORE")
                && layali.contains("ensureVisibleFocus();")
                && !layali.contains(
                    "if (focused == null) return navLandingPending();"));
        check("base landing monotonic expiry wired",
                layali.contains("landing.expireIfStale(")
                && layali.contains("SystemClock.elapsedRealtime()")
                && !layali.contains("header < 8"));
        String appnav=read(pkg+"AppNav.java");
        check("appnav restore landing guard",
                appnav.contains("navLandingPending()")
                && appnav.contains("isTopBarFocus"));
        check("series visual matrix wired", series.contains("BrowseFocusPolicy.stripTarget(")
                && series.contains("BrowseFocusPolicy.episodeTarget("));
        check("series no whole-row scale focus", !series.contains("Theme.focusFx(row"));
        check("series episode glass lift", series.contains("bg.setColor(has ? DesignTokens.COLOR_24FFFFFF")
                && series.contains("setElevation(has ? dp(14) : 0f)"));
        check("series rounded thumb+poster", series.contains("plate.setClipToOutline(true)")
                && series.contains("thumb.setClipToOutline(true)"));
        check("series back chevron rtl", series.contains("UiAdaptive.isRtl(this) ? \"›\" : \"‹\""));
        check("series default first season", series.contains("inf.seasons.size() > 1"));
        check("version 1.151/152",
                read("version.properties").contains("versionName=1.151"));
        System.out.println("BrowseFocusTest: "+pass+" passed, "+fail+" failed");
        if(fail>0) System.exit(1);
    }
}
