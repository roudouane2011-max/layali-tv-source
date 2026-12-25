package dev.layali.tv;

import java.util.List;

/**
 * Which ONE copy of a title actually plays (owner decision
 * 2026-12-24: automatic best playback server, manual alternative,
 * one active source). Pure and JVM-tested.
 *
 * Auto-best is deliberately conservative: it only moves playback
 * away from the copy the viewer opened when measured health says
 * that copy is suspect/dead, or another copy is measured clearly
 * better. An unmeasured copy (neutral score) never steals playback
 * from a measured-good one, and equal copies keep the opened one —
 * no probing of dozens of sources, exactly one stream opens.
 * A manual pick always wins over auto.
 */
public final class PlaybackSourcePolicy {
    private PlaybackSourcePolicy() {}

    /** Score gap that counts as "clearly better" (StreamScore 0..100). */
    public static final double CLEAR_MARGIN = 25.0;

    /**
     * Initial copy to play. {@code candidates} includes the opened
     * copy itself; returns it unchanged unless auto-best (or the
     * manual URL) says otherwise. Null only when there is nothing.
     */
    public static Channel chooseInitial(Channel opened,
            List<FallbackPolicy.Candidate> candidates, String manualUrl) {
        if (opened == null) return null;
        if (candidates == null || candidates.isEmpty()) return opened;
        // Manual alternative wins, when that copy still exists.
        if (manualUrl != null && !manualUrl.isEmpty()) {
            for (FallbackPolicy.Candidate c : candidates) {
                if (c != null && c.channel != null
                        && manualUrl.equals(c.channel.url))
                    return c.channel;
            }
            return opened; // manual copy vanished: opened, not a guess
        }
        FallbackPolicy.Candidate openedCand = null;
        FallbackPolicy.Candidate best = null;
        for (FallbackPolicy.Candidate c : candidates) {
            if (c == null || c.channel == null
                    || c.channel.url == null || c.channel.url.isEmpty())
                continue;
            if (c.channel.url.equals(opened.url)) openedCand = c;
            if (best == null || c.state < best.state
                    || (c.state == best.state && c.score > best.score))
                best = c;
        }
        if (best == null || best.channel.url.equals(opened.url))
            return opened;
        if (openedCand == null) return opened;
        // Move only on measured evidence: opened copy suspect/dead
        // while best is healthier, or best measured clearly better
        // in the same health class.
        if (best.state < openedCand.state) return best.channel;
        if (best.state == openedCand.state
                && best.score - openedCand.score >= CLEAR_MARGIN)
            return best.channel;
        return opened;
    }

    /** True when the choice moved playback to another source copy. */
    public static boolean moved(Channel opened, Channel chosen) {
        return opened != null && chosen != null
                && opened.url != null && !opened.url.equals(chosen.url);
    }
}
