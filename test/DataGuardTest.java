package dev.layali.tv;

import java.io.File;
import java.nio.file.Files;

/**
 * AUDIT P0 data-guard regression gate (source-level invariants, same
 * pattern as TrustTest's audit gate: the guarded classes need Android,
 * so the pure helpers are exercised by measurement in review and the
 * wiring is pinned here so a refactor cannot silently drop a guard).
 * Run from the project root (app/ layout) or the source-tree root.
 */
public class DataGuardTest {
    static int pass, fail;

    static void check(String n, boolean ok) {
        if (ok) pass++;
        else { fail++; System.out.println("FAIL " + n); }
    }

    static String read(String name) throws Exception {
        String[] roots = {
            "app/src/main/java/dev/layali/tv/",
            "src/main/java/dev/layali/tv/",
            "../src/main/java/dev/layali/tv/",
            "/tmp/layali185/src/main/java/dev/layali/tv/"
        };
        for (String r : roots) {
            File f = new File(r + name);
            if (f.isFile()) return new String(Files.readAllBytes(f.toPath()), "UTF-8");
        }
        throw new IllegalStateException("not found: " + name);
    }

    static int count(String hay, String needle) {
        int n = 0, i = 0;
        while ((i = hay.indexOf(needle, i)) >= 0) { n++; i += needle.length(); }
        return n;
    }

    public static void main(String[] a) throws Exception {
        String store = read("Store.java") + read("StoreSources.java");
        String catalog = read("Catalog.java") + read("CatalogSources.java") + read("CatalogPublish.java") + read("CatalogEpg.java") + read("CatalogHealth.java") + read("CatalogAlternatives.java");
        String db = read("CatalogDb.java");
        String xt = read("XtreamCatalog.java");

        // P0-1: unreadable != empty; saves/export refuse overwriting.
        check("p1 unreadable flag", store.contains("sourcesUnreadable"));
        check("p1 refuse helper", store.contains("refuseSourcesOverwrite"));
        check("p1 saveSources guarded",
                store.contains("saveSources refused: stored sources unreadable"));
        check("p1 saveSourcesRemote guarded",
                store.contains("saveSourcesRemote refused"));
        check("p1 export refuses empty-over-stored",
                store.contains("throw new IllegalStateException(\"sources-unreadable\")"));
        check("p1 merge refuses unreadable local",
                store.contains("mergeSources refused: local sources unreadable"));
        check("p1 no legacy fallback on decrypt failure",
                store.contains("do NOT fall back to the older legacy source"));

        // P0-2: deleted/disabled/renamed orphans hidden at publish,
        // free catalogue kept.
        check("p2 enabled labels", catalog.contains("enabledSourceLabels()"));
        check("p2 publish gate", catalog.contains(
                "labelPublishable(c.sourceName, enabledLabels, sourcesUnreadable)"));
        check("p2 free labels kept", catalog.contains("FreeCatalog.RADIO_LABEL")
                && catalog.contains("StoreSettings.freeCatalogOn()"));
        check("p2 alternatives gate", catalog.contains(
                "labelPublishable(\n                            r.sourceName, enabledLabels, unreadable)")
                && catalog.contains("excludedLabel"));
        check("p2 helper in db", db.contains("static boolean labelPublishable"));

        // P0-3: shrink guard <30% of >100 snapshot, in Catalog and DB.
        check("p3 helper", db.contains("existingRows > 100")
                && db.contains("incomingCount * 10L < existingRows * 3L"));
        check("p3 catalog rejects", catalog.contains("\"shrink-kept\""));
        check("p3 db streaming rejects",
                db.contains("shrinkRejected(countBySource(sourceName), list.size())"));

        // P0-4: 304/fingerprint renew only with DB rows.
        check("p4 canRenew rows", catalog.contains("boolean canRenew = dst.exists() && dbRows > 0"));
        check("p4 validators withheld at rows=0",
                catalog.contains("canRenew ? StoreHealth.sourceValidators(key)"));
        check("p4 fingerprint shortcut gated", catalog.contains("if (canRenew && (fp.equals"));
        check("p4 304 reparse", catalog.contains("304 with zero DB rows: re-parsing cache"));

        // P0-5: Xtream atomic validated cache; []/corrupt never locks.
        check("p5 atomic tmp rename", xt.contains(".tmp\" + System.nanoTime()")
                && xt.contains("tmp.renameTo(f)"));
        check("p5 array validated", xt.contains("validNonEmptyJsonArray"));
        check("p5 object validated", xt.contains("validNonEmptyJsonObject"));
        check("p5 empty cache not fresh", xt.contains("head.equals(\"[]\")"));
        check("p5 bin empty never replaces",
                xt.contains("if (rows == null || rows.isEmpty()) return;"));
        check("p5 no direct cache writer left",
                !xt.contains("new FileOutputStream(f), StandardCharsets.UTF_8"));

        // P0-6: validators/fingerprint only after parse+persist.
        check("p6 pending validators", catalog.contains("pendingValidatorsTl"));
        check("p6 commit after persist", catalog.contains("commitPendingValidators(key)"));
        int dl = catalog.indexOf("static int downloadConditional");
        int dlEnd = catalog.indexOf("static long crcOf", dl);
        check("p6 download does not record validators", dl >= 0 && dlEnd > dl
                && !catalog.substring(dl, dlEnd).contains("recordSourceValidators"));
        check("p6 fingerprint committed in one place",
                count(catalog, "recordSourceFingerprint") == 1);

        // P0-7: trim reset after parse, cancel consumed.
        check("p7 trim reset", catalog.contains(
                "if (activeParses.decrementAndGet() <= 0) trimRequested = false;"));
        check("p7 cancel reset", catalog.contains("cancelRequested = false;"));

        // P0-8: listener owner guard.
        check("p8 clearListener owner guard",
                catalog.contains("public static void clearListener(Listener l)")
                        && catalog.contains("if (listener == l) listener = null;"));

        System.out.println("DataGuardTest: " + pass + " passed, " + fail + " failed");
        if (fail > 0) System.exit(1);
    }
}
