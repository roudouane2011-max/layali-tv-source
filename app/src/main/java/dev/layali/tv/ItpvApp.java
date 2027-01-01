package dev.layali.tv;

import android.app.Application;

import dev.layali.tv.guard.Guard;

public class ItpvApp extends Application {
    @Override public void onCreate() {
        super.onCreate();
        Store.init(this);
        Guard.init(this);
        // AUDIT-1: the manifest deletes ML Kit's MlKitInitProvider, so ML Kit
        // must be initialized by hand or plot translation fails silently
        // (PlotTranslator swallows Throwable). No-op in the play flavour.
        MlKitInit.ensure(this);
        TorrentEngine.init(this); // direct flavour only; play stub is a no-op
        ExpiryReminder.ensureScheduled(this);
    }

    @Override public void onTrimMemory(int level) {
        super.onTrimMemory(level);
        // Cancel background catalogue parsing under memory pressure instead
        // of letting it crawl (24-minute parse in the 2026-12-15 report).
        //
        // AUDIT-1/11: the old test was `level >= TRIM_MEMORY_RUNNING_LOW`
        // (10). Since Android 14 the platform no longer delivers the
        // RUNNING_* / MODERATE / COMPLETE hints at all — an app sees only
        // TRIM_MEMORY_UI_HIDDEN (20) and TRIM_MEMORY_BACKGROUND (40) — so
        // that comparison silently changed meaning: it fired on every
        // navigation to the player and threw the catalogue away for
        // nothing. MemoryTrimPolicy (pure, gated) splits the two real tiers.
        int action = MemoryTrimPolicy.actionFor(level);
        if (action == MemoryTrimPolicy.RELEASE_NONE) return;
        Guard.count("app.trimMemory");
        Guard.crumb("trimMemory level=" + level + " action=" + action);
        if (action >= MemoryTrimPolicy.RELEASE_UI_CACHES) {
            // Rebuildable UI-only work: bitmaps and the hero snapshot.
            ImageLoader.trimMemory();
        }
        if (action >= MemoryTrimPolicy.RELEASE_CONTENT_CACHES) {
            // Genuinely reclaimable only once the process is a background
            // candidate: the parsed source lists and the resident catalogue.
            BrowseActivity.clearListCaches();
            Catalog.get().onMemoryTrim();
            XtreamCatalog.clearMemoryCaches();
        }
    }
}
