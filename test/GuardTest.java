package dev.layali.tv.guard;

import java.util.List;

/** Plain-Java checks for the guard core (no Android). Run with run_tests.ps1. */
public class GuardTest {
    static int pass, fail;

    static void check(String what, boolean ok) {
        if (ok) pass++;
        else { fail++; System.out.println("FAIL: " + what); }
    }

    public static void main(String[] a) {
        // ---- Redactor
        String r = Redactor.clean("GET http://user:p4ss@host.tv:8080/get.php?username=bob&password=s3cret&type=m3u");
        check("creds removed", !r.contains("p4ss") && !r.contains("s3cret") && !r.contains("bob"));
        check("host removed", !r.contains("host.tv"));
        check("scheme kept", r.contains("http://<host>"));
        r = Redactor.clean("https://srv.example.com/live/myuser/mypass/1234.ts");
        check("xtream path creds", !r.contains("myuser") && !r.contains("mypass") && r.contains("/live/***/***/1234.ts"));
        r = Redactor.clean("java.io.IOException: failed http://a.b/c?token=ABC123&x=1");
        check("token", !r.contains("ABC123") && r.contains("x=1"));
        check("null safe", Redactor.clean(null).isEmpty());
        check("truncates", Redactor.clean(new String(new char[1000]).replace('\0', 'x')).length() <= 401);
        check("keeps harmless text", Redactor.clean("stall 2.4s cause=NETWORK").equals("stall 2.4s cause=NETWORK"));
        String cr = Redactor.cleanReport("line1 user@mail.com 192.168.1.5:8080\nline2 http://h.tv:80/live/u/p/1.ts password=x");
        check("report email scrubbed", !cr.contains("user@mail.com"));
        check("report bare host scrubbed", !cr.contains("192.168.1.5"));
        check("report keeps lines", cr.contains("\n") && cr.startsWith("line1"));

        // ---- EventLog
        EventLog log = new EventLog(5);
        for (int i = 0; i < 8; i++) log.add(1000L * i * 10, Level.INFO, "t", "m" + i);
        check("ring cap", log.snapshot().size() == 5);
        check("ring keeps newest", log.snapshot().get(4).msg.equals("m7"));
        EventLog d = new EventLog(10);
        d.add(0, Level.WARN, "p", "same");
        d.add(1000, Level.WARN, "p", "same");
        d.add(2000, Level.WARN, "p", "same");
        check("dedupe", d.snapshot().size() == 1 && d.snapshot().get(0).repeat == 3);
        d.add(9000, Level.WARN, "p", "same");
        check("dedupe expires", d.snapshot().size() == 2);
        check("counters count every occurrence", d.get("level.warn") == 4 && d.get("tag.p") == 4);
        d.count("player.stall", 2);
        check("custom counter", d.get("player.stall") == 2);
        d.add(10000, Level.ERROR, "x", "http://u:p@h/live/a/b/1.ts");
        String rep = d.render("HEADER", 50);
        check("report has header", rep.startsWith("HEADER"));
        check("report redacted", !rep.contains(":p@") && !rep.contains("/a/b/"));
        final int[] sunk = {0};
        EventLog s = new EventLog(10);
        s.setSink(new EventLog.Sink() { public void write(Event e) { sunk[0]++; } });
        s.add(0, Level.INFO, "a", "x");
        s.add(100, Level.INFO, "a", "x");
        s.add(100, Level.INFO, "a", "y");
        check("sink sees distinct events only", sunk[0] == 2);
        d.clear();
        check("clear", d.snapshot().isEmpty() && d.get("level.warn") == 0);

        // ---- RollingSum
        RollingSum rs = new RollingSum(10_000);
        rs.add(0, 5);
        rs.add(4000, 3);
        check("rolling sum", rs.sum(5000) == 8);
        check("rolling expires", rs.sum(12_000) == 3);
        check("rolling empties", rs.sum(20_000) == 0);

        // ---- Diagnosis
        Diagnosis.Input i = new Diagnosis.Input();
        i.bufferedBeforeMs = 8000;
        check("healthy buffer, nothing else -> unknown", Diagnosis.classify(i) == Diagnosis.Cause.UNKNOWN);
        i.droppedFrames = 40;
        check("dropped frames -> decoder", Diagnosis.classify(i) == Diagnosis.Cause.DECODER);
        i.droppedFrames = 0;
        i.audioUnderruns = 2;
        check("underruns -> audio", Diagnosis.classify(i) == Diagnosis.Cause.AUDIO);
        i.audioUnderruns = 0;
        i.bufferedBeforeMs = 200;
        check("empty buffer -> network", Diagnosis.classify(i) == Diagnosis.Cause.NETWORK);
        i.bufferedBeforeMs = 8000;
        i.bandwidthBps = 3_000_000;
        i.videoBitrateBps = 5_000_000;
        check("bandwidth < 1.3x bitrate -> network", Diagnosis.classify(i) == Diagnosis.Cause.NETWORK);
        i.loadErrors = 1;
        check("load errors win -> server", Diagnosis.classify(i) == Diagnosis.Cause.SERVER);
        i.loadErrors = 0;
        i.bandwidthBps = 0;
        i.lowMemory = true;
        check("low memory", Diagnosis.classify(i) == Diagnosis.Cause.MEMORY);
        i.lowMemory = false;
        i.uiBlocks = 1;
        check("ui blocked", Diagnosis.classify(i) == Diagnosis.Cause.UI);

        // ---- BufferProfile
        check("ladder valid for DefaultLoadControl", valid(BufferProfile.LADDER));
        BufferProfile c = BufferProfile.LADDER[2].capped(128L * 1024 * 1024);
        check("capped to quarter of heap", c.sizeMb == 32);
        check("cap floor 16MB", BufferProfile.LADDER[0].capped(8L * 1024 * 1024).sizeMb == 16);
        check("cap never raises", BufferProfile.LADDER[0].capped(1024L * 1024 * 1024).sizeMb == 24);

        // ---- Watchdog
        Watchdog w = new Watchdog();
        check("starts level 0", w.level() == 0);
        check("first stall -> none", w.onStall(0, Diagnosis.Cause.NETWORK) == Watchdog.Action.NONE);
        check("second stall in window -> bump", w.onStall(20_000, Diagnosis.Cause.NETWORK) == Watchdog.Action.BUMP_BUFFER);
        check("level 1", w.level() == 1);
        check("bump needs two fresh stalls", w.onStall(25_000, Diagnosis.Cause.NETWORK) == Watchdog.Action.NONE);
        check("next bump after cooldown", w.onStall(45_000, Diagnosis.Cause.UNKNOWN) == Watchdog.Action.BUMP_BUFFER);
        check("level 2 = max", w.level() == 2);
        w.onStall(50_000, Diagnosis.Cause.NETWORK);
        w.onStall(55_000, Diagnosis.Cause.NETWORK);
        check("at max, third stall -> reconnect", w.onStall(60_000, Diagnosis.Cause.NETWORK) == Watchdog.Action.RECONNECT);
        check("reconnect cooldown", w.onStall(61_000, Diagnosis.Cause.NETWORK) == Watchdog.Action.NONE);
        Watchdog dv = new Watchdog();
        check("decoder stalls never bump", dv.onStall(0, Diagnosis.Cause.DECODER) == Watchdog.Action.NONE
                && dv.onStall(1000, Diagnosis.Cause.DECODER) == Watchdog.Action.NONE && dv.level() == 0);
        check("3 device stalls -> alert once", dv.onStall(2000, Diagnosis.Cause.DECODER) == Watchdog.Action.ALERT_DEVICE
                && dv.onStall(3000, Diagnosis.Cause.DECODER) == Watchdog.Action.NONE);
        dv.onChannelChanged();
        check("channel change re-arms device alert",
                dv.onStall(4000, Diagnosis.Cause.AUDIO) == Watchdog.Action.NONE);
        check("quiet steps down", w.onQuiet(61_000 + 301_000) && w.level() == 1);
        check("quiet does not step below 0", !new Watchdog().onQuiet(10_000_000));
        check("profile follows level", w.profile() == BufferProfile.LADDER[1]);

        System.out.println("GUARD RESULT: " + pass + " passed, " + fail + " failed");
        System.exit(fail == 0 ? 0 : 1);
    }

    static boolean valid(BufferProfile[] l) {
        for (BufferProfile p : l) {
            if (p.playMs > p.minMs || p.rebufMs > p.minMs || p.maxMs < p.minMs || p.sizeMb <= 0) return false;
        }
        return true;
    }
}
