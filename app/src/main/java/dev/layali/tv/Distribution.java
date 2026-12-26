package dev.layali.tv;

/** Play flavour gates (owner decisions 2026-12-26): user sources only,
 *  free first, no self-update, no team crests, no external subscription.
 *  Read reflectively so pure-Java tests compile without generated
 *  BuildConfig; Gradle flavors set BuildConfig.PLAY. */
public final class Distribution {
    private Distribution() {}
    public static final boolean PLAY = readPlay();
    private static boolean readPlay() {
        try {
            return Boolean.TRUE.equals(Class.forName("dev.layali.tv.BuildConfig")
                    .getField("PLAY").get(null));
        } catch (Throwable t) { return false; }
    }
    public static int adultFilterDefault() { return PLAY ? 1 : 0; }
}
