package dev.layali.tv;

/** One platform-capability model (IPTVnator runtime-capabilities idea,
 *  adapted to Java): every TV/phone fork in Home/Browse/Live reads this
 *  object instead of scattering UiAdaptive.isTV()/tvHero gates.
 *  Pure rule in of(); from() only gathers the device facts. */
public final class PlatformCapabilities {
    public final boolean tv;
    public final boolean touch;
    public final boolean remote;
    /** Full-screen cinematic Hero: TV only. The phone model
     *  (2026-12-23) is a compact Hero over Continue Watching. */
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
        this.fullHero = tv;
        this.posterWhileEnriching = !tv;
        this.heroCollapsesOnProven = tv;
        this.posterColumns = tv ? Math.max(6, Math.min(10, (widthDp - 190) / 96))
                : Math.max(2, Math.min(6, widthDp / 110));
    }

    public static PlatformCapabilities of(boolean tv, boolean touch, int widthDp) {
        return new PlatformCapabilities(tv, touch, widthDp);
    }

}
