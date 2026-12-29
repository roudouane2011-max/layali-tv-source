package dev.layali.tv.guard;

import dev.layali.tv.StoreSettings;

import android.app.ActivityManager;
import android.app.Application;
import android.content.Context;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.view.View;
import android.view.ViewGroup;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import androidx.media3.ui.PlayerView;

import java.util.ArrayList;
import java.util.List;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import dev.layali.tv.BuildConfig;
import dev.layali.tv.Store;

/**
 * Facade of the guard: one shared event log, localized UI alerts, crash notice, report builder.
 * Nothing leaves the device: reports are shown on screen or saved to a file the user shares by hand.
 */
public final class Guard {
    public interface AlertListener { void onAlert(Level level, String text); }

    private static final EventLog LOG = new EventLog(600);
    private static final Watchdog WATCHDOG = new Watchdog();
    private static final RollingSum UI_BLOCKS = new RollingSum(10_000);
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static final ExecutorService IO = Executors.newSingleThreadExecutor();

    private static final Breadcrumbs CRUMBS = new Breadcrumbs(40);
    private static String exitSummary = "unavailable";
    private static Application app;
    private static File dir;
    private static AlertListener alertListener;
    private static long lastAlertAt = -100000;
    private static String lastAlertMsg = "";

    private Guard() {}

    public static synchronized void init(Application a) {
        if (app != null) return;
        app = a;
        dir = new File(a.getFilesDir(), "guard");
        //noinspection ResultOfMethodCallIgnored
        dir.mkdirs();
        File cur = new File(dir, "events.log");
        File prev = new File(dir, "events.prev");
        if (cur.exists()) {
            //noinspection ResultOfMethodCallIgnored
            prev.delete();
            //noinspection ResultOfMethodCallIgnored
            cur.renameTo(prev);
        }
        LOG.setSink(new EventLog.Sink() {
            @Override public void write(final Event e) {
                IO.execute(new Runnable() {
                    @Override public void run() { append(EventLog.line(e)); }
                });
            }
        });
        log(Level.INFO, "app", "session start");
        crumb("session start");
        readExitReasons(a);
        GuardInstaller.install(a);
    }

    private static void append(String line) {
        try {
            File f = new File(dir, "events.log");
            if (f.length() > 512 * 1024) {
                File old = new File(dir, "events.old");
                //noinspection ResultOfMethodCallIgnored
                old.delete();
                //noinspection ResultOfMethodCallIgnored
                f.renameTo(old);
            }
            try (FileOutputStream o = new FileOutputStream(f, true)) {
                o.write((line + "\n").getBytes(StandardCharsets.UTF_8));
            }
        } catch (Throwable ignored) {
            // the guard must never crash the app
        }
    }

    // ---------------------------------------------------------------- logging

    private static long lastExportAt;

    /** Writes the full diagnostic report to the app's external files dir so a
     *  RELEASE build can be inspected with
     *  adb pull /sdcard/Android/data/dev.layali.tv/files/layali-diag.txt
     *  (logcat stays silent in release by design). Rate limited, off-thread. */
    public static void exportForAdb() {
        final Application a = app;
        if (a == null) return;
        long now = SystemClock.elapsedRealtime();
        synchronized (Guard.class) {
            if (now - lastExportAt < 15_000) return;
            lastExportAt = now;
        }
        IO.execute(new Runnable() {
            @Override public void run() {
                try {
                    File d = a.getExternalFilesDir(null);
                    if (d == null) return;
                    String text = dev.layali.tv.DiagReport.build(a, false);
                    File tmp = new File(d, "layali-diag.tmp");
                    try (FileOutputStream o = new FileOutputStream(tmp, false)) {
                        o.write(text.getBytes(StandardCharsets.UTF_8));
                    }
                    File out = new File(d, "layali-diag.txt");
                    //noinspection ResultOfMethodCallIgnored
                    out.delete();
                    //noinspection ResultOfMethodCallIgnored
                    tmp.renameTo(out);
                } catch (Throwable ignored) {
                    // the guard must never crash the app
                }
            }
        });
    }

    public static void log(Level level, String tag, String msg) {
        LOG.add(System.currentTimeMillis(), level, tag, msg);
        // logcat used to be completely silent for this package (every
        // line went to the on-device file only), which made field bugs
        // undebuggable with the one tool every developer has. Debug
        // builds only: a release APK keeps its no-logcat promise.
        if (BuildConfig.DEBUG) {
            int prio = level == Level.ERROR ? android.util.Log.ERROR
                    : level == Level.WARN ? android.util.Log.WARN
                    : android.util.Log.INFO;
            android.util.Log.println(prio, "Layali/" + tag, msg == null ? "" : msg);
        }
    }

    private static final java.util.Set<String> IGNORED_SEEN =
            java.util.Collections.synchronizedSet(new java.util.HashSet<String>());

    /** v1.97 catch policy: a best-effort failure that used to vanish in
     *  an empty catch is recorded once per (tag, exception class) per
     *  process — visible in diagnostics, never a log flood, and the
     *  caller's behaviour is unchanged. */
    public static void ignored(String tag, Throwable e) {
        String key = tag + ":" + (e == null ? "?" : e.getClass().getSimpleName());
        if (IGNORED_SEEN.add(key)) {
            // The class name alone was not actionable: record the
            // redacted message and the first app frame, once per
            // (tag, class) per process so there is no log flood.
            StringBuilder b = new StringBuilder("ignored ").append(key);
            String msg = e == null ? null : e.getMessage();
            if (msg != null && !msg.isEmpty()) {
                b.append(" — ").append(Redactor.clean(msg));
            }
            String frame = firstAppFrame(e);
            if (!frame.isEmpty()) b.append(" @ ").append(frame);
            log(Level.WARN, tag, b.toString());
        }
        count("ignored." + tag);
    }

    /** First stack frame that belongs to this app, "Class.method:line". */
    private static String firstAppFrame(Throwable e) {
        if (e == null) return "";
        StackTraceElement[] st = e.getStackTrace();
        if (st == null) return "";
        for (StackTraceElement el : st) {
            if (el == null) continue;
            String cls = el.getClassName();
            if (cls != null && cls.startsWith("dev.layali")) {
                int dot = cls.lastIndexOf('.');
                return cls.substring(dot + 1) + "." + el.getMethodName()
                        + ":" + el.getLineNumber();
            }
        }
        return "";
    }

    /**
     * Are the layout/focus audits allowed to run? They walk the view
     * tree 350 ms after every screen settles (up to 600 views plus an
     * O(n^2) sibling check) — pure UI-thread jank on a 1.6 GB TV box
     * when it runs in release for a diagnostics feature nobody asked
     * for. Debug builds and the Settings toggle keep it available.
     */
    public static boolean auditsEnabled() {
        if (BuildConfig.DEBUG) return true;
        try {
            return StoreSettings.settingInt("uiaudit", 0) == 1;
        } catch (Throwable t) {
            return false;
        }
    }

    public static void count(String key) { LOG.count(key, 1); }

    public static void count(String key, int n) { LOG.count(key, n); }

    public static EventLog events() { return LOG; }

    public static Watchdog watchdog() { return WATCHDOG; }

    static void uiBlocked() {
        UI_BLOCKS.add(SystemClock.elapsedRealtime(), 1);
        count("ui.blocked");
    }

    public static int uiBlocksLast() {
        return (int) UI_BLOCKS.sum(SystemClock.elapsedRealtime());
    }

    // ---------------------------------------------------------------- breadcrumbs / exit / memory (P0)

    /** Record a sanitised last-action crumb (screen/action kind only). */
    public static void crumb(String what) {
        String line = CRUMBS.add(System.currentTimeMillis(), what);
        if (line == null || dir == null) return;
        IO.execute(new Runnable() {
            @Override public void run() {
                try {
                    File f = new File(dir, "breadcrumbs.log");
                    if (f.length() > 64 * 1024) {
                        File old = new File(dir, "breadcrumbs.old");
                        //noinspection ResultOfMethodCallIgnored
                        old.delete();
                        //noinspection ResultOfMethodCallIgnored
                        f.renameTo(old);
                    }
                    try (FileOutputStream o = new FileOutputStream(f, true)) {
                        o.write((line + "\n").getBytes(StandardCharsets.UTF_8));
                    }
                } catch (Throwable ignored) { /* intentional: best-effort, failure keeps current state */ }
            }
        });
    }

    public static String breadcrumbs() { return CRUMBS.render(); }

    public static String previousBreadcrumbs() {
        return readTail(new File(dir, "breadcrumbs.old"), 20);
    }

    public static String exitSummary() { return exitSummary; }

    /** Previous process exit reasons (API 30+): reason/status/importance
     *  and memory only — never the system description text. */
    private static void readExitReasons(Application a) {
        if (Build.VERSION.SDK_INT < 30) { exitSummary = "api<30"; return; }
        try {
            ActivityManager am = (ActivityManager)
                    a.getSystemService(Context.ACTIVITY_SERVICE);
            if (am == null) return;
            java.util.List<android.app.ApplicationExitInfo> exits =
                    am.getHistoricalProcessExitReasons(a.getPackageName(), 0, 5);
            if (exits == null || exits.isEmpty()) { exitSummary = "none recorded"; return; }
            StringBuilder sb = new StringBuilder();
            for (android.app.ApplicationExitInfo e : exits) {
                String reason = dev.layali.tv.DiagPolicy.exitReasonName(e.getReason());
                count("exit." + reason);
                long ageMin = Math.max(0,
                        (System.currentTimeMillis() - e.getTimestamp()) / 60000L);
                if (sb.length() > 0) sb.append(" | ");
                sb.append(reason)
                        .append(" status=").append(e.getStatus())
                        .append(" importance=").append(e.getImportance())
                        .append(" pssMb=").append(e.getPss() / 1024)
                        .append(" rssMb=").append(e.getRss() / 1024)
                        .append(" ageMin=").append(ageMin);
            }
            exitSummary = sb.toString();
            log(Level.INFO, "app", "prevExit " + exitSummary);
        } catch (Throwable ignored) {
            exitSummary = "unavailable";
        }
    }

    /** PSS / native / java heap snapshot, MB. */
    public static String memorySummary() {
        try {
            android.os.Debug.MemoryInfo mi = new android.os.Debug.MemoryInfo();
            android.os.Debug.getMemoryInfo(mi);
            Runtime rt = Runtime.getRuntime();
            return "pss " + (mi.getTotalPss() / 1024) + "MB"
                    + " | nativeHeap " + (android.os.Debug.getNativeHeapAllocatedSize() / (1024 * 1024))
                    + "/" + (android.os.Debug.getNativeHeapSize() / (1024 * 1024)) + "MB"
                    + " | javaHeap " + ((rt.totalMemory() - rt.freeMemory()) / (1024 * 1024))
                    + "/" + (rt.maxMemory() / (1024 * 1024)) + "MB";
        } catch (Throwable ignored) {
            return "unknown";
        }
    }

    /** Delta counters: snapshot saved at each diagnostics open. */
    public static java.util.Map<String, Integer> loadPreviousCounters() {
        java.util.Map<String, Integer> out = new java.util.TreeMap<>();
        if (dir == null) return out;
        String text = readTail(new File(dir, "counters.prev"), 400);
        for (String line : text.split("\n")) {
            int eq = line.lastIndexOf('=');
            if (eq <= 0) continue;
            try {
                out.put(line.substring(0, eq).trim(),
                        Integer.parseInt(line.substring(eq + 1).trim()));
            } catch (NumberFormatException ignored) { /* intentional: best-effort, failure keeps current state */ }
        }
        return out;
    }

    public static void saveCountersSnapshot() {
        if (dir == null) return;
        final java.util.Map<String, Integer> snap = LOG.counters();
        IO.execute(new Runnable() {
            @Override public void run() {
                try (FileOutputStream o = new FileOutputStream(
                        new File(dir, "counters.prev"))) {
                    for (java.util.Map.Entry<String, Integer> e : snap.entrySet())
                        o.write((e.getKey() + "=" + e.getValue() + "\n")
                                .getBytes(StandardCharsets.UTF_8));
                } catch (Throwable ignored) { /* intentional: best-effort, failure keeps current state */ }
            }
        });
    }

    // ---------------------------------------------------------------- alerts

    /** Main thread only. */
    public static void setAlertListener(AlertListener l) { alertListener = l; }

    /** Any thread. Rate-limited and de-duplicated so the screen never floods. */
    public static void alert(final Level level, final String text) {
        MAIN.post(new Runnable() {
            @Override public void run() {
                long now = SystemClock.elapsedRealtime();
                long gap = level == Level.ERROR ? 1000 : 3000;
                if (text.equals(lastAlertMsg) && now - lastAlertAt < 10_000) return;
                if (now - lastAlertAt < gap) return;
                lastAlertAt = now;
                lastAlertMsg = text;
                if (alertListener != null) alertListener.onAlert(level, text);
            }
        });
    }

    // ---------------------------------------------------------------- crash notice

    private static File crashFile() { return new File(dir, "last-crash.txt"); }

    static void writeCrash(String text) {
        try (FileOutputStream o = new FileOutputStream(crashFile())) {
            o.write(Redactor.clean(text.length() > 6000 ? text.substring(0, 6000) : text).getBytes(StandardCharsets.UTF_8));
        } catch (Throwable ignored) {
            // nothing else we can do while crashing
        }
    }

    /**
     * Exception class of the last recorded crash, or "" — class name
     * only (no message, no stack) for aggregated diagnostics.
     */
    public static String lastCrashClass() {
        if (dir == null) return "";
        String text = readHead(new File(dir, "last-crash.seen.txt"));
        if (text.isEmpty()) text = readHead(crashFile());
        for (String line : text.split("\n")) {
            String s = line.trim();
            if (s.startsWith("thread=") || s.isEmpty()) continue;
            int colon = s.indexOf(':');
            String cls = (colon > 0 ? s.substring(0, colon) : s).trim();
            return cls;
        }
        return "";
    }

    private static String readHead(File f) {
        try (FileInputStream in = new FileInputStream(f)) {
            byte[] buf = new byte[512];
            int n = in.read(buf);
            return n > 0 ? new String(buf, 0, n, StandardCharsets.UTF_8) : "";
        } catch (Exception e) { return ""; }
    }

    /** True once if the previous session ended in a crash we recorded. */
    public static boolean consumeCrashNotice() {
        if (dir == null) return false;
        File f = crashFile();
        if (!f.exists()) return false;
        File seen = new File(dir, "last-crash.seen.txt");
        //noinspection ResultOfMethodCallIgnored
        seen.delete();
        return f.renameTo(seen);
    }

    // ---------------------------------------------------------------- report

    public static String report() {
        StringBuilder sb = new StringBuilder();
        sb.append("Layali TV diagnostic report\n");
        sb.append("== device ==\n");
        try {
            android.content.pm.PackageInfo pi =
                    app.getPackageManager().getPackageInfo(app.getPackageName(), 0);
            long code = Build.VERSION.SDK_INT >= 28 ? pi.getLongVersionCode() : pi.versionCode;
            sb.append("app Layali TV ").append(pi.versionName)
                    .append(" (build ").append(code).append(")\n");
        } catch (Throwable ignored) { /* version unknown */ }
        boolean tv = false;
        try { tv = dev.layali.tv.UiAdaptive.isTV(app); } catch (Throwable ignored) { }
        sb.append("deviceType ").append(tv ? "TV" : "phone/tablet").append('\n');
        sb.append("manufacturer ").append(Build.MANUFACTURER)
                .append(" | brand ").append(Build.BRAND)
                .append(" | model ").append(Build.MODEL)
                .append(" | device ").append(Build.DEVICE).append('\n');
        sb.append("android ").append(Build.VERSION.RELEASE)
                .append(" (sdk ").append(Build.VERSION.SDK_INT).append(")\n");
        ActivityManager am = (ActivityManager) app.getSystemService(Context.ACTIVITY_SERVICE);
        if (am != null) {
            ActivityManager.MemoryInfo mi = new ActivityManager.MemoryInfo();
            am.getMemoryInfo(mi);
            sb.append("ramTotal ").append(mi.totalMem / (1024 * 1024)).append("MB")
                    .append(" | ramAvail ").append(mi.availMem / (1024 * 1024)).append("MB")
                    .append(" | lowMemory ").append(mi.lowMemory)
                    .append(" | memoryClass ").append(am.getMemoryClass()).append("MB")
                    .append(" | lowRamDevice ").append(am.isLowRamDevice()).append('\n');
        }
        sb.append("heapMax ").append(Runtime.getRuntime().maxMemory() / (1024 * 1024))
                .append("MB | locale ").append(Locale.getDefault()).append('\n');
        sb.append("network ").append(networkSummary()).append('\n');
        sb.append("bufferLevel ").append(WATCHDOG.level()).append('\n');
        sb.append("prevExit ").append(exitSummary).append('\n');
        sb.append("memory ").append(memorySummary()).append('\n');
        sb.append("== breadcrumbs ==\n").append(CRUMBS.render());
        sb.append("== problem summary ==\n");
        sb.append("errors ").append(LOG.get("level.error"))
                .append(" | warnings ").append(LOG.get("level.warn"))
                .append(" | uiBlocked ").append(LOG.get("ui.blocked")).append('\n');
        String crashCls = lastCrashClass();
        sb.append("lastCrashClass ").append(crashCls.isEmpty() ? "none" : crashCls).append('\n');
        String lastErr = "";
        for (Event e : LOG.snapshot()) {
            if (e.level == Level.ERROR) lastErr = EventLog.line(e);
        }
        if (!lastErr.isEmpty()) sb.append("lastError ").append(lastErr).append('\n');
        sb.append(LOG.render("", 250));
        String crash = readTail(new File(dir, "last-crash.seen.txt"), 40);
        if (crash.isEmpty()) crash = readTail(crashFile(), 40);
        if (!crash.isEmpty()) sb.append("== last crash ==\n").append(crash).append('\n');
        String prev = readTail(new File(dir, "events.prev"), 120);
        if (!prev.isEmpty()) sb.append("== previous session (tail) ==\n").append(prev).append('\n');
        // Final scrub: no credentials, hosts, emails or IPs leave
        // in a shared report even if a log line slipped through.
        return Redactor.cleanReport(sb.toString());
    }

    private static String networkSummary() {
        try {
            ConnectivityManager cm = (ConnectivityManager) app.getSystemService(Context.CONNECTIVITY_SERVICE);
            Network n = cm.getActiveNetwork();
            if (n == null) return "none";
            NetworkCapabilities c = cm.getNetworkCapabilities(n);
            if (c == null) return "unknown";
            String t = c.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) ? "wifi"
                    : c.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) ? "ethernet"
                    : c.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) ? "cellular" : "other";
            return t + " down~" + (c.getLinkDownstreamBandwidthKbps() / 1000) + "Mbps (link estimate)";
        } catch (Throwable t) {
            return "unknown";
        }
    }

    private static String readTail(File f, int lines) {
        if (f == null || !f.exists()) return "";
        ArrayDeque<String> q = new ArrayDeque<>();
        try (BufferedReader r = new BufferedReader(new InputStreamReader(new FileInputStream(f), StandardCharsets.UTF_8))) {
            String s;
            while ((s = r.readLine()) != null) {
                q.addLast(s);
                if (q.size() > lines) q.removeFirst();
            }
        } catch (Throwable ignored) {
            return "";
        }
        StringBuilder sb = new StringBuilder();
        for (String s : q) sb.append(s).append('\n');
        return sb.toString();
    }

    // ------------------------------------------------------------------ structure audit

    /** A layout/state inconsistency found by an activity self-check: logged, and only
     *  popped up on screen in debug builds so shipped builds never cover the UI. */
    public static void audit(String what) {
        log(Level.WARN, "guard", "structure: " + what);
        if (!dev.layali.tv.BuildConfig.DEBUG) return;
        if (app != null) alert(Level.WARN, app.getString(dev.layali.tv.R.string.alert_structure, what));
    }

    /**
     * Walk a laid-out view tree looking for structural defects: visible text with zero size,
     * text clipped outside its parent, and overlapping siblings inside a LinearLayout.
     * Scrollable content (lists, horizontal rows) is exempt from the clipping check.
     * Runs after layout; violations are logged and shown as one alert (rate-limited).
     */
    public static void auditViewTree(final View root, final String screen) {
        if (root == null || !auditsEnabled()) return;
        // Delay briefly so this measures the settled layout, not a mid-measure frame.
        root.postDelayed(new Runnable() {
            @Override public void run() {
                List<String> bad = new ArrayList<>();
                walk(root, false, bad, new int[]{0});
                if (!bad.isEmpty()) {
                    count("ui.layoutIssue");
                    for (String b : bad) if (b.startsWith("overlap")) count("ui.collision");
                    log(Level.WARN, "ui", "layout " + screen + ": " + bad.get(0));
                    StringBuilder sb = new StringBuilder();
                    for (int i = 0; i < bad.size() && i < 3; i++) {
                        if (i > 0) sb.append("; ");
                        sb.append(bad.get(i));
                    }
                    audit(screen + ": " + sb.toString());
                }
            }
        }, 350);
    }

    /** TV focus sanity: a screen with no visible focused view strands
     *  the remote. Phone touch focus may legitimately be null — caller
     *  gates this to TV only. */
    public static void auditFocus(final View root, final String screen) {
        if (root == null || !auditsEnabled()) return;
        root.postDelayed(new Runnable() {
            @Override public void run() {
                try {
                    if (root.isInTouchMode()) return; // touch navigation: no remote focus expected
                    View f = root.findFocus();
                    if (f == null || f.getVisibility() != View.VISIBLE
                            || f.getWidth() <= 0 || f.getHeight() <= 0) {
                        count("ui.focusIssue");
                        log(Level.WARN, "ui", "focus issue on " + screen
                                + (f == null ? " (none focused)" : " (focused view not visible)"));
                    }
                } catch (Throwable ignored) { /* intentional: best-effort, failure keeps current state */ }
            }
        }, 1500);
    }

    private static void walk(View v, boolean inScroll, List<String> bad, int[] budget) {
        if (budget[0]++ > 600 || bad.size() >= 3) return;
        if (v.getVisibility() != View.VISIBLE) return; // hidden subtrees are unmeasured, not defects
        if (v instanceof PlayerView) return; // library-internal views are not our layout
        boolean scroll = inScroll || v instanceof ScrollView || v instanceof HorizontalScrollView;
        if (v.getVisibility() == View.VISIBLE && !scroll && v instanceof TextView) {
            String text = ((TextView) v).getText().toString().trim();
            if (!text.isEmpty()) {
                View p = v.getParent() instanceof View ? (View) v.getParent() : null;
                // Only judge on a settled layout: an unmeasured parent, a view mid-layout
                // (width stale from an earlier empty text/pass), or a pending layout
                // request all produce false zero-size/clipped reports.
                boolean parentMeasured = p != null && p.getWidth() > 0 && p.getHeight() > 0
                        && v.isLaidOut() && p.isLaidOut()
                        && !v.isLayoutRequested() && !p.isLayoutRequested();
                if (parentMeasured && (v.getWidth() <= 0 || v.getHeight() <= 0)) {
                    bad.add("zero-size text '" + abbrev(text) + "'");
                } else if (parentMeasured
                        && (v.getRight() > p.getWidth() + 4 || v.getBottom() > p.getHeight() + 4)) {
                    bad.add("clipped text '" + abbrev(text) + "'");
                }
            }
        }
        if (v instanceof LinearLayout) checkSiblingOverlap((LinearLayout) v, bad);
        if (v instanceof ViewGroup) {
            ViewGroup g = (ViewGroup) v;
            for (int i = 0; i < g.getChildCount(); i++) walk(g.getChildAt(i), scroll, bad, budget);
        }
    }

    private static void checkSiblingOverlap(LinearLayout parent, List<String> bad) {
        int n = parent.getChildCount();
        for (int i = 0; i < n && bad.size() < 3; i++) {
            View a = parent.getChildAt(i);
            if (a.getVisibility() != View.VISIBLE || a.getWidth() <= 0) continue;
            for (int j = i + 1; j < n; j++) {
                View b = parent.getChildAt(j);
                if (b.getVisibility() != View.VISIBLE || b.getWidth() <= 0) continue;
                int ox = Math.min(a.getRight(), b.getRight()) - Math.max(a.getLeft(), b.getLeft());
                int oy = Math.min(a.getBottom(), b.getBottom()) - Math.max(a.getTop(), b.getTop());
                if (ox > 4 && oy > 4) {
                    bad.add("overlap in " + parent.getClass().getSimpleName());
                    return;
                }
            }
        }
    }

    private static String abbrev(String s) { return s.length() > 24 ? s.substring(0, 24) : s; }

    public static void clear() {
        LOG.clear();
        IO.execute(new Runnable() {
            @Override public void run() {
                for (String n : new String[]{"events.log", "events.old", "events.prev", "last-crash.seen.txt"}) {
                    //noinspection ResultOfMethodCallIgnored
                    new File(dir, n).delete();
                }
            }
        });
    }
}
