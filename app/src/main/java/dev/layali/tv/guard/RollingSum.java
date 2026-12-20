package dev.layali.tv.guard;

import java.util.ArrayDeque;

/** Sum of weights added during the last {@code windowMs}. Pure Java, thread-safe. */
public final class RollingSum {
    private final long windowMs;
    private final ArrayDeque<long[]> q = new ArrayDeque<>();

    public RollingSum(long windowMs) { this.windowMs = windowMs; }

    public synchronized void add(long now, long weight) {
        q.addLast(new long[]{now, weight});
        trim(now);
    }

    public synchronized long sum(long now) {
        trim(now);
        long s = 0;
        for (long[] e : q) s += e[1];
        return s;
    }

    private void trim(long now) {
        while (!q.isEmpty() && now - q.peekFirst()[0] > windowMs) q.removeFirst();
    }
}
