package dev.layali.tv.guard;

/** Player buffering profiles. The watchdog climbs this ladder when the network keeps stalling. */
public final class BufferProfile {
    public final int minMs, maxMs, playMs, rebufMs, sizeMb;

    public BufferProfile(int minMs, int maxMs, int playMs, int rebufMs, int sizeMb) {
        this.minMs = minMs;
        this.maxMs = maxMs;
        this.playMs = playMs;
        this.rebufMs = rebufMs;
        this.sizeMb = sizeMb;
    }

    public static final BufferProfile[] LADDER = {
            // Level 0 is the zap profile (v1.110): picture after
            // 0.8 s of media instead of 2 s; the watchdog still
            // climbs to levels 1-2 when the line keeps stalling.
            new BufferProfile(12000, 40000, 800, 2500, 24),
            new BufferProfile(20000, 60000, 3000, 8000, 40),
            new BufferProfile(30000, 90000, 5000, 12000, 64),
    };

    /** Never use more than a quarter of the app heap (low-RAM boxes). */
    public BufferProfile capped(long maxHeapBytes) {
        long capMb = Math.max(16L, (maxHeapBytes / (1024L * 1024L)) / 4L);
        return new BufferProfile(minMs, maxMs, playMs, rebufMs, (int) Math.min(sizeMb, capMb));
    }
}
