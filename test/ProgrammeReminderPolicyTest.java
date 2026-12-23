package dev.layali.tv;

/** EPG programme reminder rules: timing, encode/decode, malformed records. */
public final class ProgrammeReminderPolicyTest {
    private static int checks, fails;

    private static void ok(boolean cond, String what) {
        checks++;
        if (!cond) { fails++; System.out.println("FAIL " + what); }
    }

    public static void main(String[] args) {
        long now = 1_800_000_000_000L;
        long start = now + 60 * 60_000L;
        long end = start + 30 * 60_000L;

        ok(ProgrammeReminderPolicy.REMIND_BEFORE_MS == 300_000L, "remind 5 minutes before");
        ok(ProgrammeReminderPolicy.fireAt(start) == start - 300_000L, "fire time = start - 5min");
        ok(ProgrammeReminderPolicy.canSet(start, now), "future programme can be reminded");
        ok(!ProgrammeReminderPolicy.canSet(now + 60_000L, now), "too close to start is rejected");
        ok(!ProgrammeReminderPolicy.canSet(now - 60_000L, now), "past programme rejected");
        ok(!ProgrammeReminderPolicy.canSet(0, now), "zero start rejected");

        ok(ProgrammeReminderPolicy.shouldFire(start, end,
                        ProgrammeReminderPolicy.fireAt(start)), "fires at the alarm time");
        ok(ProgrammeReminderPolicy.shouldFire(start, end, start + 1000L), "fires late, still before end");
        ok(!ProgrammeReminderPolicy.shouldFire(start, end, end), "does not fire after the end");
        ok(!ProgrammeReminderPolicy.shouldFire(start, end, now), "does not fire early");

        String key = "Channel One\u0001News";
        String enc = ProgrammeReminderPolicy.encode(key, "Channel One", start, end, "Film | Part 1");
        String[] d = ProgrammeReminderPolicy.decode(enc);
        ok(d != null, "record decodes");
        ok(d != null && key.equals(d[0]), "channel key round-trip");
        ok(d != null && "Channel One".equals(d[1]), "channel name round-trip");
        ok(d != null && Long.parseLong(d[2]) == start && Long.parseLong(d[3]) == end, "times round-trip");
        ok(d != null && d[4].contains("Part 1") && !d[4].contains("|"),
                "pipe in title cleaned, no field shift");

        ok(ProgrammeReminderPolicy.decode(null) == null, "null rejected");
        ok(ProgrammeReminderPolicy.decode("a|b|c") == null, "short record rejected");
        ok(ProgrammeReminderPolicy.decode("k|n|x|y|t") == null, "bad times rejected");
        ok(ProgrammeReminderPolicy.decode("k|n|10|5|t") == null, "end before start rejected");

        ok((key + "|" + start).equals(ProgrammeReminderPolicy.id(key, start)), "id is key+start");

        System.out.println("ProgrammeReminderPolicyTest: " + checks + " checks, " + fails + " failed");
        if (fails > 0) System.exit(1);
    }
}
