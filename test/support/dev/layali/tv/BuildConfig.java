package dev.layali.tv;

/**
 * TEST SUPPORT ONLY — stand-in for the Gradle-generated
 * {@code dev.layali.tv.BuildConfig}.
 *
 * Why this exists: {@code Distribution} used to reach the flavour flag
 * reflectively ({@code Class.forName("dev.layali.tv.BuildConfig")}) purely
 * so the pure-Java gate could compile it without generated sources. That
 * made every Play compliance gate fail OPEN if the reflection ever broke
 * (see the note in Distribution.java). The flag is now a direct constant
 * reference, and this stub is what satisfies it under
 * {@code tools/run-tests.sh} / {@code run_tests.ps1}.
 *
 * Values here mirror the <em>direct</em> flavour (buildConfigField
 * PLAY=false, DEBUG=false in app/build.gradle). {@code DistributionTest}
 * asserts both the stub shape and that no reflective read survives in the
 * production source, so the fail-open path cannot come back unnoticed.
 *
 * There is no class clash: the real BuildConfig is generated into
 * app/build/generated and is never part of test/sources.txt.
 */
public final class BuildConfig {
    private BuildConfig() {}

    public static final boolean DEBUG = false;
    public static final boolean PLAY = false;
}
