package dev.layali.tv.guard;

import java.text.SimpleDateFormat;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/** Last-actions ring for crash/ANR context (P0 diagnostics 2026-12-17).
 *  Screen names and action kinds only — every crumb passes Redactor, so
 *  titles, hosts and credentials cannot ride along. Pure Java. */
public final class Breadcrumbs {
    private final int cap;
    private final ArrayDeque<String> ring = new ArrayDeque<>();
    private String last = "";

    public Breadcrumbs(int cap) { this.cap = cap; }

    public synchronized String add(long now, String crumb) {
        String clean = Redactor.clean(crumb == null ? "" : crumb);
        if (clean.isEmpty() || clean.equals(last)) return null;
        last = clean;
        String line = new SimpleDateFormat("HH:mm:ss", Locale.US)
                .format(new Date(now)) + " " + clean;
        ring.addLast(line);
        while (ring.size() > cap) ring.removeFirst();
        return line;
    }

    public synchronized List<String> snapshot() { return new ArrayList<>(ring); }

    public synchronized String render() {
        StringBuilder sb = new StringBuilder();
        for (String s : ring) sb.append(s).append('\n');
        return sb.toString();
    }

    public synchronized void clear() { ring.clear(); last = ""; }
}
