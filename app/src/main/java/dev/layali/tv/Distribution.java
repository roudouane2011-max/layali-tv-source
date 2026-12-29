package dev.layali.tv;

/** Play flavour gates (owner decisions 2026-12-26): user sources only,
 *  free first, no self-update, no team crests, no external subscription.
 *
 *  AUDIT-1 (2026-12-28): PLAY used to be read through
 *  {@code Class.forName("dev.layali.tv.BuildConfig")} with
 *  {@code catch (Throwable) -> false}. That made the whole Play policy
 *  surface <em>fail open</em>: if the field were ever shrunk, renamed or
 *  unreadable, a Play APK would silently re-enable the built-in free
 *  catalogue ({@code StoreSettings.freeCatalogOn}), the self-updater
 *  ({@code UpdateChecker}), team crests ({@code MatchPolicy}), the WhatsApp
 *  link and the diagnostics page — i.e. exactly the things that block Play
 *  review — and nothing (no test, no gate) would have noticed. The only
 *  thing preventing that was a {@code -keep} rule sitting in
 *  {@code app/r8-manual.pro}, a file whose own header says it is for the
 *  retired manual pipeline.
 *
 *  It is now a direct compile-time constant reference. R8 folds it, so no
 *  keep rule is load-bearing any more, and there is no catch-all that can
 *  flip it. The pure-Java gate compiles a stub
 *  {@code test/support/dev/layali/tv/BuildConfig.java} instead of
 *  generated BuildConfig, which is why the reflection was added. */
public final class Distribution {
    private Distribution() {}

    /** True only in the {@code play} flavour (buildConfigField in
     *  app/build.gradle). Never inferred at runtime. */
    public static final boolean PLAY = BuildConfig.PLAY;

    public static int adultFilterDefault() { return PLAY ? 1 : 0; }
}
