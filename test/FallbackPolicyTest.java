package dev.layali.tv;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** Source fallback ranking: StreamScore order, tried/current skipped, dead last. */
public final class FallbackPolicyTest {
    private static int checks, fails;

    private static void ok(boolean cond, String what) {
        checks++;
        if (!cond) { fails++; System.out.println("FAIL " + what); }
    }

    public static void main(String[] args) {
        Channel a = new Channel("A", "http://a/live.m3u8", "News", "").withSource("s1");
        Channel b = new Channel("A", "http://b/live.m3u8", "News", "").withSource("s2");
        Channel c = new Channel("A", "http://c/live.m3u8", "News", "").withSource("s3");
        Channel dead = new Channel("A", "http://d/live.m3u8", "News", "").withSource("s4");

        List<FallbackPolicy.Candidate> cands = new ArrayList<>();
        cands.add(new FallbackPolicy.Candidate(a, 80, 0));
        cands.add(new FallbackPolicy.Candidate(b, 30, 0));
        cands.add(new FallbackPolicy.Candidate(c, 95, 1));
        cands.add(new FallbackPolicy.Candidate(dead, 99, 2));
        Set<String> tried = new HashSet<>(Arrays.asList("http://a/live.m3u8"));

        List<Channel> out = FallbackPolicy.order(cands, "http://a/live.m3u8", tried, false, "s1");
        ok(out.size() == 3, "current and tried skipped (got " + out.size() + ")");
        ok(out.get(0) == b, "healthy before suspect");
        ok(out.get(1) == c, "suspect before dead");
        ok(out.get(2) == dead, "dead copy last, not dropped");

        List<Channel> diff = FallbackPolicy.order(cands, "http://a/live.m3u8",
                new HashSet<String>(), true, "s1");
        ok(diff.size() == 3, "different-source keeps the other sources");
        ok(diff.get(0) == b, "highest-score other source first");

        List<Channel> sameOnly = FallbackPolicy.order(cands, "", new HashSet<String>(),
                true, "s2");
        ok(!sameOnly.contains(b), "same source skipped for limit failover");

        List<FallbackPolicy.Candidate> dup = new ArrayList<>();
        dup.add(new FallbackPolicy.Candidate(a, 50, 0));
        dup.add(new FallbackPolicy.Candidate(new Channel("A", "http://a/live.m3u8", "News", ""), 70, 0));
        ok(FallbackPolicy.order(dup, null, null, false, null).size() == 1,
                "duplicate URL kept once");

        ok(FallbackPolicy.order(null, null, null, false, null).isEmpty(), "null list is empty");
        ok(FallbackPolicy.order(cands, null, null, false, null).get(0) == dead
                        == false, "healthy outranks dead without exclusions");

        System.out.println("FallbackPolicyTest: " + checks + " checks, " + fails + " failed");
        if (fails > 0) System.exit(1);
    }
}
