package dev.layali.tv;

import java.util.Arrays;

/**
 * Two-device E2E sync round on the pure classes (no server, no Android):
 * device A activates (wraps DEK with a recovery code), device B joins
 * with that code, both read each other's l2 records, a locked device
 * cannot write or overwrite, and rotation locks the old code out.
 */
public final class SyncTwoDeviceTest {
    private static int checks, fails;

    private static void ok(boolean cond, String what) {
        checks++;
        if (!cond) { fails++; System.out.println("FAIL " + what); }
    }

    /** Server row: creation is insert-only; a second insert is a conflict. */
    static final class FakeServer {
        String wrapped;
        long epoch;
        boolean create(String w) {
            if (wrapped != null) return false;
            wrapped = w;
            epoch = 1;
            return true;
        }
        boolean rotate(String w, long expectedEpoch) {
            if (wrapped == null || epoch != expectedEpoch) return false;
            wrapped = w;
            epoch++;
            return true;
        }
    }

    public static void main(String[] args) {
        String acct = "11111111-2222-3333-4444-555555555555";
        String other = "99999999-8888-7777-6666-555555555555";
        FakeServer server = new FakeServer();

        // ---- device A: first device activates ----
        String codeA = SyncKeyEnvelope.newRecoveryCode(null);
        byte[] dekA = SyncKeyEnvelope.newDek();
        String wrappedA = SyncKeyEnvelope.wrapWithCode(dekA, codeA, acct);
        ok(wrappedA != null && wrappedA.startsWith("ek2|"), "A wraps its DEK");
        ok(server.create(wrappedA), "A creates the server row");
        ok(!server.create(wrappedA), "second create is a conflict (insert-only)");

        // Before activation sync writes l1; after activation l2.
        SyncCipher.clearDek();
        String l1 = SyncCipher.forAccount(acct, false).encrypt("old-record");
        ok(l1 != null && l1.startsWith("l1:"), "A wrote l1 before activation");

        SyncCipher.useDek(acct, dekA);
        SyncCipher a = SyncCipher.forAccount(acct, true);
        String aRecord = a.encrypt("sources-from-A");
        ok(aRecord != null && aRecord.startsWith("l2:"), "A writes l2 after activation");
        ok("sources-from-A".equals(a.decrypt(aRecord)), "A reads its own l2");
        ok("old-record".equals(a.decrypt(l1)), "A still reads the legacy l1");

        // ---- device B: new device, enabled but locked (no DEK yet) ----
        SyncCipher.clearDek();
        SyncCipher bLocked = SyncCipher.forAccount(acct, true);
        ok(bLocked.encrypt("x") == null, "locked B cannot write (no l1 downgrade)");
        ok(bLocked.decrypt(aRecord) == null, "locked B cannot read A's l2");
        ok(!SyncKeyPolicy.pushAllowed(true, false, false), "locked B is pull-only over l2");
        ok(!SyncKeyPolicy.pushAllowed(true, true, false), "cannot push over unreadable l2");
        ok(SyncKeyPolicy.decide(true, false, true) == SyncKeyPolicy.NEEDS_UNLOCK,
                "B is told to enter the recovery code");

        // Wrong code does not unlock B.
        String wrongCode = SyncKeyEnvelope.newRecoveryCode(null);
        ok(SyncKeyEnvelope.unwrapWithCode(server.wrapped, wrongCode, acct) == null,
                "B wrong code rejected");
        ok(SyncKeyEnvelope.unwrapWithCode(server.wrapped, codeA, other) == null,
                "B on another account rejected (AAD)");

        // B joins with A's recovery code.
        byte[] dekB = SyncKeyEnvelope.unwrapWithCode(server.wrapped, codeA, acct);
        ok(Arrays.equals(dekA, dekB), "B recovers the same DEK");
        SyncCipher.useDek(acct, dekB);
        SyncCipher b = SyncCipher.forAccount(acct, true);
        ok("sources-from-A".equals(b.decrypt(aRecord)), "B reads A's l2 record");
        String bRecord = b.encrypt("sources-from-B");
        ok(bRecord != null && bRecord.startsWith("l2:"), "B writes l2 with the shared key");
        ok("sources-from-B".equals(a.decrypt(bRecord)), "A reads B's l2 record");
        ok(SyncKeyPolicy.pushAllowed(true, true, true), "unlocked B may push l2");

        // Schema keeps both records readable after the round.
        ok(SyncKeyPolicy.migrationTag(true, dekA).equals(SyncKeyPolicy.migrationTag(true, dekB)),
                "same key = same migration tag on both devices");
        ok(!SyncKeyPolicy.migrationTag(true, dekA).equals(SyncKeyPolicy.migrationTag(true, SyncKeyEnvelope.newDek())),
                "a different key = different migration tag");

        // ---- rotation: leak the old code, rotate to a new key ----
        String code2 = SyncKeyEnvelope.newRecoveryCode(null);
        byte[] dek2 = SyncKeyEnvelope.newDek();
        String wrapped2 = SyncKeyEnvelope.wrapWithCode(dek2, code2, acct);
        ok(!server.rotate(wrapped2, 99), "stale epoch cannot rotate");
        ok(server.rotate(wrapped2, 1), "rotation applies on the current epoch");
        ok(server.epoch == 2, "epoch advanced");
        ok(SyncKeyEnvelope.unwrapWithCode(server.wrapped, codeA, acct) == null
                && SyncKeyEnvelope.unwrapWithCode(server.wrapped, code2, acct) != null,
                "old code cannot unwrap the rotated key, new code can");
        ok(!Arrays.equals(dekA, SyncKeyEnvelope.unwrapWithCode(server.wrapped, code2, acct)),
                "rotated DEK differs from the old one");

        // A device that did not rotate still reads records made with its key,
        // but a fresh l2 record from the new key is not readable with the old key.
        SyncCipher.useDek(acct, dekA);
        SyncCipher oldKeyDevice = SyncCipher.forAccount(acct, true);
        ok(oldKeyDevice.decrypt(oldKeyDevice.encrypt("old-key")) != null, "old key still reads its own records");
        ok(SbCrypto.decryptWithKey(dekA, SbCrypto.encryptWithKey(dek2, "new", acct), acct) == null,
                "old key cannot read new-key records");

        // ---- rollback on one device: writes l1, keeps reading l2 ----
        SyncCipher rollback = SyncCipher.forAccount(acct, false);
        ok(rollback.encrypt("plain").startsWith("l1:"), "rollback writes l1");
        ok("sources-from-A".equals(rollback.decrypt(aRecord)), "rollback still reads l2");

        System.out.println("SyncTwoDeviceTest: " + checks + " checks, " + fails + " failed");
        if (fails > 0) System.exit(1);
    }
}
