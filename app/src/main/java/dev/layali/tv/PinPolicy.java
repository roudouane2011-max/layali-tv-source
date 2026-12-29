package dev.layali.tv;

/**
 * Kids-profile PIN attempt policy (pure, JVM-testable, no Android).
 *
 * Why: the PIN is the only thing standing between a child and the
 * adult catalogue, and StorePins.verifyPin had no attempt counter at all —
 * a 4-digit code could be tried until it opened.
 *
 * AUDIT-4 (2026-12-28) — correction to an earlier version of this comment,
 * which claimed the hash half was "Keystore-bound in StorePins.hashPin/
 * verifyPin". It is not, and a maintainer relying on that would skip the
 * offline analysis entirely. The facts:
 *   - StorePins.hashPin is PBKDF2-HMAC-SHA256, 60 000 iterations, with a
 *     per-PIN random salt (PIN_ITERATIONS in StorePins). Android Keystore
 *     is used by StoreSources/StorePins to encrypt SOURCE credentials,
 *     never to protect the PIN hash.
 *   - A 4-digit PIN has 10 000 candidates, so an attacker who can read
 *     SharedPreferences (root, or a debuggable backup) cracks it offline in
 *     seconds-to-minutes regardless of the iteration count. The hash slows
 *     that down; it does not prevent it.
 *   - Therefore THIS class is the actual gate: it is enforced on-device and
 *     cannot be bypassed without also bypassing the app. SECURITY.md item 3
 *     states the same limit ("the PIN is a profile gate, not disk
 *     encryption") — the two documents must stay consistent.
 *
 * So the attempt counter is not one half of a two-part defence; it is the
 * only defence against an on-device attacker who is limited to the UI.
 *
 * Rules, pinned by PinPolicyTest:
 *  - the first {@link #MAX_ATTEMPTS} wrong tries are free (typos);
 *  - after that every further wrong try locks the pad for a doubling
 *    delay (30s, 60s, 120s …, capped at {@link #MAX_LOCK_MS});
 *  - a success clears the counter;
 *  - a failure older than {@link #FORGET_AFTER_MS} starts a fresh
 *    streak, so a forgotten pad never stays locked forever.
 */
public final class PinPolicy {

    public static final int MAX_ATTEMPTS = 5;
    public static final long BASE_LOCK_MS = 30_000L;
    public static final long MAX_LOCK_MS = 15L * 60_000L;
    public static final long FORGET_AFTER_MS = 60L * 60_000L;

    private PinPolicy() {}

    /** Lock window for a given consecutive-failure count (0 = not locked). */
    public static long lockFor(int fails) {
        if (fails < MAX_ATTEMPTS) return 0L;
        int steps = Math.min(fails - MAX_ATTEMPTS, 6);
        return Math.min(MAX_LOCK_MS, BASE_LOCK_MS << steps);
    }

    /** Milliseconds still to wait; 0 means "the pad is usable". */
    public static long lockRemainingMs(int fails, long lastFailAt, long now) {
        if (fails < MAX_ATTEMPTS || lastFailAt <= 0) return 0L;
        long elapsed = now - lastFailAt;
        if (elapsed < 0) elapsed = 0;               // clock moved backwards
        long lock = lockFor(fails);
        return elapsed >= lock ? 0L : lock - elapsed;
    }

    public static boolean locked(int fails, long lastFailAt, long now) {
        return lockRemainingMs(fails, lastFailAt, now) > 0L;
    }

    /** Next consecutive-failure count after one wrong PIN at {@code now}. */
    public static int afterFailure(int fails, long lastFailAt, long now) {
        int base = fails < 0 ? 0 : fails;
        if (lastFailAt > 0 && now - lastFailAt > FORGET_AFTER_MS) base = 0;
        // A lock that already expired also starts a new streak, so the
        // delay cannot grow forever across days of unsuccessful tries.
        if (lastFailAt > 0 && lockRemainingMs(base, lastFailAt, now) == 0L
                && base >= MAX_ATTEMPTS) base = MAX_ATTEMPTS - 1;
        return base + 1;
    }

    /** Seconds to show in the "try again in N s" message (never 0). */
    public static long secondsToWait(long remainingMs) {
        return remainingMs <= 0 ? 0 : (remainingMs + 999L) / 1000L;
    }
}
