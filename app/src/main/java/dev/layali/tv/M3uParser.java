package dev.layali.tv;

import java.io.BufferedReader;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** Tolerant streaming M3U/M3U8 parser. Pure Java. Only http/https entries are kept. */
public final class M3uParser {
    public static final int MAX_CHANNELS = 150_000;

    private M3uParser() {}

    public static List<Channel> parse(BufferedReader r) throws IOException {
        return parse(r, MAX_CHANNELS);
    }

    public static List<Channel> parse(BufferedReader r, int cap) throws IOException {
        return parse(r, cap, 0L, null);
    }

    /** Parse with a wall-clock cap + cancellation (memory trim): a throttled
     *  background parse once ran 24 minutes. Throws IOException("parse-cap"). */
    public static List<Channel> parse(BufferedReader r, int cap, long deadlineMs,
                                      java.util.function.BooleanSupplier cancelled)
            throws IOException {
        ArrayList<Channel> out = new ArrayList<>();
        java.util.HashMap<String, String> intern = new java.util.HashMap<>();
        String name = null, logo = "", group = "", carryGroup = "";
        String vlcUa = "", vlcRef = "", vlcCookie = "", epgId = "";
        String line;
        long lines = 0;
        while ((line = r.readLine()) != null) {
            if ((++lines & 4095) == 0) {
                if (cancelled != null && cancelled.getAsBoolean())
                    throw new IOException("parse-cancelled");
                if (deadlineMs > 0 && System.currentTimeMillis() > deadlineMs)
                    throw new IOException("parse-cap");
            }
            line = line.trim();
            if (line.isEmpty()) continue;
            if (line.charAt(0) == '#') {
                if (startsWithIgnoreCase(line, "#EXTINF")) {
                    name = extName(line);
                    logo = attr(line, "tvg-logo");
                    group = attr(line, "group-title");
                    if (group.isEmpty()) group = carryGroup;
                    epgId = attr(line, "tvg-id");
                    vlcUa = vlcRef = vlcCookie = "";
                } else if (startsWithIgnoreCase(line, "#EXTGRP:")) {
                    carryGroup = line.substring(8).trim();
                    if (name != null && group.isEmpty()) group = carryGroup;
                } else if (startsWithIgnoreCase(line, "#EXTVLCOPT:")) {
                    String kv = line.substring(11).trim();
                    int eq = kv.indexOf('=');
                    if (eq > 0) {
                        String k = kv.substring(0, eq).trim().toLowerCase(Locale.ROOT);
                        String v = kv.substring(eq + 1).trim();
                        if (k.equals("http-user-agent")) vlcUa = v;
                        else if (k.equals("http-referrer") || k.equals("http-referer")) vlcRef = v;
                        else if (k.equals("http-cookie")) vlcCookie = v;
                    }
                }
                continue;
            }
            if (!isPlayable(line)) continue;
            String n = name != null ? name : fallbackName(line);
            // Many panels omit tvg-id; Xtream stream URLs still end in /<stream_id>.ts
            String ep = epgId.isEmpty() ? streamIdFromUrl(line) : epgId;
            String g = intern.get(group);
            if (g == null) { g = group; if (intern.size() < 4096) intern.put(group, group); }
            out.add(new Channel(n, line, g, logo, vlcUa, vlcRef, vlcCookie, ep));
            name = null;
            logo = "";
            group = "";
            vlcUa = vlcRef = vlcCookie = epgId = "";
            if (out.size() >= cap) break;
        }
        return out;
    }

    static boolean isPlayable(String s) {
        return startsWithIgnoreCase(s, "http://") || startsWithIgnoreCase(s, "https://");
    }

    static boolean startsWithIgnoreCase(String s, String p) {
        return s.regionMatches(true, 0, p, 0, p.length());
    }

    /** Text after the first comma that is outside quotes. */
    static String extName(String line) {
        boolean inQ = false;
        int comma = -1;
        for (int i = 0; i < line.length(); i++) {
            char ch = line.charAt(i);
            if (ch == '"') inQ = !inQ;
            else if (ch == ',' && !inQ) { comma = i; break; }
        }
        String n = comma >= 0 ? line.substring(comma + 1).trim() : "";
        if (n.isEmpty()) n = attr(line, "tvg-name");
        return n.isEmpty() ? "Channel" : n;
    }

    static String attr(String line, String key) {
        String low = line.toLowerCase(Locale.ROOT);
        int i = low.indexOf(key + "=\"");
        if (i < 0) return "";
        int s = i + key.length() + 2;
        int e = line.indexOf('"', s);
        return e < 0 ? "" : line.substring(s, e).trim();
    }

    /** Numeric last path segment (Xtream stream id), "" when the URL has none. */
    static String streamIdFromUrl(String url) {
        String u = url;
        int q = u.indexOf('?');
        if (q >= 0) u = u.substring(0, q);
        int slash = u.lastIndexOf('/');
        String seg = slash >= 0 ? u.substring(slash + 1) : u;
        int dot = seg.lastIndexOf('.');
        if (dot > 0) seg = seg.substring(0, dot);
        if (seg.isEmpty()) return "";
        for (int i = 0; i < seg.length(); i++) {
            if (!Character.isDigit(seg.charAt(i))) return "";
        }
        return seg;
    }

    static String fallbackName(String url) {
        int q = url.indexOf('?');
        String u = q >= 0 ? url.substring(0, q) : url;
        int slash = u.lastIndexOf('/');
        String n = slash >= 0 ? u.substring(slash + 1) : u;
        return n.isEmpty() ? "Channel" : n;
    }
}
