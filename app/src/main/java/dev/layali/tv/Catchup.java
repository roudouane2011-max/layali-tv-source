package dev.layali.tv;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;
import java.util.TimeZone;

/**
 * Catch-up (Xtream timeshift/archive) URL building — pure.
 * Standard panel form:
 *   {base}/timeshift/{user}/{pass}/{durationMin}/{yyyy-MM-dd:HH-mm}/{streamId}.ts
 * Availability is honest: only past programmes on an Xtream source
 * (or an M3U get.php link carrying Xtream credentials) with a known
 * stream id can be attempted; anything else reports unavailable
 * instead of guessing. Whether the panel actually archived the
 * programme is proven only by playing it — a 404 then classifies
 * permanent-gone with an honest message.
 */
public final class Catchup {
    /** Programmes older than this are not offered (typical archive depth). */
    public static final long MAX_AGE_MS = 7L * 24 * 3600_000L;

    private Catchup() {}

    /** Numeric Xtream stream id from the channel URL or epgId, "" if none. */
    public static String streamIdOf(Channel c) {
        if (c == null) return "";
        String u = c.url == null ? "" : c.url;
        // /live/{user}/{pass}/{id}.ts|m3u8  or  /{user}/{pass}/{id}
        String[] parts = u.split("/");
        for (int i = parts.length - 1; i >= 0; i--) {
            String p = parts[i];
            int dot = p.lastIndexOf('.');
            String stem = dot > 0 ? p.substring(0, dot) : p;
            int q = stem.indexOf('?');
            if (q >= 0) stem = stem.substring(0, q);
            if (isNumeric(stem) && i >= 2) return stem;
            if (!p.isEmpty()) break;
        }
        return isNumeric(c.epgId) ? c.epgId : "";
    }

    private static boolean isNumeric(String s) {
        if (s == null || s.isEmpty()) return false;
        for (int i = 0; i < s.length(); i++) {
            if (!Character.isDigit(s.charAt(i))) return false;
        }
        return true;
    }

    /** Xtream credentials for a source (direct or derived from get.php). */
    public static Source xtreamOf(Source s) {
        if (s == null) return null;
        if (s.type == Source.XTREAM) return s;
        return s.derivedXtream();
    }

    /** True when catch-up can be attempted for this programme. */
    public static boolean available(Source s, Channel c,
                                    EpgProgramme p, long nowMs) {
        if (p == null || c == null) return false;
        if (p.endMs > nowMs) return false;               // not finished yet
        if (nowMs - p.startMs > MAX_AGE_MS) return false; // beyond archive
        if (xtreamOf(s) == null) return false;
        return !streamIdOf(c).isEmpty();
    }

    /**
     * Timeshift URL for a programme, or "" when unavailable.
     * Start stamp uses the device timezone (panels interpret it as
     * server-local; a wrong offset fails honestly as gone/auth).
     */
    public static String urlFor(Source s, Channel c, EpgProgramme p,
                                long nowMs, TimeZone tz) {
        if (!available(s, c, p, nowMs)) return "";
        Source x = xtreamOf(s);
        long durMin = Math.max(1, (p.endMs - p.startMs) / 60_000L);
        SimpleDateFormat f =
            new SimpleDateFormat("yyyy-MM-dd:HH-mm", Locale.US);
        f.setTimeZone(tz == null ? TimeZone.getDefault() : tz);
        return x.xtreamBase() + "/timeshift/" + x.user.trim() + "/"
            + x.pass + "/" + durMin + "/" + f.format(new Date(p.startMs))
            + "/" + streamIdOf(c) + ".ts";
    }
}
