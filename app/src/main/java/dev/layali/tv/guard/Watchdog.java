package dev.layali.tv.guard;

import java.util.ArrayDeque;

/** Escalation policy for stalls (pure state machine; the player executes the returned action). */
public final class Watchdog {
    public enum Action { NONE, BUMP_BUFFER, RECONNECT, ALERT_DEVICE }

    private static final long WINDOW_MS = 90_000;
    private static final long CALM_MS = 300_000;

    private int level;
    /** User-chosen floor. Escalation above it survives player rebuilds:
     *  re-applying the setting on recreate must not reset an escalated
     *  level back down (that undid the stall fix on every rebuild). */
    private int baseLevel;
    private boolean escalated;
    private long lastBumpAt = -1, lastReconnectAt = -1, lastStallAt = -1;
    private boolean deviceAlerted;
    private final ArrayDeque<Long> stalls = new ArrayDeque<>();

    public synchronized int level() { return level; }

    /** Explicit user choice (Settings): sets floor AND current level,
     *  clearing any escalation. Auto escalation still applies afterwards. */
    public synchronized void setLevel(int lvl) {
        level = clamp(lvl);
        baseLevel = level;
        escalated = false;
    }

    /** Re-apply the stored setting on player (re)create. If stalls have
     *  escalated the level above the setting, the escalated level is
     *  PRESERVED (only a higher setting raises it); otherwise the
     *  setting wins. This is what createPlayer must call, not setLevel. */
    public synchronized void applySettingLevel(int lvl) {
        int setting = clamp(lvl);
        baseLevel = setting;
        if (escalated && level > setting) return; // keep escalated level
        level = setting;
        escalated = false;
    }

    public synchronized boolean escalated() { return escalated; }
    public synchronized int baseLevel() { return baseLevel; }

    private static int clamp(int lvl) {
        return Math.max(0, Math.min(BufferProfile.LADDER.length - 1, lvl));
    }

    public synchronized BufferProfile profile() { return BufferProfile.LADDER[level]; }

    public synchronized void onChannelChanged() {
        stalls.clear();
        deviceAlerted = false;
    }

    public synchronized Action onStall(long now, Diagnosis.Cause cause) {
        lastStallAt = now;
        stalls.addLast(now);
        while (!stalls.isEmpty() && now - stalls.peekFirst() > WINDOW_MS) stalls.removeFirst();
        int n = stalls.size();

        boolean deviceSide = cause == Diagnosis.Cause.DECODER || cause == Diagnosis.Cause.AUDIO
                || cause == Diagnosis.Cause.MEMORY || cause == Diagnosis.Cause.UI;
        if (deviceSide) {
            if (n >= 3 && !deviceAlerted) { deviceAlerted = true; return Action.ALERT_DEVICE; }
            return Action.NONE;   // a bigger buffer cannot fix the device
        }
        int max = BufferProfile.LADDER.length - 1;
        if (n >= 2 && level < max && (lastBumpAt < 0 || now - lastBumpAt > 20_000)) {
            level++;
            escalated = level > baseLevel;
            lastBumpAt = now;
            stalls.clear();
            return Action.BUMP_BUFFER;
        }
        if (n >= 3 && level == max && (lastReconnectAt < 0 || now - lastReconnectAt > 60_000)) {
            lastReconnectAt = now;
            stalls.clear();
            return Action.RECONNECT;
        }
        return Action.NONE;
    }

    /** Call about once a second. After 5 calm minutes the profile steps
     *  down toward (never below) the user-chosen floor, to save RAM. */
    public synchronized boolean onQuiet(long now) {
        long ref = Math.max(lastStallAt, lastBumpAt);
        if (level > baseLevel && ref >= 0 && now - ref > CALM_MS) {
            level--;
            escalated = level > baseLevel;
            lastBumpAt = now;
            return true;
        }
        return false;
    }
}
