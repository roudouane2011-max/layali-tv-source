package dev.layali.tv;

import android.app.Application;

import dev.layali.tv.guard.Guard;

public class ItpvApp extends Application {
    @Override public void onCreate() {
        super.onCreate();
        Store.init(this);
        Guard.init(this);
        ExpiryReminder.ensureScheduled(this);
    }

    @Override public void onTrimMemory(int level) {
        super.onTrimMemory(level);
        // Cancel background catalogue parsing under memory pressure instead
        // of letting it crawl (24-minute parse in the 2026-12-15 report).
        Guard.count("app.trimMemory");
        if (level >= TRIM_MEMORY_RUNNING_LOW) {
            Guard.crumb("trimMemory level=" + level);
            Catalog.get().onMemoryTrim(); XtreamCatalog.clearMemoryCaches(); ImageLoader.trimMemory();
        }
    }
}
