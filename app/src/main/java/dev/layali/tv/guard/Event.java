package dev.layali.tv.guard;

/** One log line. {@code repeat} grows when the same message is seen again within a few seconds. */
public final class Event {
    public final long t;
    public final Level level;
    public final String tag, msg;
    public int repeat = 1;

    public Event(long t, Level level, String tag, String msg) {
        this.t = t;
        this.level = level;
        this.tag = tag;
        this.msg = msg;
    }
}
