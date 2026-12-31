package dev.layali.tv;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Visible-channel health probe decisions (pure, JVM-tested, v1.145).
 *
 * The probe itself (ChannelHealthProbe) only fetches; every verdict
 * rule lives here so it can be pinned without Android or network:
 *
 *  - A channel is DEAD only after 2 definitive failures (404/410,
 *    refused/DNS) or 3 timeouts, accumulated across probe batches.
 *    One bad answer never hides a channel.
 *  - 403 / 429 / 456 (auth wall / rate / connection limit) and every
 *    other non-definitive answer are UNKNOWN: they never count
 *    toward dead and never reset the counters either.
 *  - Disaster guard: a batch whose dead verdicts exceed 50% of the
 *    batch hides NONE of it (the network or the panel is down, not
 *    half the catalogue).
 *  - Active-source channels probe LAST: the source the viewer is
 *    actually watching from is disturbed least (connection slots).
 *  - Verdicts are keyed by SHA-256 of the stream URL, so no
 *    credential-bearing URL is ever stored in the probe prefs.
 *  - Stalker/Stremio marker URLs are skipped: they need a resolve
 *    round-trip and probing the marker proves nothing.
 */
public final class LiveProbePolicy {

    private LiveProbePolicy() {}

    /** Probe pool size / per-host concurrency (enforced by the probe). */
    public static final int MAX_THREADS = 2;
    public static final int PER_HOST = 1;
    /** Visible channels probed per batch at most. */
    public static final int BATCH_MAX = 60;
    /** Stored verdict records cap (oldest evicted by the store). */
    public static final int MAX_RECORDS = 2000;
    /** Range GET size: enough to prove the stream answers. */
    public static final int RANGE_BYTES = 1024;

    public static final int DEAD_DEFINITIVE = 2;
    public static final int DEAD_TIMEOUTS = 3;

    /** Re-probe cooldowns: alive verdicts stand longer than failures. */
    public static final long ALIVE_TTL_MS = 6L * 60 * 60_000L;
    public static final long FAIL_TTL_MS = 15L * 60_000L;

    public enum Outcome { ALIVE, DEFINITIVE, TIMEOUT, UNKNOWN }

    /** One stored verdict record (counters + last probe time). */
    public static final class Record {
        public int definitiveFails;
        public int timeoutFails;
        public long lastProbeMs;

        public Record() {}

        public Record(int definitiveFails, int timeoutFails, long lastProbeMs) {
            this.definitiveFails = definitiveFails;
            this.timeoutFails = timeoutFails;
            this.lastProbeMs = lastProbeMs;
        }

        public boolean dead() {
            return definitiveFails >= DEAD_DEFINITIVE
                    || timeoutFails >= DEAD_TIMEOUTS;
        }

        /** Compact prefs form "def,timeouts,lastMs" (no URL, ever). */
        public String encode() {
            return definitiveFails + "," + timeoutFails + "," + lastProbeMs;
        }

        public static Record decode(String raw) {
            if (raw == null) return null;
            String[] parts = raw.split(",");
            if (parts.length != 3) return null;
            try {
                return new Record(Integer.parseInt(parts[0].trim()),
                        Integer.parseInt(parts[1].trim()),
                        Long.parseLong(parts[2].trim()));
            } catch (NumberFormatException e) {
                return null;
            }
        }
    }

    /** Apply one probe outcome; returns the record to store. */
    public static Record apply(Record prev, Outcome outcome, long nowMs) {
        Record r = prev == null ? new Record()
                : new Record(prev.definitiveFails, prev.timeoutFails,
                        prev.lastProbeMs);
        if (outcome == null) outcome = Outcome.UNKNOWN;
        switch (outcome) {
            case ALIVE:
                r.definitiveFails = 0;
                r.timeoutFails = 0;
                break;
            case DEFINITIVE:
                r.definitiveFails++;
                break;
            case TIMEOUT:
                r.timeoutFails++;
                break;
            default: // UNKNOWN: 403/429/456/5xx — never counts, never resets
                break;
        }
        r.lastProbeMs = nowMs;
        return r;
    }

    /**
     * HTTP status -> outcome. Only 404/410 are definitive; 403 (auth
     * wall), 429 (rate) and 456 (connection limit) are UNKNOWN and
     * can never make a channel dead.
     */
    public static Outcome classifyHttp(int status) {
        if (status >= 200 && status < 300) return Outcome.ALIVE;
        if (status == 404 || status == 410) return Outcome.DEFINITIVE;
        return Outcome.UNKNOWN;
    }

    /** Transport failure kinds the probe can report without Android. */
    public enum Failure { TIMEOUT, CONNECT, OTHER }

    public static Outcome classifyFailure(Failure f) {
        if (f == Failure.TIMEOUT) return Outcome.TIMEOUT;
        if (f == Failure.CONNECT) return Outcome.DEFINITIVE;
        return Outcome.UNKNOWN;
    }

    /** Disaster guard: >50% of a completed batch dead hides none. */
    public static boolean disaster(int batchCompleted, int batchDead) {
        return batchCompleted > 0 && batchDead * 2 > batchCompleted;
    }

    /** Only direct http(s) streams are probed (markers skipped). */
    public static boolean eligible(String url) {
        if (url == null) return false;
        String u = url.trim().toLowerCase(Locale.ROOT);
        return u.startsWith("http://") || u.startsWith("https://");
    }

    /** SHA-256 hex of the URL: the only key verdicts are stored by. */
    public static String hashKey(String url) {
        if (url == null) return "";
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] digest = md.digest(url.getBytes(StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder(digest.length * 2);
            for (byte b : digest) {
                sb.append(Character.forDigit((b >> 4) & 0xF, 16));
                sb.append(Character.forDigit(b & 0xF, 16));
            }
            return sb.toString();
        } catch (Exception e) {
            return "";
        }
    }

    /**
     * Host key for the per-host concurrency limit: scheme + host +
     * port, lowercased, userinfo stripped. Never carries credentials.
     */
    public static String hostKey(String url) {
        if (!eligible(url)) return "";
        String u = url.trim();
        int schemeEnd = u.indexOf("://");
        String scheme = u.substring(0, schemeEnd).toLowerCase(Locale.ROOT);
        String rest = u.substring(schemeEnd + 3);
        int cut = rest.length();
        for (char sep : new char[]{'/', '?', '#'}) {
            int at = rest.indexOf(sep);
            if (at >= 0 && at < cut) cut = at;
        }
        String authority = rest.substring(0, cut);
        int atSign = authority.lastIndexOf('@');
        if (atSign >= 0) authority = authority.substring(atSign + 1);
        return scheme + "://" + authority.toLowerCase(Locale.ROOT);
    }

    /** Should this record be probed again at {@code nowMs}? */
    public static boolean shouldProbe(Record r, long nowMs) {
        if (r == null) return true;
        if (r.dead()) return false; // already hidden; no slot spent
        long age = nowMs - r.lastProbeMs;
        if (age < 0) return false;
        boolean clean = r.definitiveFails == 0 && r.timeoutFails == 0;
        return age >= (clean ? ALIVE_TTL_MS : FAIL_TTL_MS);
    }

    /**
     * The probe batch for the visible channels: eligible, deduped by
     * URL hash, not in cooldown, capped — with active-source channels
     * LAST (stable within each class, visible order kept).
     */
    public static List<Channel> plan(List<Channel> visible,
                                     String activeSourceLabel,
                                     Map<String, Record> records,
                                     long nowMs, int cap) {
        List<Channel> first = new ArrayList<>();
        List<Channel> activeLast = new ArrayList<>();
        if (visible == null || cap <= 0) return first;
        Set<String> seen = new HashSet<>();
        for (Channel c : visible) {
            if (c == null || !eligible(c.url)) continue;
            String hash = hashKey(c.url);
            if (hash.isEmpty() || !seen.add(hash)) continue;
            Record r = records == null ? null : records.get(hash);
            if (!shouldProbe(r, nowMs)) continue;
            boolean active = activeSourceLabel != null
                    && !activeSourceLabel.isEmpty()
                    && activeSourceLabel.equals(c.sourceName);
            (active ? activeLast : first).add(c);
        }
        List<Channel> out = new ArrayList<>(Math.min(cap,
                first.size() + activeLast.size()));
        for (Channel c : first) {
            if (out.size() >= cap) return out;
            out.add(c);
        }
        for (Channel c : activeLast) {
            if (out.size() >= cap) return out;
            out.add(c);
        }
        return out;
    }
}
