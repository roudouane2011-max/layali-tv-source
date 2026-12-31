package dev.layali.tv;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Visible-channel probe policy (owner v1.145): dead only after
 * 2 definitive / 3 timeouts, 403/429/456 never dead, disaster guard,
 * active-source last, markers skipped, hash-only storage keys.
 */
public final class LiveProbePolicyTest {
    private static int passed, failed;

    private static void check(String name, boolean ok) {
        if (ok) passed++;
        else { failed++; System.out.println("FAIL: " + name); }
    }

    private static String read(String rel) {
        try {
            return new String(Files.readAllBytes(Paths.get(rel)),
                    StandardCharsets.UTF_8);
        } catch (Exception e) { return ""; }
    }

    private static Channel ch(String name, String url, String source) {
        return new Channel(name, url, "News", "", "", "", "", "", source);
    }

    public static void main(String[] args) {
        long now = 1_800_000_000_000L;

        // ---- classification: only 404/410 definitive
        check("200 alive", LiveProbePolicy.classifyHttp(200)
                == LiveProbePolicy.Outcome.ALIVE);
        check("206 alive (range)", LiveProbePolicy.classifyHttp(206)
                == LiveProbePolicy.Outcome.ALIVE);
        check("404 definitive", LiveProbePolicy.classifyHttp(404)
                == LiveProbePolicy.Outcome.DEFINITIVE);
        check("410 definitive", LiveProbePolicy.classifyHttp(410)
                == LiveProbePolicy.Outcome.DEFINITIVE);
        check("403 unknown never dead", LiveProbePolicy.classifyHttp(403)
                == LiveProbePolicy.Outcome.UNKNOWN);
        check("429 unknown never dead", LiveProbePolicy.classifyHttp(429)
                == LiveProbePolicy.Outcome.UNKNOWN);
        check("456 conn-limit unknown never dead",
                LiveProbePolicy.classifyHttp(456)
                        == LiveProbePolicy.Outcome.UNKNOWN);
        check("500 unknown", LiveProbePolicy.classifyHttp(500)
                == LiveProbePolicy.Outcome.UNKNOWN);
        check("timeout failure", LiveProbePolicy.classifyFailure(
                LiveProbePolicy.Failure.TIMEOUT)
                == LiveProbePolicy.Outcome.TIMEOUT);
        check("connect failure definitive", LiveProbePolicy.classifyFailure(
                LiveProbePolicy.Failure.CONNECT)
                == LiveProbePolicy.Outcome.DEFINITIVE);
        check("other failure unknown", LiveProbePolicy.classifyFailure(
                LiveProbePolicy.Failure.OTHER)
                == LiveProbePolicy.Outcome.UNKNOWN);

        // ---- dead thresholds: 2 definitive / 3 timeouts, never 1
        LiveProbePolicy.Record r = LiveProbePolicy.apply(null,
                LiveProbePolicy.Outcome.DEFINITIVE, now);
        check("one definitive not dead", !r.dead());
        r = LiveProbePolicy.apply(r, LiveProbePolicy.Outcome.DEFINITIVE, now);
        check("two definitive dead", r.dead());
        LiveProbePolicy.Record t = null;
        for (int i = 0; i < 2; i++)
            t = LiveProbePolicy.apply(t, LiveProbePolicy.Outcome.TIMEOUT, now);
        check("two timeouts not dead", !t.dead());
        t = LiveProbePolicy.apply(t, LiveProbePolicy.Outcome.TIMEOUT, now);
        check("three timeouts dead", t.dead());
        // Unknown never counts and never resets, however often.
        LiveProbePolicy.Record u = LiveProbePolicy.apply(null,
                LiveProbePolicy.Outcome.DEFINITIVE, now);
        for (int i = 0; i < 5; i++)
            u = LiveProbePolicy.apply(u, LiveProbePolicy.Outcome.UNKNOWN, now);
        check("unknowns never kill, never reset",
                !u.dead() && u.definitiveFails == 1);
        // Alive resets both counters.
        LiveProbePolicy.Record a = LiveProbePolicy.apply(u,
                LiveProbePolicy.Outcome.ALIVE, now);
        check("alive resets", a.definitiveFails == 0 && a.timeoutFails == 0
                && !a.dead());

        // ---- disaster guard: >50% batch dead hides none
        check("disaster 31/60", LiveProbePolicy.disaster(60, 31));
        check("no disaster 30/60", !LiveProbePolicy.disaster(60, 30));
        check("disaster 2/3", LiveProbePolicy.disaster(3, 2));
        check("no disaster empty", !LiveProbePolicy.disaster(0, 0));

        // ---- eligibility: markers skipped, http(s) only
        check("http eligible", LiveProbePolicy.eligible("http://h/live/1.ts"));
        check("https eligible", LiveProbePolicy.eligible("https://h/live/1.ts"));
        check("stalker skipped", !LiveProbePolicy.eligible("stalker://abc"));
        check("stremio skipped", !LiveProbePolicy.eligible("stremio://abc"));
        check("null skipped", !LiveProbePolicy.eligible(null));

        // ---- hash key: stable, 64 hex, no credential material
        String url = "http://h/live/user1/pass1/1.ts";
        String hash = LiveProbePolicy.hashKey(url);
        check("hash stable", hash.equals(LiveProbePolicy.hashKey(url)));
        check("hash sha256 hex", hash.length() == 64
                && hash.matches("[0-9a-f]{64}"));
        check("hash hides credentials", !hash.contains("user1")
                && !hash.contains("pass1"));
        check("host key strips userinfo",
                "http://h:8080".equals(LiveProbePolicy.hostKey(
                        "http://user1:pass1@h:8080/live/1.ts?x=1")));

        // ---- record encode/decode roundtrip, corrupt -> null
        LiveProbePolicy.Record enc = new LiveProbePolicy.Record(1, 2, now);
        LiveProbePolicy.Record dec =
                LiveProbePolicy.Record.decode(enc.encode());
        check("record roundtrip", dec != null && dec.definitiveFails == 1
                && dec.timeoutFails == 2 && dec.lastProbeMs == now);
        check("record corrupt null",
                LiveProbePolicy.Record.decode("junk") == null
                        && LiveProbePolicy.Record.decode(null) == null);

        // ---- cooldowns: dead never re-probed, alive stands 6h
        check("no record probes", LiveProbePolicy.shouldProbe(null, now));
        check("dead never re-probed", !LiveProbePolicy.shouldProbe(
                new LiveProbePolicy.Record(2, 0, now - 86_400_000L), now));
        check("alive in ttl skipped", !LiveProbePolicy.shouldProbe(
                new LiveProbePolicy.Record(0, 0, now - 60_000L), now));
        check("alive past ttl probes", LiveProbePolicy.shouldProbe(
                new LiveProbePolicy.Record(0, 0,
                        now - LiveProbePolicy.ALIVE_TTL_MS), now));
        check("fail in ttl skipped", !LiveProbePolicy.shouldProbe(
                new LiveProbePolicy.Record(1, 0, now - 60_000L), now));
        check("fail past ttl probes", LiveProbePolicy.shouldProbe(
                new LiveProbePolicy.Record(1, 0,
                        now - LiveProbePolicy.FAIL_TTL_MS), now));

        // ---- plan: active-source last, dedupe, markers, cap
        List<Channel> visible = new ArrayList<>();
        visible.add(ch("A1", "http://a/live/1.ts", "Active"));
        visible.add(ch("B1", "http://b/live/1.ts", "Other"));
        visible.add(ch("A2", "http://a/live/2.ts", "Active"));
        visible.add(ch("B1dup", "http://b/live/1.ts", "Other"));
        visible.add(ch("S", "stalker://x", "Other"));
        visible.add(ch("C1", "http://c/live/1.ts", "Other"));
        List<Channel> plan = LiveProbePolicy.plan(visible, "Active",
                new HashMap<String, LiveProbePolicy.Record>(), now, 60);
        check("plan dedupes + skips marker", plan.size() == 4);
        check("plan active-source last",
                "B1".equals(plan.get(0).name)
                        && "C1".equals(plan.get(1).name)
                        && "A1".equals(plan.get(2).name)
                        && "A2".equals(plan.get(3).name));
        check("plan cap", LiveProbePolicy.plan(visible, "Active",
                null, now, 2).size() == 2);
        Map<String, LiveProbePolicy.Record> recs = new HashMap<>();
        recs.put(LiveProbePolicy.hashKey("http://b/live/1.ts"),
                new LiveProbePolicy.Record(0, 0, now));
        check("plan skips cooldown", LiveProbePolicy.plan(visible, "Active",
                recs, now, 60).size() == 3);

        // ---- wiring (source-level, same style as TopBarTest)
        String pkg = "app/src/main/java/dev/layali/tv/";
        String probe = read(pkg + "ChannelHealthProbe.java");
        String live = read(pkg + "LiveActivity.java");
        String catalog = read(pkg + "Catalog.java");
        check("probe 2 threads per-host 1", probe.contains("MAX_THREADS")
                && probe.contains("PER_HOST")
                && LiveProbePolicy.MAX_THREADS == 2
                && LiveProbePolicy.PER_HOST == 1);
        check("probe range get small", probe.contains("\"Range\"")
                && probe.contains("RANGE_BYTES"));
        check("probe separate prefs capped", probe.contains("\"live_probe\"")
                && probe.contains("MAX_RECORDS"));
        check("probe cancel + playback stop",
                probe.contains("cancelAll()")
                        && catalog.contains("ChannelHealthProbe.cancelAll()")
                        && live.contains("ChannelHealthProbe.cancelAll()"));
        check("live refresh snapshot onResume",
                live.contains("ChannelHealthProbe.refreshSnapshot(this)"));
        check("live hide via hideUnavailable grid+counters",
                live.contains("deadForHide(c, exemptKey)")
                        && live.contains("hideUnavailable()"));
        check("live focused card exempt + focus by key",
                live.contains("focusedCardKey()")
                        && live.contains("focusKey.equals(out.get(i).key())"));

        System.out.println("LiveProbePolicyTest: " + passed + " passed, "
                + failed + " failed");
        if (failed > 0) System.exit(1);
    }
}
