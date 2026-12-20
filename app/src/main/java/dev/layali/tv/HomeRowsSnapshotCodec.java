package dev.layali.tv;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/** Cold-start home rows snapshot (IPVIO home-snapshot idea, adapted;
 *  ideas only). Last session's first rails render on the first frame
 *  from one small file, then the live catalogue replaces them.
 *  Pure encode/decode so equivalence is unit-testable. */
public final class HomeRowsSnapshotCodec {
    private HomeRowsSnapshotCodec() {}
    public static final int PER_RAIL = 12;

    public static String encode(List<Channel> movies, List<Channel> series,
                                List<Channel> live) {
        StringBuilder b = new StringBuilder();
        appendRail(b, "m", movies);
        appendRail(b, "s", series);
        appendRail(b, "l", live);
        return b.toString();
    }

    private static void appendRail(StringBuilder b, String tag, List<Channel> rail) {
        if (rail == null) return;
        int n = Math.min(PER_RAIL, rail.size());
        for (int i = 0; i < n; i++) {
            Channel c = rail.get(i);
            b.append(tag).append('\t')
             .append(enc(c.name)).append('\t')
             .append(enc(c.url)).append('\t')
             .append(enc(c.group)).append('\t')
             .append(enc(c.logo)).append('\n');
        }
    }

    /** Base64 via SbCrypto, not java.util.Base64 (API 26; minSdk is 24).
     *  Same standard alphabet + padding, so snapshots written by older
     *  builds still decode after an update. */
    private static String enc(String s) {
        return SbCrypto.b64encode(
                (s == null ? "" : s).getBytes(StandardCharsets.UTF_8));
    }

    private static String dec(String s) {
        try {
            byte[] b = SbCrypto.b64decode(s);
            return b == null ? "" : new String(b, StandardCharsets.UTF_8);
        } catch (Exception e) { return ""; }
    }

    /** Returns {movies, series, live}; malformed lines are skipped. */
    public static List<List<Channel>> decode(String text) {
        List<Channel> m = new ArrayList<>(), s = new ArrayList<>(), l = new ArrayList<>();
        if (text != null) {
            for (String line : text.split("\n")) {
                String[] f = line.split("\t", -1);
                if (f.length != 5) continue;
                Channel c = new Channel(dec(f[1]), dec(f[2]), dec(f[3]), dec(f[4]));
                if (c.name.isEmpty() || c.url.isEmpty()) continue;
                if ("m".equals(f[0])) m.add(c);
                else if ("s".equals(f[0])) s.add(c);
                else if ("l".equals(f[0])) l.add(c);
            }
        }
        List<List<Channel>> out = new ArrayList<>();
        out.add(m); out.add(s); out.add(l);
        return out;
    }

}
