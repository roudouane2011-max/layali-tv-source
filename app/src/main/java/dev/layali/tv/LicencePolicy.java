package dev.layali.tv;

/**
 * Subscription model (owner approved 2026-12-16): 1000 DZD lifetime,
 * 3 TV + 3 phone seats, 7-day trial once per account AND once per
 * device fingerprint AND WhatsApp-number verified. Free basics
 * (Live + free catalogue + radio) always work. Premium gates only
 * enforce when the server licence is activated (enforcement flag);
 * until then nothing is locked and nothing is faked. Pure Java.
 */
public final class LicencePolicy {
    private LicencePolicy() {}

    public static final int PRICE_DZD = 1000;
    public static final int MAX_TV_SEATS = 3;
    public static final int MAX_PHONE_SEATS = 3;
    public static final long TRIAL_MS = 7L * 24 * 3600 * 1000;

    public enum State { FREE_BASICS, TRIAL, LICENSED, EXPIRED }

    public static State state(boolean enforcementOn, boolean licensed,
                              long trialStartMs, long nowMs) {
        if (!enforcementOn) return State.FREE_BASICS; // prepared, not live
        if (licensed) return State.LICENSED;
        if (trialStartMs > 0 && nowMs - trialStartMs < TRIAL_MS) return State.TRIAL;
        return State.EXPIRED;
    }

    public static boolean premiumAllowed(State s) {
        return s != State.EXPIRED;
    }

    public static long trialDaysLeft(long trialStartMs, long nowMs) {
        if (trialStartMs <= 0) return 7;
        long left = TRIAL_MS - (nowMs - trialStartMs);
        return left <= 0 ? 0 : (left + 86399999L) / 86400000L;
    }

    /** Seat check: tv=true counts against 3 TV, else 3 phone. */
    public static boolean seatAvailable(boolean tv, int usedTv, int usedPhone) {
        return tv ? usedTv < MAX_TV_SEATS : usedPhone < MAX_PHONE_SEATS;
    }

    /** Trial may start only if account, device and WhatsApp are all unused. */
    public static boolean trialEligible(boolean accountUsed, boolean deviceUsed,
                                        boolean whatsappUsed, boolean whatsappVerified) {
        return whatsappVerified && !accountUsed && !deviceUsed && !whatsappUsed;
    }
}
