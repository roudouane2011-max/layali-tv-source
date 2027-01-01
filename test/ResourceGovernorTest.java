package dev.layali.tv;

/** Resource Governor: account lease, breaker, fingerprints, image TTL, subs. */
public final class ResourceGovernorTest {
    private static int checks, fails;
    private static void ok(boolean c, String w) {
        checks++; if (!c) { fails++; System.out.println("FAIL " + w); }
    }
    public static void main(String[] args) {
        String xtream = "http://panel.example:8080/live/user1/pass1/123.ts";
        String m3u = "http://panel.example:8080/get.php?username=user1&password=pass1&type=m3u_plus";
        String other = "http://panel.example:8080/live/user2/pass2/123.ts";
        String otherHost = "http://else.example/live/user1/pass1/123.ts";
        ok(ResourceGovernor.sameAccount(xtream, m3u),
                "xtream and m3u of one account match");
        ok(!ResourceGovernor.sameAccount(xtream, other),
                "different user on same panel differs");
        ok(!ResourceGovernor.sameAccount(xtream, otherHost),
                "different host differs");
        ok(!ResourceGovernor.accountKey(xtream).contains("pass1")
                && !ResourceGovernor.accountKey(xtream).contains("user1"),
                "account key carries no credential");
        ok(ResourceGovernor.accountKey("").isEmpty(), "empty url no account");

        ResourceGovernor.Breaker b = new ResourceGovernor.Breaker();
        String acct = ResourceGovernor.accountKey(xtream);
        b.recordLimit(acct, 1_000_000L);
        ok(b.remainingMs(acct, 1_000_000L) == 60_000L, "first limit 60s");
        b.recordLimit(acct, 1_030_000L);
        ok(b.remainingMs(acct, 1_030_000L) == 300_000L, "repeat limit 5min");
        b.recordSuccess(acct);
        ok(b.remainingMs(acct, 1_030_000L) == 0, "success closes breaker");

        ok(ResourceGovernor.sourceFingerprint(m3u, "", "")
                .equals(ResourceGovernor.sourceFingerprint(xtream, "", "")),
                "duplicate account fingerprint equal");
        ok(!ResourceGovernor.sourceFingerprint(other, "", "")
                .equals(ResourceGovernor.sourceFingerprint(xtream, "", "")),
                "other account fingerprint differs");

        ok(ResourceGovernor.imageNegativeTtlMs(404) == 7L * 24 * 3600_000L,
                "404 negative 7 days");
        ok(ResourceGovernor.imageNegativeTtlMs(429) == 3600_000L
                && ResourceGovernor.imageHostWide(429), "429 host-wide 1h");
        ok(ResourceGovernor.imageNegativeTtlMs(500) == 60_000L,
                "transient image failure 60s");

        ok(ResourceGovernor.subtitleState(false, false, false)
                == ResourceGovernor.SubState.NOT_CONFIGURED, "subs not configured");
        ok(ResourceGovernor.subtitleState(true, true, false)
                == ResourceGovernor.SubState.NO_ARABIC, "subs no arabic stated");
        ok(ResourceGovernor.subtitleState(true, true, true)
                == ResourceGovernor.SubState.FOUND, "subs arabic found");
        ok(SubtitleFetcher.subStatusText(SubtitleFetcher.SUB_NO_ARABIC, "en")
                .contains("en"), "no-arabic status lists attached");

        System.out.println("ResourceGovernorTest: " + checks + " checks, "
                + fails + " failed");
        if (fails > 0) System.exit(1);
    }
}
