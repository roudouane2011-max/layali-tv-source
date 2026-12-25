package dev.layali.tv;

import java.util.ArrayList;
import java.util.List;

/** Auto-best playback server + manual alternative, one active source. */
public final class PlaybackSourcePolicyTest {
    private static int checks, fails;

    private static void ok(boolean cond, String what) {
        checks++;
        if (!cond) { fails++; System.out.println("FAIL " + what); }
    }

    private static FallbackPolicy.Candidate cand(String url, String src,
            double score, int state) {
        return new FallbackPolicy.Candidate(
                new Channel("A", url, "News", "").withSource(src), score, state);
    }

    public static void main(String[] args) {
        Channel opened = new Channel("A", "http://a/x.m3u8", "News", "")
                .withSource("s1");

        List<FallbackPolicy.Candidate> equal = new ArrayList<>();
        equal.add(cand("http://a/x.m3u8", "s1", 50, 0));
        equal.add(cand("http://b/x.m3u8", "s2", 50, 0));
        ok(PlaybackSourcePolicy.chooseInitial(opened, equal, null) == opened,
                "equal copies keep the opened one (no probing)");

        List<FallbackPolicy.Candidate> unmeasured = new ArrayList<>();
        unmeasured.add(cand("http://a/x.m3u8", "s1", 90, 0));
        unmeasured.add(cand("http://b/x.m3u8", "s2", 50, 0));
        ok(PlaybackSourcePolicy.chooseInitial(opened, unmeasured, null) == opened,
                "unmeasured copy never steals from measured-good");

        List<FallbackPolicy.Candidate> suspect = new ArrayList<>();
        suspect.add(cand("http://a/x.m3u8", "s1", 20, 1));
        suspect.add(cand("http://b/x.m3u8", "s2", 50, 0));
        Channel moved = PlaybackSourcePolicy.chooseInitial(opened, suspect, null);
        ok("http://b/x.m3u8".equals(moved.url),
                "suspect opened copy yields to healthier copy");
        ok(PlaybackSourcePolicy.moved(opened, moved), "moved() reports the switch");

        List<FallbackPolicy.Candidate> dead = new ArrayList<>();
        dead.add(cand("http://a/x.m3u8", "s1", 0, 2));
        dead.add(cand("http://b/x.m3u8", "s2", 10, 1));
        dead.add(cand("http://c/x.m3u8", "s3", 50, 0));
        ok("http://c/x.m3u8".equals(
                PlaybackSourcePolicy.chooseInitial(opened, dead, null).url),
                "dead opened copy yields to healthiest, not merely suspect");

        List<FallbackPolicy.Candidate> clear = new ArrayList<>();
        clear.add(cand("http://a/x.m3u8", "s1", 40, 0));
        clear.add(cand("http://b/x.m3u8", "s2", 90, 0));
        ok("http://b/x.m3u8".equals(
                PlaybackSourcePolicy.chooseInitial(opened, clear, null).url),
                "clearly better measured copy wins");

        List<FallbackPolicy.Candidate> slight = new ArrayList<>();
        slight.add(cand("http://a/x.m3u8", "s1", 60, 0));
        slight.add(cand("http://b/x.m3u8", "s2", 70, 0));
        ok(PlaybackSourcePolicy.chooseInitial(opened, slight, null) == opened,
                "slightly better copy does not move playback");

        ok("http://b/x.m3u8".equals(PlaybackSourcePolicy.chooseInitial(
                opened, equal, "http://b/x.m3u8").url),
                "manual alternative wins over auto");
        ok(PlaybackSourcePolicy.chooseInitial(
                opened, equal, "http://gone/x.m3u8") == opened,
                "vanished manual copy falls back to opened, not a guess");
        ok(PlaybackSourcePolicy.chooseInitial(opened, null, null) == opened,
                "no candidates keeps opened");
        ok(PlaybackSourcePolicy.chooseInitial(null, equal, null) == null,
                "null opened is null");

        System.out.println("PlaybackSourcePolicyTest: " + checks
                + " checks, " + fails + " failed");
        if (fails > 0) System.exit(1);
    }
}
