package dev.layali.tv.guard;

import android.app.Activity;
import android.app.Application;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;

import java.io.PrintWriter;
import java.io.StringWriter;
import java.util.Locale;
import java.util.concurrent.atomic.AtomicLong;

import dev.layali.tv.R;

/** Crash recorder, foreground tracker and main-thread (UI freeze) watchdog. */
final class GuardInstaller {
    private static volatile int started;

    private GuardInstaller() {}

    static void install(final Application app) {
        app.registerActivityLifecycleCallbacks(new Application.ActivityLifecycleCallbacks() {
            @Override public void onActivityCreated(Activity a, Bundle b) {}
            @Override public void onActivityStarted(Activity a) { started++; }
            @Override public void onActivityResumed(Activity a) {
                Guard.crumb("screen " + a.getClass().getSimpleName());
            }
            @Override public void onActivityPaused(Activity a) {}
            @Override public void onActivityStopped(Activity a) { started--; }
            @Override public void onActivitySaveInstanceState(Activity a, Bundle b) {}
            @Override public void onActivityDestroyed(Activity a) {}
        });

        final Thread.UncaughtExceptionHandler prev = Thread.getDefaultUncaughtExceptionHandler();
        Thread.setDefaultUncaughtExceptionHandler(new Thread.UncaughtExceptionHandler() {
            @Override public void uncaughtException(Thread t, Throwable e) {
                try {
                    StringWriter sw = new StringWriter();
                    e.printStackTrace(new PrintWriter(sw));
                    String text = "thread=" + t.getName() + "\n" + sw;
                    Guard.crumb("crash " + e.getClass().getSimpleName()
                            + " thread=" + (t == Looper.getMainLooper().getThread()
                                    ? "main" : "background"));
                    Guard.count("crash." + (t == Looper.getMainLooper().getThread()
                            ? "main" : "background"));
                    Guard.writeCrash(text + "\n== breadcrumbs ==\n" + Guard.breadcrumbs());
                    Guard.log(Level.ERROR, "crash", e.getClass().getName() + ": " + e.getMessage());
                } catch (Throwable ignored) {
                    // never fail inside the crash handler
                }
                if (prev != null) prev.uncaughtException(t, e);
            }
        });

        startMainWatchdog(app);
    }

    private static void startMainWatchdog(final Application app) {
        final Handler main = new Handler(Looper.getMainLooper());
        Thread w = new Thread(new Runnable() {
            @Override public void run() {
                while (true) {
                    try {
                        if (started <= 0) { Thread.sleep(1500); continue; }
                        final AtomicLong ack = new AtomicLong(0);
                        final long sent = SystemClock.elapsedRealtime();
                        main.post(new Runnable() {
                            @Override public void run() { ack.set(SystemClock.elapsedRealtime()); }
                        });
                        // 0.6 s checkpoint: a stall that ends before 2 s is still
                        // a visible hitch, so remember WHERE the UI thread was.
                        Thread.sleep(600);
                        String early = ack.get() == 0
                                ? topFrames(Looper.getMainLooper().getThread().getStackTrace())
                                : null;
                        Thread.sleep(1400);
                        if (ack.get() != 0) {
                            if (early != null) {
                                long d = ack.get() - sent;
                                Guard.count("ui.slow");
                                Guard.log(Level.WARN, "ui", "main thread slow ~" + d
                                        + " ms at " + early);
                            }
                            continue;
                        }

                        // the UI thread did not answer for 2 s: capture where it is stuck
                        String where = topFrames(Looper.getMainLooper().getThread().getStackTrace());
                        Guard.uiBlocked();
                        Guard.log(Level.WARN, "ui", "main thread blocked >2s at " + where);
                        Guard.exportForAdb();
                        while (ack.get() == 0 && SystemClock.elapsedRealtime() - sent < 30_000) Thread.sleep(250);
                        long total = SystemClock.elapsedRealtime() - sent;
                        if (total >= 5000) {
                            Guard.count("ui.anrSuspect");
                            Guard.crumb("anr suspect " + total + "ms");
                            Guard.log(Level.ERROR, "ui", "ANR suspect: main thread blocked "
                                    + total + " ms");
                        }
                        Guard.log(Level.WARN, "ui", "main thread freed after " + total + " ms");
                        Guard.alert(Level.WARN, app.getString(R.string.alert_ui_blocked,
                                String.format(Locale.US, "%.1f", total / 1000.0)));
                    } catch (InterruptedException e) {
                        return;
                    } catch (Throwable ignored) {
                        // keep watching
                    }
                }
            }
        }, "itpv-ui-watchdog");
        w.setDaemon(true);
        w.start();
    }

    private static String topFrames(StackTraceElement[] st) {
        StringBuilder sb = new StringBuilder();
        int n = 0;
        for (StackTraceElement e : st) {
            if (e.getClassName().startsWith("dev.layali")) {
                sb.append(e.getClassName().substring(e.getClassName().lastIndexOf('.') + 1))
                        .append('.').append(e.getMethodName()).append(':').append(e.getLineNumber()).append(" < ");
                if (++n >= 4) break;
            }
        }
        if (n == 0 && st.length > 0) {
            sb.append(st[0].getClassName()).append('.').append(st[0].getMethodName());
        }
        return sb.toString();
    }
}
