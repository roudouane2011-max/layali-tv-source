package dev.layali.tv;

import android.app.Application;

/**
 * Play flavour: no ML Kit on the classpath at all.
 *
 * {@code com.google.mlkit:translate} is a {@code directImplementation}
 * dependency (app/build.gradle), so this source set has no {@code MlKit}
 * to initialize and no twin work to do — {@code PlotTranslator} is a
 * pass-through here and the native library is excluded for the 16 KB
 * page-size rule. Same class name and signature as the direct flavour so
 * {@code ItpvApp} compiles against both.
 */
public final class MlKitInit {
    private MlKitInit() {}

    /** No-op in the Play build. */
    public static void ensure(Application app) { /* nothing to initialize */ }
}
