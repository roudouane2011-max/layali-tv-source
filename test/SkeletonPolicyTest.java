package dev.layali.tv;

/**
 * SkeletonPolicy (U1): when a loading skeleton may appear and in what
 * geometry. The bug it prevents is the layout jump when a first page
 * arrives after ~30 s, and the worse bug of a pulsing skeleton drawn
 * over titles the viewer is already reading.
 */
public final class SkeletonPolicyTest {
    private static int checks, fails;

    private static void eq(Object got, Object want, String what) {
        checks++;
        if (got == null ? want != null : !got.equals(want)) {
            fails++;
            System.out.println("FAIL " + what + " got=" + got + " want=" + want);
        }
    }

    private static void ok(boolean cond, String what) {
        checks++;
        if (!cond) {
            fails++;
            System.out.println("FAIL " + what);
        }
    }

    public static void main(String[] args) {
        // ---- tile count: clamped both ways, never zero
        eq(SkeletonPolicy.ROWS, 1, "one visible row (owner rule)");
        eq(SkeletonPolicy.tileWidthDp(true), 92, "TV plate width");
        eq(SkeletonPolicy.tileWidthDp(false), 82, "phone plate width");
        eq(SkeletonPolicy.tiles(1, 1), SkeletonPolicy.MIN_TILES, "tiny area clamped up");
        eq(SkeletonPolicy.tiles(0, 2), SkeletonPolicy.MIN_TILES, "zero columns");
        eq(SkeletonPolicy.tiles(2, 0), SkeletonPolicy.MIN_TILES, "zero rows");
        eq(SkeletonPolicy.tiles(-3, -3), SkeletonPolicy.MIN_TILES, "negatives");
        eq(SkeletonPolicy.tiles(6, 3), SkeletonPolicy.MAX_TILES, "big area clamped down");
        eq(SkeletonPolicy.tiles(1000, 1000), SkeletonPolicy.MAX_TILES, "no overflow");
        ok(SkeletonPolicy.tiles(3, 2) >= SkeletonPolicy.MIN_TILES, "3x2 >= min");
        ok(SkeletonPolicy.tiles(3, 2) <= SkeletonPolicy.MAX_TILES, "3x2 <= max");

        // ---- show rules
        eq(SkeletonPolicy.show(false, false), true, "empty + loading -> skeleton");
        eq(SkeletonPolicy.show(true, false), false, "items present -> no skeleton");
        eq(SkeletonPolicy.show(false, true), false, "terminal error/empty card wins");
        eq(SkeletonPolicy.show(true, true), false, "items + terminal -> no skeleton");

        // ---- geometry keeps the 2:3 poster ratio
        eq(SkeletonPolicy.tileHeightDp(true),
                Math.round(SkeletonPolicy.tileWidthDp(true) * SkeletonPolicy.POSTER_RATIO),
                "tv tile keeps ratio");
        eq(SkeletonPolicy.tileHeightDp(false),
                Math.round(SkeletonPolicy.tileWidthDp(false) * SkeletonPolicy.POSTER_RATIO),
                "phone tile keeps ratio");
        ok(SkeletonPolicy.tileWidthDp(true) > SkeletonPolicy.tileWidthDp(false),
                "tv tiles are larger");
        ok(SkeletonPolicy.tileWidthDp(true) > 0 && SkeletonPolicy.tileHeightDp(true) > 0,
                "positive geometry");

        // ---- pulse is a slow fade, never a strobe
        ok(SkeletonPolicy.PULSE_MS >= 500, "pulse slower than 500ms");
        ok(SkeletonPolicy.ALPHA_MIN > 0f && SkeletonPolicy.ALPHA_MIN < SkeletonPolicy.ALPHA_MAX,
                "alpha range sane");
        ok(SkeletonPolicy.ALPHA_MAX <= 1f, "alpha max bounded");

        System.out.println("SkeletonPolicyTest " + (checks - fails) + "/" + checks);
        if (fails > 0) System.exit(1);
    }
}
