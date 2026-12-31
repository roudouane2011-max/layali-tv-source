package dev.layali.tv;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Picks the next source copy of the same channel after a stream failure
 * (pure, JVM-tested). Candidates are ranked by MEASURED StreamScore only:
 * healthy/unknown copies first, suspect next, dead copies last; the
 * current URL and every already-tried URL are skipped. The connection
 * limit path asks for a copy from a different source only.
 *
 * Codec failover (owner v1.145): after a codec/decoder failure the
 * order prefers a copy that advertises AVC/H264, then unknown, and
 * puts HEVC/H265 copies last within their health class (dead still
 * last overall) — a weak HEVC decoder must not be retried through
 * every HEVC copy before the H264 one is tried.
 */
public final class FallbackPolicy {

    private FallbackPolicy() {}

    public enum CodecHint { AVC, UNKNOWN, HEVC }

    /**
     * Codec advertised by the copy's name/group/URL path tokens.
     * Both families advertised = UNKNOWN (ambiguous label, never
     * guessed). The URL query is never scanned: it can carry
     * credentials and proves nothing about the stream codec.
     */
    public static CodecHint codecHint(Channel c) {
        if (c == null) return CodecHint.UNKNOWN;
        StringBuilder sb = new StringBuilder();
        sb.append(c.name).append(' ').append(c.group).append(' ');
        String url = c.url == null ? "" : c.url;
        int q = url.indexOf('?');
        sb.append(q >= 0 ? url.substring(0, q) : url);
        boolean avc = false, hevc = false;
        String s = sb.toString().toLowerCase(java.util.Locale.ROOT);
        int i = 0;
        while (i < s.length()) {
            if (!Character.isLetterOrDigit(s.charAt(i))) { i++; continue; }
            int j = i;
            while (j < s.length() && Character.isLetterOrDigit(s.charAt(j))) j++;
            String tok = s.substring(i, j);
            if (tok.equals("hevc") || tok.equals("h265") || tok.equals("x265"))
                hevc = true;
            else if (tok.equals("avc") || tok.equals("h264") || tok.equals("x264"))
                avc = true;
            i = j;
        }
        if (avc && !hevc) return CodecHint.AVC;
        if (hevc && !avc) return CodecHint.HEVC;
        return CodecHint.UNKNOWN;
    }

    private static int codecRank(Channel c) {
        CodecHint h = codecHint(c);
        return h == CodecHint.AVC ? 0 : h == CodecHint.UNKNOWN ? 1 : 2;
    }

    /**
     * Truncate a health-ranked alternatives list to {@code cap}
     * without losing the codec escape hatch: if every kept copy
     * advertises HEVC and a non-HEVC copy exists beyond the cap, the
     * best such copy replaces the last kept HEVC copy. Order of the
     * rest is preserved; a list that already holds a non-HEVC copy
     * is truncated plainly.
     */
    public static List<Channel> protectNonHevc(List<Channel> ranked, int cap) {
        List<Channel> out = new ArrayList<>();
        if (ranked == null || cap <= 0) return out;
        for (Channel c : ranked) {
            if (out.size() >= cap) break;
            if (c != null) out.add(c);
        }
        if (ranked.size() <= cap) return out;
        for (Channel c : out)
            if (codecHint(c) != CodecHint.HEVC) return out;
        for (int i = cap; i < ranked.size(); i++) {
            Channel c = ranked.get(i);
            if (c != null && codecHint(c) != CodecHint.HEVC) {
                out.set(out.size() - 1, c);
                break;
            }
        }
        return out;
    }

    public static final class Candidate {
        public final Channel channel;
        public final double score;
        public final int state; // StreamScore.state: 0 ok/unknown, 1 suspect, 2 dead

        public Candidate(Channel channel, double score, int state) {
            this.channel = channel;
            this.score = score;
            this.state = state;
        }
    }

    /** Ordered, untried candidates; dead copies come last, never first. */
    public static List<Channel> order(List<Candidate> candidates, String currentUrl,
            Set<String> triedUrls, boolean differentSourceOnly, String currentSource) {
        return order(candidates, currentUrl, triedUrls,
                differentSourceOnly, currentSource, false);
    }

    /**
     * As {@link #order(List, String, Set, boolean, String)}, plus the
     * codec-failure order when {@code avoidHevc}: within the live and
     * dead classes, AVC copies first, unknown next, HEVC last (health
     * state and measured score break ties inside a codec class).
     */
    public static List<Channel> order(List<Candidate> candidates, String currentUrl,
            Set<String> triedUrls, boolean differentSourceOnly, String currentSource,
            boolean avoidHevc) {
        List<Candidate> live = new ArrayList<>();
        List<Candidate> dead = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        if (currentUrl != null && !currentUrl.isEmpty()) seen.add(currentUrl);
        if (triedUrls != null) seen.addAll(triedUrls);
        if (candidates != null) {
            for (Candidate c : candidates) {
                if (c == null || c.channel == null) continue;
                String url = c.channel.url;
                if (url == null || url.isEmpty() || !seen.add(url)) continue;
                if (differentSourceOnly && currentSource != null
                        && currentSource.equals(c.channel.sourceName)) continue;
                if (c.state >= 2) dead.add(c);
                else live.add(c);
            }
        }
        final boolean avoid = avoidHevc;
        Comparator<Candidate> byScore = new Comparator<Candidate>() {
            @Override public int compare(Candidate a, Candidate b) {
                if (avoid) {
                    int ra = codecRank(a.channel), rb = codecRank(b.channel);
                    if (ra != rb) return ra - rb;
                }
                if (a.state != b.state) return a.state - b.state;
                return Double.compare(b.score, a.score);
            }
        };
        Collections.sort(live, byScore);
        Collections.sort(dead, byScore);
        List<Channel> out = new ArrayList<>();
        for (Candidate c : live) out.add(c.channel);
        for (Candidate c : dead) out.add(c.channel);
        return out;
    }
}
