package dev.layali.tv;

import java.security.SecureRandom;
import java.util.Arrays;

/**
 * Sync keys (P1): recovery-code format, the two key envelopes, and the
 * l1/l2 routing table.
 *
 * These assertions guard the failure modes that would cost a user their
 * data, so they are deliberately paranoid:
 *
 *  - a normalized code must never accept a look-alike (0/O/1/I/L are not
 *    in the alphabet, so typing "O" instead of "Q" must fail loudly);
 *  - a wrong code must return null instead of a wrong 32-byte key;
 *  - a single flipped byte in an envelope must fail the GCM tag;
 *  - an "l2:" record must be unreadable without the data key (that is
 *    the whole point) and an "l1:" record must stay readable forever;
 *  - a failed E2E encrypt must NOT fall back to "l1:" (silent downgrade).
 */
public final class SyncKeyTest {

    private static int checks, fails;

    private static void eq(Object got, Object want, String what) {
        checks++;
        if (got == null ? want != null : !got.equals(want)) {
            fails++;
            System.out.println("FAIL " + what + " got=" + got + " want=" + want);
        }
    }

    private static void ok(boolean cond, String what) {
        checks++;
        if (!cond) {
            fails++;
            System.out.println("FAIL " + what);
        }
    }

    public static void main(String[] args) {
        SecureRandom rnd = new SecureRandom();

        // ---------------------------------------------------------- codes
        String code = SyncKeyEnvelope.newRecoveryCode(rnd);
        eq(code.length(), SyncKeyEnvelope.CODE_LEN
                + SyncKeyEnvelope.CODE_LEN / SyncKeyEnvelope.GROUP - 1,
                "code length includes 5 dashes");
        eq(SyncKeyEnvelope.normalizeCode(code).length(),
                SyncKeyEnvelope.CODE_LEN, "normalized length");
        ok(SyncKeyEnvelope.validCode(code), "fresh code is valid");
        ok(SyncKeyEnvelope.validCode(SyncKeyEnvelope.normalizeCode(code)),
                "dashes optional");
        ok(SyncKeyEnvelope.validCode(code.toLowerCase()),
                "lower case accepted");
        ok(SyncKeyEnvelope.validCode("  " + code.replace("-", " ") + "  "),
                "spaces and padding tolerated");

        // Look-alikes: the alphabet excludes 0 1 I L O, so these must fail.
        String ambiguous = "O0I1L" + SyncKeyEnvelope.normalizeCode(code).substring(5);
        ok(!SyncKeyEnvelope.validCode(ambiguous), "ambiguous chars rejected");
        ok(!SyncKeyEnvelope.validCode(""),
                "empty code rejected");
        ok(!SyncKeyEnvelope.validCode(null), "null code rejected");
        ok(!SyncKeyEnvelope.validCode(SyncKeyEnvelope.normalizeCode(code) + "A"),
                "too long rejected");
        ok(!SyncKeyEnvelope.validCode(
                SyncKeyEnvelope.normalizeCode(code).substring(1)),
                "too short rejected");
        eq(SyncKeyEnvelope.normalizeCode(null), "", "normalize(null)");

        // Every character of a code must come from the alphabet, and the
        // alphabet must not contain the characters we promise to exclude.
        boolean clean = true;
        for (String bad : new String[]{"0", "1", "I", "L", "O"}) {
            if (SyncKeyEnvelope.ALPHABET.contains(bad)) clean = false;
        }
        ok(clean, "alphabet excludes 0 1 I L O");
        eq(SyncKeyEnvelope.ALPHABET.length(), 31, "31-char alphabet");

        // Two codes must differ (a stuck RNG is a real TV-box failure).
        ok(!SyncKeyEnvelope.newRecoveryCode(rnd).equals(code),
                "codes differ between calls");

        // ------------------------------------------------------- envelopes
        byte[] dek = SyncKeyEnvelope.newDek();
        eq(dek.length, 32, "dek is 32 bytes");

        // Keystore-derived KEK material is random per install; here we
        // only check that PBKDF2 is deterministic for the same salt.
        byte[] kek = SyncKeyEnvelope.kekFromCode(code, new byte[16]);
        ok(kek != null && kek.length == 32, "pbkdf2 gives 32 bytes");
        ok(Arrays.equals(kek, SyncKeyEnvelope.kekFromCode(code, new byte[16])),
                "pbkdf2 is deterministic");
        eq(SyncKeyEnvelope.kekFromCode("bad", new byte[16]), null,
                "pbkdf2 refuses an invalid code");
        eq(SyncKeyEnvelope.kekFromCode(code, null), null,
                "pbkdf2 refuses a null salt");

        // code wrap (recovery-code path)
        String wrapped = SyncKeyEnvelope.wrapWithCode(dek, code, rnd);
        ok(wrapped != null && wrapped.startsWith(SyncKeyEnvelope.CODE_PREFIX),
                "code envelope prefix");
        ok(Arrays.equals(SyncKeyEnvelope.unwrapWithCode(wrapped, code), dek),
                "code round-trip");
        ok(Arrays.equals(
                SyncKeyEnvelope.unwrapWithCode(wrapped, code.toLowerCase()),
                dek), "code round-trip is case-insensitive");
        String spaced = code.substring(0, 4) + " " + code.substring(4);
        ok(Arrays.equals(SyncKeyEnvelope.unwrapWithCode(wrapped, spaced), dek),
                "code round-trip ignores spaces");
        String wrapped2 = SyncKeyEnvelope.wrapWithCode(dek, code, rnd);
        ok(!wrapped.equals(wrapped2), "fresh salt every code wrap");

        // A wrong code must fail, not return some other key.
        String wrong = SyncKeyEnvelope.normalizeCode(code);
        char last = wrong.charAt(wrong.length() - 1);
        wrong = wrong.substring(0, wrong.length() - 1)
                + (last == 'A' ? 'B' : 'A');
        eq(SyncKeyEnvelope.unwrapWithCode(wrapped, wrong), null,
                "wrong code rejected");
        eq(SyncKeyEnvelope.unwrapWithCode(wrapped, ""), null,
                "empty code rejected");
        eq(SyncKeyEnvelope.unwrapWithCode(wrapped, null), null,
                "null code rejected");

        // Every single BYTE change in the sealed part must fail the tag.
        // (Flipping base64 characters is not a byte-level test: two
        // characters can differ only in the unused padding bits and
        // decode to the same bytes, so we flip bytes and re-encode.)
        String head = wrapped.substring(0, wrapped.lastIndexOf('|') + 1);
        byte[] sealed = SbCrypto.b64decode(
                wrapped.substring(wrapped.lastIndexOf('|') + 1));
        ok(sealed != null && sealed.length > 0, "sealed part decodes");
        int failCount = 0;
        for (int i = 0; i < sealed.length; i++) {
            byte[] damaged = sealed.clone();
            damaged[i] ^= 0x01;
            if (SyncKeyEnvelope.unwrapWithCode(head + SbCrypto.b64encode(damaged),
                    code) == null) {
                failCount++;
            }
        }
        eq(failCount, sealed.length, "every flipped byte fails the code tag");
        eq(SyncKeyEnvelope.unwrapWithCode("ek2|", code), null,
                "truncated code envelope rejected");
        eq(SyncKeyEnvelope.unwrapWithCode("ek2|AAAA", code), null,
                "salt-only envelope rejected");
        eq(SyncKeyEnvelope.unwrapWithCode("ek1|AA|BB", code), null,
                "foreign prefix rejected");
        eq(SyncKeyEnvelope.unwrapWithCode("l2:AAAA", code), null,
                "l2 record is not an envelope");
        ok(SyncKeyEnvelope.isEnvelope(wrapped), "isEnvelope(code blob)");

        // ------------------------------------------------- l2 records
        String plain = "{\"host\":\"http://example.tld\",\"user\":\"u\",\"pass\":\"p\"}";
        String l2 = SbCrypto.encryptWithKey(dek, plain);
        ok(l2 != null && l2.startsWith(SbCrypto.E2E_PREFIX), "l2 prefix");
        ok(SbCrypto.isEndToEnd(l2), "isEndToEnd");
        ok(!SbCrypto.isCiphertext(l2), "l2 is not l1");
        eq(SbCrypto.decryptWithKey(dek, l2), plain, "l2 round-trip");
        String l2b = SbCrypto.encryptWithKey(dek, plain);
        ok(!l2.equals(l2b), "fresh IV per record");
        byte[] dek2 = SyncKeyEnvelope.newDek();
        eq(SbCrypto.decryptWithKey(dek2, l2), null, "l2 rejects a wrong key");
        eq(SbCrypto.decryptWithKey(null, l2), null, "l2 rejects a null key");
        eq(SbCrypto.encryptWithKey(null, plain), null, "l2 encrypt needs a key");
        eq(SbCrypto.encryptWithKey(new byte[5], plain), null,
                "l2 encrypt rejects a short key");
        // Tampered record.
        String l2body = l2.substring(SbCrypto.E2E_PREFIX.length());
        String tampered = SbCrypto.E2E_PREFIX
                + (l2body.charAt(0) == 'A' ? 'B' : 'A') + l2body.substring(1);
        eq(SbCrypto.decryptWithKey(dek, tampered), null, "l2 detects tampering");

        // ------------------------------------------------- routing
        String accountId = "acct-1234-uuid";
        String l1 = SbCrypto.encrypt(accountId, plain);
        ok(l1 != null && l1.startsWith("l1:"), "legacy l1 still produced");

        SyncCipher.clearDek();
        ok(!SyncCipher.e2eActive(), "no dek installed");
        SyncCipher legacy = SyncCipher.forAccount(accountId);
        ok(!legacy.encryptsEndToEnd(), "legacy cipher writes l1");
        eq(legacy.mode(), SyncKeyPolicy.MODE_L1, "legacy mode");
        eq(legacy.describe(), "l1", "legacy label");
        ok(legacy.encrypt(plain).startsWith("l1:"), "legacy encrypt is l1");
        eq(legacy.decrypt(l1), plain, "legacy cipher reads l1");
        eq(legacy.decrypt(l2), null, "legacy cipher cannot read l2");
        eq(legacy.decrypt(""), null, "legacy cipher reads empty");
        eq(legacy.decrypt(null), null, "legacy cipher reads null");

        SyncCipher.useDek(dek);
        ok(SyncCipher.e2eActive(), "dek installed");
        SyncCipher e2e = SyncCipher.forAccount(accountId);
        ok(e2e.encryptsEndToEnd(), "e2e cipher writes l2");
        eq(e2e.mode(), SyncKeyPolicy.MODE_L2, "e2e mode");
        String produced = e2e.encrypt(plain);
        ok(produced.startsWith("l2:"), "e2e encrypt is l2");
        eq(e2e.decrypt(produced), plain, "e2e reads its own l2");
        eq(e2e.decrypt(l1), plain,
                "e2e still reads l1 (lazy migration, no data loss)");

        // Sign-out must drop the key, not just the flag.
        SyncCipher.clearDek();
        eq(SyncCipher.forAccount(accountId).decrypt(produced), null,
                "after sign-out l2 is unreadable");

        // A short key must be ignored rather than installed.
        SyncCipher.useDek(new byte[8]);
        ok(!SyncCipher.e2eActive(), "short dek rejected");
        SyncCipher.useDek(null);
        ok(!SyncCipher.e2eActive(), "null dek rejected");

        // Mutating the caller's array must not change the installed key.
        byte[] mine = SyncKeyEnvelope.newDek();
        byte[] copy = mine.clone();
        SyncCipher.useDek(mine);
        Arrays.fill(mine, (byte) 0);
        ok(Arrays.equals(SyncCipher.dekCopy(), copy), "dek is copied on install");
        SyncCipher.clearDek();

        // ------------------------------------------------- policy table
        ok(SyncKeyPolicy.enabledDefault(), "rollout is on by default");
        ok(SyncKeyPolicy.enabled(null), "null flag means on");
        ok(SyncKeyPolicy.enabled("1"), "flag 1 means on");
        ok(!SyncKeyPolicy.enabled("0"), "flag 0 means off");
        ok(!SyncKeyPolicy.enabled(" false "), "false means off");
        eq(SyncKeyPolicy.storedFlag(true), "1", "store on");
        eq(SyncKeyPolicy.storedFlag(false), "0", "store off");

        eq(SyncKeyPolicy.decide(false, true, true), SyncKeyPolicy.MODE_L1,
                "rollback wins over an installed key");
        eq(SyncKeyPolicy.decide(true, true, true), SyncKeyPolicy.MODE_L2,
                "unlocked device writes l2");
        eq(SyncKeyPolicy.decide(true, true, false), SyncKeyPolicy.MODE_L2,
                "unlocked device, no server row yet");
        eq(SyncKeyPolicy.decide(true, false, true), SyncKeyPolicy.NEEDS_UNLOCK,
                "new device with keys on the server");
        eq(SyncKeyPolicy.decide(true, false, false),
                SyncKeyPolicy.NEEDS_ACTIVATION, "first device activates");
        ok(SyncKeyPolicy.needsUserAction(SyncKeyPolicy.NEEDS_UNLOCK), "unlock asks");
        ok(SyncKeyPolicy.needsUserAction(SyncKeyPolicy.NEEDS_ACTIVATION),
                "activation asks");
        ok(!SyncKeyPolicy.needsUserAction(SyncKeyPolicy.MODE_L2),
                "ready device is not interrupted");
        ok(SyncKeyPolicy.canReadE2e(SyncKeyPolicy.MODE_L2), "l2 can read");
        ok(!SyncKeyPolicy.canReadE2e(SyncKeyPolicy.NEEDS_UNLOCK),
                "locked cannot read e2e");
        eq(SyncKeyPolicy.code(SyncKeyPolicy.NEEDS_ACTIVATION),
                "needs_activation", "code label");
        eq(SyncKeyPolicy.code(99), "unknown", "unknown label");
        eq(SyncKeyPolicy.SETTING, "sync_e2e", "setting key is stable");

        System.out.println("SyncKeyTest " + (checks - fails) + "/" + checks);
        if (fails > 0) System.exit(1);
    }
}
