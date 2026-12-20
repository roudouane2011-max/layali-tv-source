package dev.layali.tv;

import android.content.Context;
import android.content.pm.PackageManager;

/** One platform-capability model (IPTVnator runtime-capabilities idea,
 *  adapted to Java): every TV/phone fork in Home/Browse/Live reads this
 *  object instead of scattering UiAdaptive.isTV()/tvHero gates.
 *  Pure rule in of(); from() only gathers the device facts. */
public final class PlatformCapabilities {
    public final boolean tv;
    public final boolean touch;
    public final boolean remote;
    /** Full-screen cinematic Hero (TV and phone both, owner model). */
    public final boolean fullHero;
    /** Poster stays visible while TMDB enrichment runs (phone). */
    public final boolean posterWhileEnriching;
    /** Hero collapses away when proven items arrive (TV only). */
    public final boolean heroCollapsesOnProven;
    public final int posterColumns;

    private PlatformCapabilities(boolean tv, boolean touch, int widthDp) {
        this.tv = tv;
        this.touch = touch;
        this.remote = tv || !touch;
        this.fullHero = true;
        this.posterWhileEnriching = !tv;
        this.heroCollapsesOnProven = tv;
        this.posterColumns = UiAdaptive.columnsForWidth(widthDp, tv);
    }

    public static PlatformCapabilities of(boolean tv, boolean touch, int widthDp) {
        return new PlatformCapabilities(tv, touch, widthDp);
    }

    public static PlatformCapabilities from(Context c) {
        boolean touch = true;
        try {
            touch = c.getPackageManager()
                    .hasSystemFeature(PackageManager.FEATURE_TOUCHSCREEN);
        } catch (Exception ignored) { /* assume touch; tv flag still rules */ }
        int w = c.getResources().getConfiguration().screenWidthDp;
        return new PlatformCapabilities(UiAdaptive.isTV(c), touch, w);
    }
}
