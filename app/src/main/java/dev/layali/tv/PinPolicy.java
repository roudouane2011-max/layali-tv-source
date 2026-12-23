package dev.layali.tv;

/**
 * Kids-profile PIN attempt policy (pure, JVM-testable, no Android).
 *
 * Why: the PIN is the only thing standing between a child and the
 * adult catalogue, and StorePins.verifyPin had no attempt counter at all —
 * a 4-digit code could be tried until it opened, and the PBKDF2 hash
 * in SharedPreferences is offline-crackable in seconds. This is the
 * on-device half of the fix (the hash half is Keystore-bound in
 * StorePins.hashPin/verifyPin).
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
