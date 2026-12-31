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

        // ---- codec hint + avoidHevc order (v1.145)
        Channel hevc = new Channel("A HEVC", "http://h1/live/1.ts", "News", "");
        Channel avc = new Channel("A H264", "http://h2/live/1.ts", "News", "");
        Channel unk = new Channel("A", "http://h3/live/1.ts", "News", "");
        Channel both = new Channel("A HEVC H264", "http://h4/live/1.ts", "News", "");
        ok(FallbackPolicy.codecHint(hevc) == FallbackPolicy.CodecHint.HEVC,
                "hint hevc");
        ok(FallbackPolicy.codecHint(avc) == FallbackPolicy.CodecHint.AVC,
                "hint avc");
        ok(FallbackPolicy.codecHint(unk) == FallbackPolicy.CodecHint.UNKNOWN,
                "hint unknown");
        ok(FallbackPolicy.codecHint(both) == FallbackPolicy.CodecHint.UNKNOWN,
                "hint ambiguous unknown");
        ok(FallbackPolicy.codecHint(new Channel("A",
                "http://h/live/x265/1.ts?token=hevc", "News", ""))
                == FallbackPolicy.CodecHint.HEVC, "hint url path token");
        ok(FallbackPolicy.codecHint(new Channel("A",
                "http://h/live/1.ts?codec=hevc", "News", ""))
                == FallbackPolicy.CodecHint.UNKNOWN, "hint ignores query");

        List<FallbackPolicy.Candidate> codec = new ArrayList<>();
        codec.add(new FallbackPolicy.Candidate(hevc, 99, 0));
        codec.add(new FallbackPolicy.Candidate(unk, 50, 0));
        codec.add(new FallbackPolicy.Candidate(avc, 10, 0));
        Channel deadAvc = new Channel("A AVC", "http://h5/live/1.ts", "News", "");
        codec.add(new FallbackPolicy.Candidate(deadAvc, 99, 2));
        List<Channel> avoided = FallbackPolicy.order(codec, null, null,
                false, null, true);
        ok(avoided.get(0) == avc, "avoidHevc avc first despite score");
        ok(avoided.get(1) == unk, "avoidHevc unknown second");
        ok(avoided.get(2) == hevc, "avoidHevc hevc last live");
        ok(avoided.get(3) == deadAvc, "avoidHevc dead still last overall");
        ok(FallbackPolicy.order(codec, null, null, false, null).get(0) == hevc,
                "plain order unchanged (score first)");

        // ---- alternatives truncation protects non-HEVC
        List<Channel> ranked = new ArrayList<>();
        for (int i = 0; i < 4; i++)
            ranked.add(new Channel("A HEVC", "http://x" + i + "/live/1.ts",
                    "News", ""));
        ranked.add(avc);
        List<Channel> kept = FallbackPolicy.protectNonHevc(ranked, 4);
        ok(kept.size() == 4 && kept.contains(avc),
                "truncation to 4 keeps the avc copy");
        List<Channel> mixed = new ArrayList<>(ranked);
        mixed.set(1, unk);
        ok(FallbackPolicy.protectNonHevc(mixed, 4).get(3) == ranked.get(3),
                "non-hevc already kept: plain truncation");

        System.out.println("FallbackPolicyTest: " + checks + " checks, " + fails + " failed");
        if (fails > 0) System.exit(1);
    }
}
