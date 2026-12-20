package dev.layali.tv;

/**
 * FocusMemory (N1): the focus key that survives the process being killed
 * while the player is in front. Packing, validation, expiry and slot
 * naming — all pure.
 *
 * The rules that matter in the field:
 *  - a corrupt/oversized prefs value must never reach the tree walk;
 *  - a 2-day-old landing must not hijack a fresh screen;
 *  - a TV box whose clock jumped BACKWARDS (boots before NTP) must not
 *    make a landing eternally fresh;
 *  - a value written by an older/newer format is ignored, not misread.
 */
public final class FocusMemoryTest {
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
        long t0 = 1_000_000_000_000L;

        // ---- usable()
        ok(FocusMemory.usable("rv:1/0@3/1"), "usable structural key");
        eq(FocusMemory.usable(null), false, "usable null");
        eq(FocusMemory.usable(""), false, "usable empty");
        eq(FocusMemory.usable("   "), false, "usable blanks");
        StringBuilder big = new StringBuilder();
        for (int i = 0; i < FocusMemory.MAX_KEY_LEN + 1; i++) big.append('x');
        eq(FocusMemory.usable(big.toString()), false, "usable too long");
        StringBuilder edge = new StringBuilder();
        for (int i = 0; i < FocusMemory.MAX_KEY_LEN; i++) edge.append('x');
        eq(FocusMemory.usable(edge.toString()), true, "usable at limit");

        // ---- fresh()
        ok(FocusMemory.fresh(t0, t0), "fresh same instant");
        ok(FocusMemory.fresh(t0, t0 + FocusMemory.TTL_MS), "fresh at TTL edge");
        eq(FocusMemory.fresh(t0, t0 + FocusMemory.TTL_MS + 1), false, "stale past TTL");
        eq(FocusMemory.fresh(t0, t0 - 1), false, "clock backwards is not fresh");
        eq(FocusMemory.fresh(0, t0), false, "no timestamp");
        eq(FocusMemory.fresh(t0, 0), false, "no now");

        // ---- pack / unpack round trip
        String packed = FocusMemory.pack(t0, "rv:2/1@7/0");
        eq(packed, "v1|" + t0 + "|rv:2/1@7/0", "packed form");
        eq(FocusMemory.unpack(packed, t0 + 1000), "rv:2/1@7/0", "unpack fresh");
        eq(FocusMemory.unpack(packed, t0 + FocusMemory.TTL_MS + 5), null, "unpack stale");
        eq(FocusMemory.unpack(packed, t0 - 5), null, "unpack backwards clock");

        // ---- pack rejects garbage
        eq(FocusMemory.pack(t0, null), null, "pack null key");
        eq(FocusMemory.pack(t0, "  "), null, "pack blank key");
        eq(FocusMemory.pack(0, "k"), null, "pack without timestamp");

        // ---- unpack rejects foreign / corrupt values
        eq(FocusMemory.unpack(null, t0), null, "unpack null");
        eq(FocusMemory.unpack("garbage", t0), null, "unpack foreign");
        eq(FocusMemory.unpack("v0|" + t0 + "|k", t0), null, "unpack old version");
        eq(FocusMemory.unpack("v1|notanumber|k", t0), null, "unpack bad timestamp");
        eq(FocusMemory.unpack("v1|" + t0, t0), null, "unpack missing key part");
        eq(FocusMemory.unpack("v1|" + t0 + "|", t0), null, "unpack empty key");
        eq(FocusMemory.unpack("v1|" + t0 + "|   ", t0), null, "unpack blank key");

        // ---- key containing the separator survives (no re-split damage)
        String odd = FocusMemory.pack(t0, "hint|rv:0@2");
        eq(FocusMemory.unpack(odd, t0), "hint|rv:0@2", "key with pipes");

        // ---- trimming
        eq(FocusMemory.pack(t0, "  rv:1@1  "), "v1|" + t0 + "|rv:1@1", "pack trims");
        eq(FocusMemory.unpack(FocusMemory.pack(t0, " rv:1@1 "), t0), "rv:1@1",
                "unpack trims");

        // ---- slot naming
        eq(FocusMemory.slot(FocusMemory.class), "fk_focusmemory", "slot from class");
        eq(FocusMemory.slot(FocusMemory.class, "movies"), "fk_focusmemory_movies", "slot per mode");
        ok(!FocusMemory.slot(FocusMemory.class, "movies").equals(FocusMemory.slot(FocusMemory.class, "series")), "movies/series slots differ");
        eq(FocusMemory.slot("BrowseActivity"), "fk_browseactivity", "slot from name");
        eq(FocusMemory.slot("  PlayerActivity  "), "fk_playeractivity", "slot trims");
        eq(FocusMemory.slot((String) null), null, "slot null");
        eq(FocusMemory.slot((Class<?>) null), null, "slot null class");
        eq(FocusMemory.slot(""), null, "slot empty");

        // ---- distinct screens never share a slot
        ok(!FocusMemory.slot(FocusMemory.class).equals(
                FocusMemory.slot(FocusMemoryTest.class)), "slots differ per screen");

        System.out.println("FocusMemoryTest " + (checks - fails) + "/" + checks);
        if (fails > 0) System.exit(1);
    }
}
