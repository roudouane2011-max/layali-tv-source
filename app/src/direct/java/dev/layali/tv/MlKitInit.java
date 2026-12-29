package dev.layali.tv;

import android.app.Application;
import android.content.Context;

import com.google.mlkit.common.MlKit;

import dev.layali.tv.guard.Guard;
import dev.layali.tv.guard.Level;

/**
 * Explicit ML Kit bootstrap for the {@code direct} flavour.
 *
 * Why this exists: app/src/main/AndroidManifest.xml removes
 * {@code com.google.mlkit.common.internal.MlKitInitProvider} (the
 * "Gradle-equivalence" trim, v1.107). That provider is the only thing that
 * normally calls {@code MlKit.initialize(Context)} — verified in
 * {@code common-18.11.0}, where {@code MlKit.initialize(Landroid/content/Context;)V}
 * is what the provider's onCreate invokes. With the provider merged away
 * and no substitute, every ML Kit entry point can fail with
 * "Context is not initialized".
 *
 * The previous state was worse than a crash: {@code PlotTranslator}
 * swallows {@code Throwable} and falls back to the original plot, so a
 * broken initialization was indistinguishable from "language already
 * matches" — on-device plot localization could have been dead in every
 * Gradle build with nothing to show for it. The manifest comment justified
 * the removal by pointing at the manual pipeline, which never carried the
 * provider because it also never ran AGP's manifest merge.
 *
 * This class makes the removal deliberate: initialization happens in
 * {@link ItpvApp#onCreate()} instead of by a content provider, and a
 * failure is counted so support bundles show it.
 *
 * The {@code play} flavour has a no-op twin of this file — ML Kit is a
 * directImplementation dependency only, so the main source set must not
 * reference it.
 */
public final class MlKitInit {
    private MlKitInit() {}

    /** Idempotent; safe to call from Application.onCreate. */
    public static void ensure(Application app) {
        if (app == null) return;
        try {
            Context c = app.getApplicationContext();
            MlKit.initialize(c);
            Guard.log(Level.INFO, "mlkit", "initialized explicitly "
                    + "(MlKitInitProvider is removed from the manifest)");
        } catch (Throwable t) {
            // Never fatal: translation degrades to the source plot.
            Guard.count("mlkit.init_fail");
            Guard.log(Level.WARN, "mlkit", "initialize failed: "
                    + t.getClass().getName());
        }
    }
}
