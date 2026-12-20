package dev.layali.tv;

import java.util.Arrays;

/**
 * E2E sync-key gate (v1.105): recovery-code round-trip (the arena IV
 * bug), account binding + AAD, off-by-default policy, insert-only
 * outcome parsing, migration tag, and the l1-over-l2 push guard.
 * Pure Java; no network, no Android.
 */
public class SyncKeyTest {
    static int pass, fail;

    static void check(String what, boolean ok) {
        if (ok) pass++;
        else { fail++; System.out.println("FAIL: " + what); }
    }

    public static void main(String[] args) {
        String acct = "11111111-2222-3333-4444-555555555555";
        String other = "99999999-8888-7777-6666-555555555555";

        // ---- recovery code format ----
        String code = SyncKeyEnvelope.newRecoveryCode(null);
        check("code valid", SyncKeyEnvelope.validCode(code));
        check("code grouped 24", SyncKeyEnvelope.normalizeCode(code).length() == 24);
        check("code rejects 0/O/1/I/L",
                !SyncKeyEnvelope.validCode("0000-0000-0000-0000-0000-0000")
                && !SyncKeyEnvelope.validCode("OOOO-OOOO-OOOO-OOOO-OOOO-OOOO")
                && !SyncKeyEnvelope.validCode("1111-1111-1111-1111-1111-1111"));
        check("code rejects short", !SyncKeyEnvelope.validCode("ABCD-EFGH"));

        // ---- wrap/unwrap round-trip (arena IV blocker) ----
        byte[] dek = SyncKeyEnvelope.newDek();
        String wrapped = SyncKeyEnvelope.wrapWithCode(dek, code, acct);
        check("wrap produced ek2", wrapped != null
                && wrapped.startsWith(SyncKeyEnvelope.CODE_PREFIX));
        check("unwrap round-trip",
                Arrays.equals(dek, SyncKeyEnvelope.unwrapWithCode(wrapped, code, acct)));
        check("unwrap lowercase/no dashes",
                Arrays.equals(dek, SyncKeyEnvelope.unwrapWithCode(wrapped,
                        code.replace("-", "").toLowerCase(), acct)));
        check("unwrap spaces",
                Arrays.equals(dek, SyncKeyEnvelope.unwrapWithCode(wrapped,
                        " " + code.replace("-", " ") + " ", acct)));
        String wrong = SyncKeyEnvelope.newRecoveryCode(null);
        check("wrong code rejected",
                SyncKeyEnvelope.unwrapWithCode(wrapped, wrong, acct) == null);
        check("wrong account rejected (AAD)",
                SyncKeyEnvelope.unwrapWithCode(wrapped, code, other) == null);
        check("tampered blob rejected",
                SyncKeyEnvelope.unwrapWithCode(
                        wrapped.substring(0, wrapped.length() - 2) + "AA",
                        code, acct) == null);
        check("wrap rejects empty account",
                SyncKeyEnvelope.wrapWithCode(dek, code, "") == null);

        // ---- policy: off by default ----
        check("default off", !SyncKeyPolicy.enabled(null)
                && !SyncKeyPolicy.enabled("")
                && !SyncKeyPolicy.enabled("0")
                && !SyncKeyPolicy.enabledDefault());
        check("only explicit 1 enables", SyncKeyPolicy.enabled("1")
                && SyncKeyPolicy.enabled("true"));
        check("decide l1 when off",
                SyncKeyPolicy.decide(false, true, true) == SyncKeyPolicy.MODE_L1);
        check("decide l2", SyncKeyPolicy.decide(true, true, false)
                == SyncKeyPolicy.MODE_L2);
        check("decide needs unlock", SyncKeyPolicy.decide(true, false, true)
                == SyncKeyPolicy.NEEDS_UNLOCK);
        check("decide needs activation", SyncKeyPolicy.decide(true, false, false)
                == SyncKeyPolicy.NEEDS_ACTIVATION);

        // ---- account-scoped storage keys ----
        check("pref keys differ per account",
                !SyncKeyPolicy.prefKey("sb_dek", acct)
                        .equals(SyncKeyPolicy.prefKey("sb_dek", other)));
        check("pref key stable",
                SyncKeyPolicy.prefKey("sb_dek", acct)
                        .equals(SyncKeyPolicy.prefKey("sb_dek", acct)));
        check("pref key hides raw account id",
                !SyncKeyPolicy.prefKey("sb_dek", acct).contains(acct));

        // ---- cipher routing + account binding ----
        SyncCipher.clearDek();
        SyncCipher locked = SyncCipher.forAccount(acct, true);
        check("enabled+locked encrypt aborts (no downgrade)",
                locked.encrypt("secret") == null);
        SyncCipher plain = SyncCipher.forAccount(acct, false);
        String l1 = plain.encrypt("hello");
        check("l1 written when off", l1 != null && l1.startsWith("l1:"));
        check("l1 readable", "hello".equals(plain.decrypt(l1)));

        SyncCipher.useDek(acct, dek);
        SyncCipher e2e = SyncCipher.forAccount(acct, true);
        String l2 = e2e.encrypt("sources-json");
        check("l2 written when on", l2 != null && l2.startsWith("l2:"));
        check("l2 readable", "sources-json".equals(e2e.decrypt(l2)));
        check("l1 still readable with key", "hello".equals(e2e.decrypt(l1)));
        SyncCipher rollback = SyncCipher.forAccount(acct, false);
        check("rollback writes l1", rollback.encrypt("x").startsWith("l1:"));
        check("rollback still reads l2", "sources-json".equals(rollback.decrypt(l2)));
        SyncCipher wrongAcct = SyncCipher.forAccount(other, true);
        check("key not usable for other account",
                wrongAcct.encrypt("x") == null && wrongAcct.decrypt(l2) == null);
        check("l2 AAD binds account",
                SbCrypto.decryptWithKey(dek, l2, other) == null);
        byte[] dek2 = SyncKeyEnvelope.newDek();
        check("wrong dek rejected",
                SbCrypto.decryptWithKey(dek2, l2, acct) == null);

        // ---- migration tag ----
        check("migration tag l1", "l1".equals(
                SyncKeyPolicy.migrationTag(false, dek)));
        check("migration tag changes with mode",
                !SyncKeyPolicy.migrationTag(false, dek)
                        .equals(SyncKeyPolicy.migrationTag(true, dek)));
        check("migration tag changes with key (rotation)",
                !SyncKeyPolicy.migrationTag(true, dek)
                        .equals(SyncKeyPolicy.migrationTag(true, dek2)));
        check("cipher migration tag l2", e2e.migrationTag().startsWith("l2:"));
        SyncCipher.clearDek();

        // ---- push guard: l1 never overwrites l2 ----
        check("guard: no remote l2 pushes",
                SyncKeyPolicy.pushAllowed(false, false, false));
        check("guard: locked device blocked over l2",
                !SyncKeyPolicy.pushAllowed(true, false, false));
        check("guard: rollback device blocked over l2",
                !SyncKeyPolicy.pushAllowed(true, false, true));
        check("guard: l2 writer with wrong key blocked",
                !SyncKeyPolicy.pushAllowed(true, true, false));
        check("guard: l2 writer with right key pushes",
                SyncKeyPolicy.pushAllowed(true, true, true));

        // ---- insert-only / fetch outcome parsing ----
        SbClient.AccountKey absent = SbClient.parseAccountKey("[]", 200, true);
        check("fetch absent distinguished", absent.state == SbClient.KEY_ABSENT);
        SbClient.AccountKey err = SbClient.parseAccountKey(
                "{\"code\":\"PGRST205\"}", 404, false);
        check("fetch error is not absent", err.state == SbClient.KEY_ERROR);
        SbClient.AccountKey netErr = SbClient.parseAccountKey("", 0, false);
        check("network error is not absent", netErr.state == SbClient.KEY_ERROR);
        SbClient.AccountKey found = SbClient.parseAccountKey(
                "[{\"wrapped_dek\":\"ek2|abc|def\",\"epoch\":3}]", 200, true);
        check("fetch found+epoch", found.state == SbClient.KEY_FOUND
                && "ek2|abc|def".equals(found.wrapped) && found.epoch == 3);
        SbClient.AccountKey garbled = SbClient.parseAccountKey(
                "[{\"nope\":1}]", 200, true);
        check("garbled fetch is error", garbled.state == SbClient.KEY_ERROR);
        check("insert 201 created", SbClient.insertCreated(201));
        check("insert 409 conflict, no overwrite",
                SbClient.insertConflict(409) && !SbClient.insertCreated(409));
        check("rotate applied needs row",
                SbClient.rotateApplied(200, "[{\"wrapped_dek\":\"ek2|a|b\",\"epoch\":4}]")
                && !SbClient.rotateApplied(200, "[]")
                && !SbClient.rotateApplied(409, "[{\"wrapped_dek\":\"ek2|a|b\"}]"));

        System.out.println("SyncKeyTest " + pass + "/" + (pass + fail));
        if (fail > 0) System.exit(1);
    }
}
