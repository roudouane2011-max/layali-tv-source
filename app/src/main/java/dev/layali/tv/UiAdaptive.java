package dev.layali.tv;

import android.app.ActivityManager;
import android.app.UiModeManager;
import android.content.Context;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.content.res.Configuration;
import android.view.View;

/**
 * Form-factor detection so the same APK adapts to phones, tablets and TV boxes.
 *
 * Modes:
 *  - AUTO   : detect automatically (default)
 *  - PHONE  : force phone UI (bottom bar, small text, touch-friendly)
 *  - TV     : force TV UI (left rail, large text, D-pad focus, overscan safe)
 *
 * The manual override is persisted per-device and takes precedence over auto-detection.
 * Auto-detection covers GMS TV boxes (Leanback / UI_MODE_TYPE_TELEVISION) as well as
 * cheap non-GMS boxes (IRIS 4K, etc.) that lack Leanback: no touchscreen + landscape
 * + large screen => treated as TV.
 */
public final class UiAdaptive {
    private static final String PREF_MODE = "ui_display_mode";
    // 0 = AUTO, 1 = PHONE, 2 = TV
    private static final int MODE_AUTO = 0;
    private static final int MODE_PHONE = 1;
    private static final int MODE_TV = 2;

    private UiAdaptive() {}

    /** The user's forced display mode, or MODE_AUTO when not set. */
    public static int displayMode(Context c) {
        SharedPreferences sp = Store.sp();
        if (sp == null) return MODE_AUTO;
        return sp.getInt(PREF_MODE, MODE_AUTO);
    }

    /** Persist the user's forced display mode. Callers should refresh UI after setting. */
    public static void setDisplayMode(Context c, int mode) {
        SharedPreferences sp = Store.sp();
        if (sp == null) return;
        sp.edit().putInt(PREF_MODE, mode).apply();
    }

    /** True when the effective mode (respecting manual override) is TV. */
    public static boolean isTV(Context c) {
        int mode = displayMode(c);
        return dev.layali.tv.phone.PhonePolicy.isTv(
                mode, mode == MODE_AUTO && isTvByHardware(c));
    }

    /** Hardware-based detection only (ignores manual override).
     *  Facts are gathered here; the truth table lives in
     *  phone.PhonePolicy.isTvHardware (unchanged from v1.111):
     *  1) GMS TV reports UI_MODE_TYPE_TELEVISION, 2) Leanback,
     *  3) cheap non-GMS boxes (IRIS 4K): no touchscreen + landscape
     *  + large screen. */
    public static boolean isTvByHardware(Context c) {
        boolean television = false, leanback = false, touch = true;
        try {
            UiModeManager um = (UiModeManager) c.getSystemService(Context.UI_MODE_SERVICE);
            television = um != null
                    && um.getCurrentModeType() == Configuration.UI_MODE_TYPE_TELEVISION;
        } catch (Exception ignored) { /* intentional: best-effort, failure keeps current state */ }
        try {
            leanback = c.getPackageManager()
                    .hasSystemFeature(PackageManager.FEATURE_LEANBACK);
        } catch (Exception ignored) { /* intentional: best-effort, failure keeps current state */ }
        Configuration cfg = c.getResources().getConfiguration();
        try {
            touch = c.getPackageManager()
                    .hasSystemFeature(PackageManager.FEATURE_TOUCHSCREEN);
        } catch (Exception ignored) { /* intentional: best-effort, failure keeps current state */ }
        return dev.layali.tv.phone.PhonePolicy.isTvHardware(
                television, leanback, touch,
                cfg.orientation == Configuration.ORIENTATION_LANDSCAPE,
                cfg.smallestScreenWidthDp, cfg.screenWidthDp);
    }

    /** Low-end thresholds (perf audit 2026-12-27): RAM ≤2GB or a
     *  ≤256MB heap. The old <1600MB line missed the owner's TV
     *  (1684MB reported), so it decoded ARGB_8888 posters at double
     *  size and the image cache held ~21 posters. */
    static final long LOW_END_RAM_BYTES = 2048L * 1024 * 1024;
    static final long LOW_END_HEAP_BYTES = 256L * 1024 * 1024;

    /** Pure low-end rule: small RAM or small heap is low-end even on
     *  a 64-bit SoC; otherwise only a 32-bit process counts. A zero
     *  reading means "unknown" and never decides by itself. */
    static boolean isLowEnd(long totalMemBytes, long maxHeapBytes,
                            boolean is64Bit) {
        if (totalMemBytes > 0 && totalMemBytes <= LOW_END_RAM_BYTES)
            return true;
        if (maxHeapBytes > 0 && maxHeapBytes <= LOW_END_HEAP_BYTES)
            return true;
        return !is64Bit;
    }

    /** Device fact, computed once: isLowEnd is asked per poster bind
     *  (ImageLoader) and each ask queried ActivityManager. -1 unknown. */
    private static volatile int lowEndCache = -1;

    /** True when the device is likely low-end (≤2GB RAM, ≤256MB heap,
     *  or a 32-bit process). Used to disable expensive animations and
     *  auto-carousels and to halve poster bitmaps on cheap boxes. */
    public static boolean isLowEnd(Context c) {
        int cached = lowEndCache;
        if (cached >= 0) return cached == 1;
        long totalMem = 0;
        try {
            ActivityManager am = (ActivityManager) c.getSystemService(Context.ACTIVITY_SERVICE);
            if (am != null) {
                ActivityManager.MemoryInfo mi = new ActivityManager.MemoryInfo();
                am.getMemoryInfo(mi);
                totalMem = mi.totalMem;
            }
        } catch (Exception ignored) { /* intentional: best-effort, failure keeps current state */ }
        long maxHeap = 0;
        try {
            maxHeap = Runtime.getRuntime().maxMemory();
        } catch (Exception ignored) { /* intentional: best-effort, failure keeps current state */ }
        // 32-bit process indicator: no 64-bit native support
        boolean is64 = false;
        try {
            String abi = android.os.Build.CPU_ABI;
            String abi2 = android.os.Build.CPU_ABI2;
            is64 = abi.contains("64") || abi2.contains("64")
                    || abi.contains("x86_64") || abi.contains("arm64")
                    || abi2.contains("arm64");
        } catch (Exception ignored) { /* assume low-end if we can't confirm 64-bit */ }
        boolean low = isLowEnd(totalMem, maxHeap, is64);
        lowEndCache = low ? 1 : 0;
        return low;
    }

    /** Gather device facts into the one capability model (v1.97). */
    public static PlatformCapabilities capabilities(Context c) {
        boolean touch = true;
        try {
            touch = c.getPackageManager()
                    .hasSystemFeature(PackageManager.FEATURE_TOUCHSCREEN);
        } catch (Exception ignored) { /* assume touch; tv flag still rules */ }
        int w = c.getResources().getConfiguration().screenWidthDp;
        return PlatformCapabilities.of(isTV(c), touch, w);
    }

    public static boolean isPhone(Context c) {
        return !isTV(c);
    }

    public static boolean isPortrait(Context c) {
        return c.getResources().getConfiguration().orientation == Configuration.ORIENTATION_PORTRAIT;
    }

    public static boolean isRtl(Context c) {
        return c.getResources().getConfiguration().getLayoutDirection() == View.LAYOUT_DIRECTION_RTL;
    }

    /** Poster grid columns for the whole viewport: 3 on phones, 8 across a
     *  960dp TV (owner 2026-12-17: posters ~25% smaller). The rule lives in
     *  GridColumnsPolicy so the gate can test it — and so no page has to keep
     *  its own copy (the live grid's hardcoded 6 was that copy). */
    public static int posterColumns(Context c) {
        int w = c.getResources().getConfiguration().screenWidthDp;
        return columnsForWidth(w, isTV(c));
    }

    /** Column rule, delegated to the pure, tested owner of it. */
    public static int columnsForWidth(int widthDp, boolean tv) {
        return GridColumnsPolicy.columnsForWidth(widthDp, tv);
    }
}
