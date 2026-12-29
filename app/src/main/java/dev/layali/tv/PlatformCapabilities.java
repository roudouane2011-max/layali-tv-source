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
        // Same rule as UiAdaptive.posterColumns, read from its pure owner: the
        // two used to repeat the literals and could drift (P0-1).
        this.posterColumns = GridColumnsPolicy.columnsForWidth(widthDp, tv);
    }

    public static PlatformCapabilities of(boolean tv, boolean touch, int widthDp) {
        return new PlatformCapabilities(tv, touch, widthDp);
    }

}
