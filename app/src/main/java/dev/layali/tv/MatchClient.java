package dev.layali.tv;

import dev.layali.tv.guard.Guard;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/**
 * Fixtures: football-data.org via our server proxy first (key only in
 * server env, never in APK; adds Champions League), openfootball
 * football.json (CC0 public domain, no key,
 * commercial use allowed). Five big leagues, disk cache ~6h, and the
 * chosen top match persisted so reopening renders the slide instantly
 * (0 delay, like the Hero snapshot) while a refresh runs behind it.
 * Fetch failure = honest absence, never invented fixtures.
 */
public final class MatchClient {
    private MatchClient() {}
    private static final java.util.concurrent.atomic.AtomicInteger GEN =
            new java.util.concurrent.atomic.AtomicInteger();

    private static final String[] LEAGUES = {"en.1", "es.1", "de.1", "it.1", "fr.1"};
    private static final String BASE =
            "https://raw.githubusercontent.com/openfootball/football.json/master/";

    public interface Callback {
        void onFixtures(MatchPolicy.Fixture top,
                        List<MatchPolicy.Fixture> upcoming);
    }

    // ------------------------------------------------ instant cached slide
    /** Last proven top match from prefs (no I/O parse), or null when it
     *  fell out of the window. Renders on the first frame. */
    public static MatchPolicy.Fixture cachedTop(Context ctx) {
        try {
            SharedPreferences sp = Store.sp();
            if (sp == null) return null;
            String league = sp.getString("match_top_league", "");
            if (league == null || league.isEmpty()) return null;
            MatchPolicy.Fixture f = new MatchPolicy.Fixture(league,
                    sp.getString("match_top_t1", ""),
                    sp.getString("match_top_t2", ""),
                    sp.getLong("match_top_kick", 0L),
                    sp.getBoolean("match_top_time", false));
            if (f.team1.isEmpty() || f.team2.isEmpty()) return null;
            return MatchPolicy.inWindow(f, System.currentTimeMillis()) ? f : null;
        } catch (Throwable t) {
            return null;
        }
    }

    private static void persistTop(MatchPolicy.Fixture f) {
        try {
            SharedPreferences sp = Store.sp();
            if (sp == null) return;
            SharedPreferences.Editor e = sp.edit();
            if (f == null) {
                e.remove("match_top_league").remove("match_top_t1")
                        .remove("match_top_t2").remove("match_top_kick")
                        .remove("match_top_time");
            } else {
                e.putString("match_top_league", f.league)
                        .putString("match_top_t1", f.team1)
                        .putString("match_top_t2", f.team2)
                        .putLong("match_top_kick", f.kickoffMs)
                        .putBoolean("match_top_time", f.hasTime);
            }
            e.apply();
        } catch (Throwable ignored) { Guard.ignored("match", ignored); }
    }

    // ------------------------------------------------ persisted chips
    /** Broadcaster chips proven for one fixture, persisted so reopen
     *  shows them before the catalogue lands. Local only. */
    public static void persistChips(MatchPolicy.Fixture f,
                                    List<Channel> chips) {
        try {
            SharedPreferences sp = Store.sp();
            if (sp == null || f == null) return;
            JSONArray arr = new JSONArray();
            if (chips != null) for (Channel c : chips) {
                JSONObject o = new JSONObject();
                o.put("name", c.name); o.put("url", c.url == null ? "" : c.url);
                o.put("group", c.group); o.put("logo", c.logo);
                o.put("ua", c.ua); o.put("ref", c.referrer);
                o.put("cookie", ""); o.put("epg", c.epgId); // v1.93: credentials never persisted
                o.put("src", c.sourceName);
                arr.put(o);
            }
            sp.edit().putString("match_chips_fixture", f.id())
                    .putString("match_chips", arr.toString())
                    .putLong("match_chips_at", System.currentTimeMillis())
                    .apply();
        } catch (Throwable ignored) { Guard.ignored("match", ignored); }
    }

    public static List<Channel> cachedChips(MatchPolicy.Fixture f) {
        List<Channel> out = new ArrayList<>();
        try {
            SharedPreferences sp = Store.sp();
            if (sp == null || f == null) return out;
            if (!f.id().equals(sp.getString("match_chips_fixture", "")))
                return out;
            long at = sp.getLong("match_chips_at", 0);
            if (at <= 0 || System.currentTimeMillis() - at > 6L * 3600_000L) return out; // v1.93 expiry
            JSONArray arr = new JSONArray(
                    sp.getString("match_chips", "[]"));
            for (int i = 0; i < arr.length() && out.size() < 4; i++) {
                JSONObject o = arr.optJSONObject(i);
                if (o == null) continue;
                String url = o.optString("url", "");
                if (url.isEmpty()) continue;
                out.add(new Channel(o.optString("name", ""), url,
                        o.optString("group", ""), o.optString("logo", ""),
                        o.optString("ua", ""), o.optString("ref", ""),
                        o.optString("cookie", ""), o.optString("epg", ""),
                        o.optString("src", "")));
            }
        } catch (Throwable ignored) { Guard.ignored("match", ignored); }
        return out;
    }

    public static void clearChips() {
        try {
            SharedPreferences sp = Store.sp();
            if (sp != null) sp.edit().remove("match_chips_fixture")
                    .remove("match_chips").remove("match_chips_at").apply();
        } catch (Throwable ignored) { Guard.ignored("match", ignored); }
    }

    // ------------------------------------------------ fetch + cache
    private static File cacheFile(Context ctx, String season, String league) {
        File dir = new File(ctx.getFilesDir(), "match");
        if (!dir.exists()) dir.mkdirs();
        return new File(dir, season + "-" + league + ".json");
    }

    private static String readFile(File f) {
        try (InputStream in = new FileInputStream(f);
             BufferedReader r = new BufferedReader(
                     new InputStreamReader(in, StandardCharsets.UTF_8))) {
            StringBuilder sb = new StringBuilder();
            char[] buf = new char[8192];
            int n;
            while ((n = r.read(buf)) > 0) sb.append(buf, 0, n);
            return sb.toString();
        } catch (Exception e) {
            return null;
        }
    }

    private static String fetch(String url) {
        HttpURLConnection conn = null;
        try {
            conn = (HttpURLConnection) new URL(url).openConnection();
            conn.setConnectTimeout(8000);
            conn.setReadTimeout(12000);
            conn.setRequestProperty("User-Agent", "LayaliTV/1.73");
            conn.setRequestProperty("X-Layali-App", "layali-tv");
            if (conn.getResponseCode() != 200) return null;
            try (InputStream in = conn.getInputStream();
                 BufferedReader r = new BufferedReader(
                         new InputStreamReader(in, StandardCharsets.UTF_8))) {
                StringBuilder sb = new StringBuilder();
                char[] buf = new char[8192];
                int n;
                while ((n = r.read(buf)) > 0) sb.append(buf, 0, n);
                return sb.toString();
            }
        } catch (Exception e) {
            return null;
        } finally {
            if (conn != null) conn.disconnect();
        }
    }

    static List<MatchPolicy.Fixture> parse(String league, String json) {
        List<MatchPolicy.Fixture> out = new ArrayList<>();
        if (json == null) return out;
        try {
            JSONArray matches = new JSONObject(json).optJSONArray("matches");
            if (matches == null) return out;
            for (int i = 0; i < matches.length(); i++) {
                JSONObject m = matches.optJSONObject(i);
                if (m == null) continue;
                String date = m.optString("date", "");
                String time = m.optString("time", "");
                String t1 = m.optString("team1", "");
                String t2 = m.optString("team2", "");
                if (t1.isEmpty() || t2.isEmpty()) continue;
                long kick = MatchPolicy.kickoffMs(league, date, time);
                if (kick <= 0) continue;
                out.add(new MatchPolicy.Fixture(league, t1, t2, kick,
                        time != null && time.length() >= 5));
            }
        } catch (Exception ignored) { Guard.ignored("match", ignored); }
        return out;
    }

    static final String PROXY =
            "https://api.elgoleadevl.com/layali/football/fixtures";

    /** Normalized proxy payload -> fixtures. Empty on any failure. */
    static List<MatchPolicy.Fixture> parseProxy(String json) {
        List<MatchPolicy.Fixture> out = new ArrayList<>();
        if (json == null) return out;
        try {
            JSONArray arr = new JSONObject(json).optJSONArray("fixtures");
            if (arr == null) return out;
            for (int i = 0; i < arr.length(); i++) {
                JSONObject m = arr.optJSONObject(i);
                if (m == null) continue;
                String t1 = m.optString("team1", "");
                String t2 = m.optString("team2", "");
                long kick = m.optLong("kickoffMs", 0L);
                if (t1.isEmpty() || t2.isEmpty() || kick <= 0) continue;
                out.add(new MatchPolicy.Fixture(
                        m.optString("league", ""), t1, t2, kick, true));
            }
        } catch (Exception ignored) { Guard.ignored("match", ignored); }
        return out;
    }

    /**
     * Background refresh: fresh disk cache (<6h) parses locally, stale
     * leagues refetch; a failed refetch falls back to the stale cache.
     * Callback on the main thread.
     */
    public static void refresh(final Context ctx, final Callback cb) {
        final Context app = ctx.getApplicationContext();
        final int gen = GEN.incrementAndGet();
        new Thread(() -> {
            long now = System.currentTimeMillis();
            String season = MatchPolicy.seasonFolder(now);
            List<MatchPolicy.Fixture> all =
                    parseProxy(fetch(PROXY));
            if (!all.isEmpty()) {
                final MatchPolicy.Fixture top0 =
                        MatchPolicy.topMatch(all, now);
                final List<MatchPolicy.Fixture> up0 =
                        MatchPolicy.upcoming(all, now, top0, 6);
                if (gen != GEN.get()) return; // stale request
                persistTop(top0);
                DiagLog.log(app, "match refresh football-data fixtures="
                        + all.size());
                new android.os.Handler(android.os.Looper.getMainLooper())
                        .post(() -> { if (gen == GEN.get()) cb.onFixtures(top0, up0); });
                return;
            }
            int leaguesLoaded = 0;
            for (String league : LEAGUES) {
                File f = cacheFile(app, season, league);
                String json = null;
                boolean fresh = f.isFile()
                        && now - f.lastModified() < MatchPolicy.CACHE_FRESH_MS;
                if (fresh) json = readFile(f);
                if (json == null) {
                    String got = fetch(BASE + season + "/" + league + ".json");
                    if (got != null && got.contains("\"matches\"")) {
                        json = got;
                        try (FileOutputStream o = new FileOutputStream(f)) {
                            o.write(got.getBytes(StandardCharsets.UTF_8));
                        } catch (Exception ignored) { Guard.ignored("match", ignored); }
                    } else if (f.isFile()) {
                        json = readFile(f); // stale beats absent
                    }
                }
                List<MatchPolicy.Fixture> parsed = parse(league, json);
                if (!parsed.isEmpty()) leaguesLoaded++;
                all.addAll(parsed);
            }
            if (gen != GEN.get()) return;
            if (all.isEmpty()) {
                // Total fetch failure: keep proven cached slide/chips.
                final MatchPolicy.Fixture cached = cachedTop(app);
                new android.os.Handler(android.os.Looper.getMainLooper())
                        .post(() -> { if (gen == GEN.get())
                            cb.onFixtures(cached, new ArrayList<>()); });
                return;
            }
            final MatchPolicy.Fixture top = MatchPolicy.topMatch(all, now);
            final List<MatchPolicy.Fixture> up =
                    MatchPolicy.upcoming(all, now, top, 6);
            // Partial payload never clears a proven top match.
            if (top != null || leaguesLoaded >= LEAGUES.length)
                persistTop(top);
            DiagLog.log(app, "match refresh fixtures=" + all.size()
                    + " top=" + (top == null ? "none"
                    : top.league + " " + top.team1 + " x " + top.team2));
            new android.os.Handler(android.os.Looper.getMainLooper())
                    .post(() -> { if (gen == GEN.get()) cb.onFixtures(top, up); });
        }, "match-fixtures").start();
    }
}
