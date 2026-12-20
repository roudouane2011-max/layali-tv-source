package dev.layali.tv.guard;

import java.text.SimpleDateFormat;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;

/** Ring buffer of events + counters + text report. Pure Java, thread-safe. */
public final class EventLog {
    public interface Sink { void write(Event e); }

    private final int cap;
    private final ArrayDeque<Event> ring = new ArrayDeque<>();
    private final Map<String, Integer> counters = new TreeMap<>();
    private Sink sink;
    private Event last;

    public EventLog(int cap) { this.cap = cap; }

    public synchronized void setSink(Sink s) { sink = s; }

    public synchronized Event add(long now, Level level, String tag, String msg) {
        String m = Redactor.clean(msg);
        bump("level." + level.name().toLowerCase(Locale.ROOT), 1);
        bump("tag." + tag, 1);
        if (last != null && last.level == level && last.tag.equals(tag) && last.msg.equals(m)
                && now - last.t < 3000) {
            last.repeat++;
            return last;
        }
        Event e = new Event(now, level, tag, m);
        last = e;
        ring.addLast(e);
        while (ring.size() > cap) ring.removeFirst();
        if (sink != null) sink.write(e);
        return e;
    }

    public synchronized void count(String key, int n) { bump(key, n); }

    private void bump(String key, int n) {
        Integer v = counters.get(key);
        counters.put(key, (v == null ? 0 : v) + n);
    }

    public synchronized int get(String key) {
        Integer v = counters.get(key);
        return v == null ? 0 : v;
    }

    public synchronized List<Event> snapshot() { return new ArrayList<>(ring); }

    public synchronized Map<String, Integer> counters() { return new TreeMap<>(counters); }

    public synchronized void clear() {
        ring.clear();
        counters.clear();
        last = null;
    }

    public static String line(Event e) {
        String ts = new SimpleDateFormat("HH:mm:ss.SSS", Locale.US).format(new Date(e.t));
        return ts + " " + e.level.name().charAt(0) + "/" + e.tag + " " + e.msg
                + (e.repeat > 1 ? " (x" + e.repeat + ")" : "");
    }

    /** Header + counters + the last {@code maxEvents} events. */
    public synchronized String render(String header, int maxEvents) {
        StringBuilder sb = new StringBuilder();
        if (header != null && !header.isEmpty()) sb.append(header).append('\n');
        sb.append("== counters ==\n");
        for (Map.Entry<String, Integer> e : counters.entrySet()) {
            sb.append(e.getKey()).append(" = ").append(e.getValue()).append('\n');
        }
        sb.append("== events (newest last) ==\n");
        List<Event> all = new ArrayList<>(ring);
        for (int i = Math.max(0, all.size() - maxEvents); i < all.size(); i++) {
            sb.append(line(all.get(i))).append('\n');
        }
        return sb.toString();
    }
}
