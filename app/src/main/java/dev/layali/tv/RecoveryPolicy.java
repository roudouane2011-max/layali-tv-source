package dev.layali.tv;

/**
 * Smart recovery ladder for a channel that fails or freezes (pure, tested).
 *
 * First incident: downgrade video quality (lower bitrate cap and 720p
 * ceiling) — cheaper to load and decode. Second: reconnect the player.
 * Third: move to another source copy of the same channel. Fourth: stop
 * and show the honest error. Device-side causes (decoder, audio, memory,
 * UI) never count: a smaller stream cannot fix the device.
 */
public final class RecoveryPolicy {

    public enum Action { NONE, DOWNGRADE, RECONNECT, FAILOVER, STOP }

    public static final int MAX_STEPS = 4;

    private int incidents;

    public void reset() { incidents = 0; }

    public int incidents() { return incidents; }

    public Action onIncident(boolean deviceSide) {
        if (deviceSide) return Action.NONE;
        incidents++;
        switch (incidents) {
            case 1: return Action.DOWNGRADE;
            case 2: return Action.RECONNECT;
            case 3: return Action.FAILOVER;
            default: return Action.STOP;
        }
    }
}
