package dev.layali.tv;

/**
 * Play compliance flag and digest-failure guards.
 *
 * Two audit findings from 2026-12-28:
 *
 * 1. Distribution.PLAY used to be read reflectively with a catch-all that
 *    returned false. A broken reflective read therefore produced a Play
 *    APK with the built-in catalogue, the self-updater, team crests and the
 *    diagnostics auto-enable all ACTIVE — the exact set of things that block
 *    Play review. It is now a direct compile-time constant, so there is no
 *    path that can fail open. This test pins the constant and, through the
 *    gate's BuildConfig stub, proves the class compiles without reflection.
 *
 * 2. SbCrypto.sha256Hex()/hmacHex() return "" on failure. Two empty digests
 *    compare equal, which in SbSync's change hash meant "nothing changed"
 *    (a real change is never pushed) and in SyncKeyPolicy meant two distinct
 *    accounts/keys could share one storage suffix or one migration tag.
 */
public final class ComplianceFlagTest {
    private static int checks, fails;

    private static void ok(boolean cond, String what) {
        checks++;
        if (!cond) {
            fails++;
            System.out.println("FAIL " + what);
        }
    }

    /** Same scan tools/gate.sh check 10 runs, from inside the suite. */
    private static String readRepoFile(String rel) throws Exception {
        java.io.File f = new java.io.File(rel);
        if (!f.isFile()) f = new java.io.File("../" + rel);
        if (!f.isFile()) return null;
        java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
        byte[] buf = new byte[8192];
        int n;
        try (java.io.InputStream in = new java.io.FileInputStream(f)) {
            while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
        }
        return new String(out.toByteArray(), "UTF-8");
    }

    private static String stripComments(String s) {
        StringBuilder out = new StringBuilder(s.length());
        int i = 0, n = s.length();
        boolean line = false, block = false, str = false, chr = false;
        while (i < n) {
            char c = s.charAt(i);
            char d = i + 1 < n ? s.charAt(i + 1) : '\0';
            if (line) { if (c == '\n') { line = false; out.append(c); } i++; continue; }
            if (block) {
                if (c == '*' && d == '/') { block = false; i += 2; continue; }
                if (c == '\n') out.append(c);
                i++; continue;
            }
            if (str || chr) {
                out.append(c);
                if (c == '\\' && i + 1 < n) { out.append(d); i += 2; continue; }
                if ((str && c == '"') || (chr && c == '\'')) { str = false; chr = false; }
                i++; continue;
            }
            if (c == '/' && d == '/') { line = true; i += 2; continue; }
            if (c == '/' && d == '*') { block = true; i += 2; continue; }
            if (c == '"') { str = true; out.append(c); i++; continue; }
            if (c == '\'') { chr = true; out.append(c); i++; continue; }
            out.append(c); i++;
        }
        return out.toString();
    }

    public static void main(String[] args) throws Exception {
        // ---- 1) the flag is a plain constant ----
        ok(Distribution.PLAY == BuildConfig.PLAY,
                "Distribution.PLAY mirrors BuildConfig.PLAY exactly");
        ok(!BuildConfig.PLAY,
                "gate compiles the direct flavour (stub PLAY=false)");
        ok(Distribution.adultFilterDefault() == (BuildConfig.PLAY ? 1 : 0),
                "adult filter default follows the flag, not a guess");

        // ---- 2) no reflective read can have crept back ----
        String src = readRepoFile("app/src/main/java/dev/layali/tv/Distribution.java");
        if (src != null) {
            String code = stripComments(src);
            ok(!code.contains("Class.forName"),
                    "Distribution does not use Class.forName");
            ok(!code.contains("getField("),
                    "Distribution does not use reflection field lookup");
            ok(!code.contains("catch (Throwable)") && !code.contains("catch (Throwable t)"),
                    "Distribution swallows nothing");
            ok(code.contains("BuildConfig.PLAY"),
                    "Distribution reads BuildConfig.PLAY directly");
        } else {
            System.out.println("NOTE: Distribution.java not found from this cwd; "
                    + "source scan skipped (gate check 10 covers it in CI)");
        }

        // ---- 3) digest validity gate ----
        ok(!SbCrypto.isValidDigest(null), "null is not a digest");
        ok(!SbCrypto.isValidDigest(""), "empty (the failure marker) is not a digest");
        ok(!SbCrypto.isValidDigest("abcd"), "short string is not a digest");
        String real = SbCrypto.sha256Hex("layali");
        ok(SbCrypto.isValidDigest(real), "a real sha256 hex is a digest");
        ok(real.length() == 64, "sha256 hex is 64 chars");

        // ---- 4) key policy must not collapse on a failed digest ----
        String a = SyncKeyPolicy.accountSuffix("account-alpha");
        String b = SyncKeyPolicy.accountSuffix("account-beta");
        ok(!a.isEmpty() && !b.isEmpty(), "account suffix is never empty");
        ok(!a.equals(b), "distinct accounts get distinct suffixes");
        ok(!SyncKeyPolicy.accountSuffix(null).isEmpty(), "null account still namespaced");
        ok(SyncKeyPolicy.accountSuffix("").equals(SyncKeyPolicy.accountSuffix("")),
                "empty account is stable");

        byte[] k1 = new byte[32];
        byte[] k2 = new byte[32];
        k1[0] = 1;
        k2[0] = 2;
        ok(!SyncKeyPolicy.dekFingerprint(null).isEmpty(), "null dek fingerprint is a marker");
        ok(!SyncKeyPolicy.dekFingerprint(new byte[0]).isEmpty(), "empty dek has a marker");
        ok(!SyncKeyPolicy.dekFingerprint(k1).equals(SyncKeyPolicy.dekFingerprint(k2)),
                "distinct DEKs get distinct fingerprints");
        ok(!"none".equals(SyncKeyPolicy.dekFingerprint(k1)),
                "a real DEK is not reported as 'none'");

        // ---- 5) migration tag changes when the key changes ----
        ok(!SyncKeyPolicy.migrationTag(true, k1).equals(SyncKeyPolicy.migrationTag(true, k2)),
                "l2 migration tag tracks the key (forces a real re-push)");
        ok(SyncKeyPolicy.migrationTag(false, k1).equals("l1"),
                "l1 tag is constant");
        ok(!SyncKeyPolicy.migrationTag(true, k1).equals(SyncKeyPolicy.migrationTag(false, k1)),
                "l1 -> l2 alone re-pushes every record");

        System.out.println("ComplianceFlagTest: " + checks + " checks, "
                + fails + " failed");
        if (fails > 0) System.exit(1);
    }
}
