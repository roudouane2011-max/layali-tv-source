package dev.layali.tv;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import android.app.Application;
import android.content.Context;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;

import org.junit.Assume;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;

/**
 * Flavour-compliance tests that run against the MERGED manifest and the real
 * Android framework on the JVM (Robolectric) — i.e. they check the artifact
 * Gradle produces, not the XML files the shell gate greps.
 *
 * Why these exist (audit 2026-12-28). The pure gate in /test cannot compile
 * anything importing {@code android.*}, and {@code tools/gate.sh} check 9 only
 * looks for the literal string {@code tools:node="remove"} inside
 * {@code app/src/play/AndroidManifest.xml}. Neither one can see the build:
 * <ul>
 *   <li>a manifest merger that reintroduces the permission (a library
 *       contributing it, an overlay mistake) still passes the grep;</li>
 *   <li>a wrong {@code targetSdk} on the play flavour is checked nowhere;</li>
 *   <li>{@code StoreSettings.freeCatalogOn()} returning true in a Play build is
 *       checked nowhere except as a textual pattern.</li>
 * </ul>
 * This class is compiled once per flavour, so the SAME source asserts the
 * OPPOSITE truth for {@code direct} (where the installer permission and the
 * free catalogue are intentional) and for {@code play}.
 *
 * <p><b>NOT EXECUTED IN THIS BRANCH:</b> the audit sandbox has no JDK and no
 * Maven access, so these tests have never run. Verify on an owner machine or
 * in CI with:
 * <pre>./gradlew :app:testPlayDebugUnitTest :app:testDirectDebugUnitTest</pre>
 *
 * <p>{@code application = Application.class} on purpose: the real
 * {@code ItpvApp.onCreate()} initialises the guard, Supabase and worker
 * threads, which is not what a manifest/flag test should boot.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34, application = Application.class)
public class PlayComplianceAndroidTest {

    /**
     * Written as a literal, not PackageManager.REQUEST_INSTALL_PACKAGES: that
     * constant is newer than minSdk 24 and would be a NewApi lint error, which
     * CI now fails on.
     */
    private static final String INSTALL_PACKAGES =
            "android.permission.REQUEST_INSTALL_PACKAGES";

    /**
     * Play forbids an app that installs APKs. direct keeps the permission,
     * play must not — and "must not" means the merged result.
     */
    @Test
    public void installPackagesPermissionFollowsTheFlavour() throws Exception {
        Context ctx = RuntimeEnvironment.getApplication();
        PackageInfo info = ctx.getPackageManager().getPackageInfo(
                ctx.getPackageName(), PackageManager.GET_PERMISSIONS);
        assertNotNull("package info must expose requested permissions", info);
        boolean hasInstallPermission = false;
        if (info.requestedPermissions != null) {
            for (String p : info.requestedPermissions) {
                if (INSTALL_PACKAGES.equals(p)) hasInstallPermission = true;
            }
        }
        if (BuildConfig.PLAY) {
            assertFalse("PLAY build must not request REQUEST_INSTALL_PACKAGES "
                    + "(self-update is not a Play-compliant path). gate.sh check 9 "
                    + "only greps for the remove tag; this checks the merge.",
                    hasInstallPermission);
        } else {
            assertTrue("direct build is expected to keep REQUEST_INSTALL_PACKAGES "
                    + "for the certificate-verified in-app updater",
                    hasInstallPermission);
        }
    }

    /**
     * Play policy: the app ships no content. The built-in catalogue is the
     * biggest contradiction of the store listing ("player only"), so the flag
     * must be false in a Play build even on a fresh install with no stored
     * preference — {@code Store.sp} is null here, which is exactly the
     * fresh-install state docs/play blocker 1 described.
     */
    @Test
    public void freeCatalogueFollowsTheFlavour() {
        assertTrue("Distribution.PLAY must mirror BuildConfig.PLAY exactly",
                Distribution.PLAY == BuildConfig.PLAY);
        if (BuildConfig.PLAY) {
            assertFalse("play build: freeCatalogOn() must be false on a fresh install",
                    StoreSettings.freeCatalogOn());
        } else {
            assertTrue("direct build: freeCatalogOn() should default ON so a fresh "
                    + "sideload install has legal content",
                    StoreSettings.freeCatalogOn());
        }
    }

    /**
     * The play flavour must not link ML Kit (SDK policy + ~30 MB of native
     * libs), so app/src/play/java/dev/layali/tv/MlKitInit.java is an empty
     * twin. This call only has to resolve and not throw: if a future change
     * makes the bootstrap eager or unguarded, it fails here instead of on a
     * GMS-less TV.
     */
    @Test
    public void mlKitBootstrapIsSafeForThisFlavour() {
        MlKitInit.ensure(RuntimeEnvironment.getApplication());
    }

    /**
     * Play requires targetSdk >= 35 for new apps (docs/play blocker 4, fixed by
     * {@code play { targetSdk 36 }}). Robolectric reports the value baked into
     * the merged manifest, so this catches a flavour-level regression that no
     * other check looks at.
     */
    @Test
    public void playFlavourTargetsTheCurrentApiLevel() {
        Assume.assumeTrue("only the play variant is subject to the Play targetSdk rule",
                BuildConfig.PLAY);
        int target = RuntimeEnvironment.getApplication()
                .getApplicationInfo().targetSdkVersion;
        assertTrue("play targetSdk must be >= 35 (found " + target + ")", target >= 35);
    }
}
