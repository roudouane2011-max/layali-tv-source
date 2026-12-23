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
 */
public final class FallbackPolicy {

    private FallbackPolicy() {}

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
        Comparator<Candidate> byScore = new Comparator<Candidate>() {
            @Override public int compare(Candidate a, Candidate b) {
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
