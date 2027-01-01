package dev.layali.tv;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.util.Base64;

import dev.layali.tv.guard.Guard;
import dev.layali.tv.guard.Level;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.Date;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletionService;
import java.util.concurrent.ExecutorCompletionService;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

/** In-memory channel catalogue. Playlist is cached on disk and parsed on a background thread. */
public final class CatalogSources extends Catalog {
    CatalogSources() {}

    static public void ensureLoaded(Context ctx) {
        if (state != State.EMPTY) return;
        final Context app = ctx.getApplicationContext();
        appCtx = app;
        List<Source> enabled = enabledSources();
        if (enabled.isEmpty()) return;
        CatalogPublish.publish(State.LOADING, "");
        io.execute(() -> {
            // Thin client first (owner decision 2027-01-01): server
            // carries the index; no local playlist download/parse at
            // all when capabilities say thin. Any failure falls
            // through to the local path below, unchanged.
            java.util.List<Channel> thinResident = ThinClient.bootResident();
            if (thinResident != null) {
                alternatives = Collections.emptyMap();
                CatalogPublish.publishChannels(thinResident, "");
                return;
            }
            // Instant start from the ready on-disk snapshot. Inside the 6h
            // freshness window that is ALL that happens: zero network, zero
            // playlist parse, zero merge, zero DB rewrite (fast-load policy).
            boolean hasSnapshot = false;
            try {
                CatalogDb d = db();
                if (d != null && d.count() > 0) {
                    // Representatives only: one record per unified key, capped. Loading every
                    // raw record (685k on the test device) OOMs a 384MB heap at startup.
                    // Paged representatives with an early partial publish:
                    // home content appears from the first pages while the
                    // rest of the catalogue loads in the background.
                    healthSnapshot = StoreHealth.healthAll();
                    List<Channel> reps = d.loadRepresentatives(residentCap(),
                            partial -> CatalogPublish.publishChannels(partial, "", false));
                    if (!reps.isEmpty()) {
                        hasSnapshot = true;
                        healthSnapshot = StoreHealth.healthAll();
                        alternatives = Collections.emptyMap(); // lazy via CatalogAlternatives.alternativesFor() DB fallback
                        Guard.log(Level.INFO, "catalog", "from db: " + reps.size() + " representatives (~" + TrustPolicy.residentEstMb(reps.size()) + "MB est, cap " + residentCap() + ", scanRows " + d.lastScanRows + ", scanMs " + d.lastScanMs + ", kindIndexed " + d.lastScanKindIndexed + ")");
                        CatalogPublish.publishChannels(reps, "");
                        // v1.109: classify legacy rows in the
                        // background (resumable batches) so the next
                        // cold open can page by kind through the
                        // index. Never blocks first content.
                        io.execute(() -> {
                            int n = d.backfillKind(200);
                            if (n > 0) Guard.log(Level.INFO, "catalog",
                                    "kind backfill classified " + n + " rows");
                        });
                    }
                }
            } catch (Throwable t) {
                Guard.log(Level.WARN, "catalog", "catalog db read failed: " + describe(t));
            }
            long now = System.currentTimeMillis();
            long[] lastOk = new long[enabled.size()];
            for (int i = 0; i < enabled.size(); i++) lastOk[i] = CatalogHealth.lastSuccessMs(enabled.get(i));
            List<Integer> plan = FreshnessPolicy.refreshPlan(lastOk, now, false, hasSnapshot,
                    SettingsPolicy.refreshWindowMs(StoreSettings.settingInt("autorefresh", 0)));
            if (plan.isEmpty()) {
                Guard.log(Level.INFO, "catalog", "freshness window: cold open served from snapshot, zero network/parse/merge");
                if (state != State.READY) CatalogPublish.publish(State.READY, "");
                return;
            }
            List<Source> stale = new ArrayList<>();
            java.util.Set<String> keepLabels = new HashSet<>();
            for (int i = 0; i < enabled.size(); i++) {
                if (plan.contains(i)) stale.add(enabled.get(i));
                else keepLabels.add(sourceLabel(enabled.get(i)));
            }
            loadAllEnabled(stale, false, keepLabels);
        });
    }


    /**
     * Non-forced refresh after a sync merge: only stale sources touch the
     * network (freshness window respected). Sync callbacks used refresh()
     * (manual force) and re-downloaded every 60MB playlist each launch.
     */
    static public void refreshStale(final Context ctx) {
        final Context app = ctx.getApplicationContext();
        appCtx = app;
        if (state == State.EMPTY) { ensureLoaded(app); return; }
        if (refreshRunning) return;
        List<Source> enabled = enabledSources();
        if (enabled.isEmpty()) return;
        io.execute(() -> {
            long now = System.currentTimeMillis();
            long[] lastOk = new long[enabled.size()];
            for (int i = 0; i < enabled.size(); i++) lastOk[i] = CatalogHealth.lastSuccessMs(enabled.get(i));
            boolean hasSnapshot = !all.isEmpty() || CatalogPublish.safeDbCount() > 0;
            List<Integer> plan = FreshnessPolicy.refreshPlan(lastOk, now, false, hasSnapshot,
                    SettingsPolicy.refreshWindowMs(StoreSettings.settingInt("autorefresh", 0)));
            if (plan.isEmpty()) {
                Guard.log(Level.INFO, "catalog", "sync refresh: all sources fresh, zero network");
                return;
            }
            List<Source> stale = new ArrayList<>();
            java.util.Set<String> keep = new HashSet<>();
            for (int i = 0; i < enabled.size(); i++) {
                if (plan.contains(i)) stale.add(enabled.get(i));
                else keep.add(sourceLabel(enabled.get(i)));
            }
            loadAllEnabled(stale, false, keep);
        });
    }


    static public void refresh(final Context ctx, final String url) {
        if (refreshRunning) return; // one refresh at a time, never stacked pools
        final Context app = ctx.getApplicationContext();
        appCtx = app;
        CatalogEpg.invalidateEpg();
        List<Source> enabled = enabledSources();
        if (enabled.isEmpty()) {
            CatalogPublish.publish(State.EMPTY, "");
            return;
        }
        CatalogPublish.publish(State.LOADING, "");
        io.execute(() -> {
            if (ThinClient.active()) {
                java.util.List<Channel> thinResident = ThinClient.bootResident();
                if (thinResident != null) {
                    CatalogPublish.publishChannels(thinResident, "");
                    return;
                }
            }
            loadAllEnabled(enabled, true, Collections.<String>emptySet());
        });
    }


    static List<Source> enabledSources() {
        List<Source> out = new ArrayList<>();
        for (Source s : StoreSources.loadSources()) if (s.enabled) out.add(s);
        if (StoreSettings.freeCatalogOn()) {
            out.add(freeSource(FreeCatalog.TV_LABEL, FreeCatalog.TV_URL));
            out.add(freeSource(FreeCatalog.NATURE_LABEL, FreeCatalog.NATURE_URL));
            out.add(freeSource(FreeCatalog.OUTDOOR_LABEL, FreeCatalog.OUTDOOR_URL));
            out.add(freeSource(FreeCatalog.RADIO_LABEL, FreeCatalog.RADIO_MIRRORS[0]));
        }
        return out;
    }


    static Source freeSource(String name, String url) {
        Source s = new Source();
        s.type = Source.FREE;
        s.name = name;
        s.url = url;
        s.showMovies = false;
        s.showSeries = false;
        return s;
    }


    /**
     * Toggle the built-in free catalogue (point 3). Turning it off deletes
     * its DB rows so representatives stop showing it immediately; turning
     * it on refreshes (freshness/ETag rules still apply to the download).
     */
    static public void setFreeCatalog(Context ctx, boolean on) {
        StoreSettings.setFreeCatalogOn(on);
        final Context app = ctx.getApplicationContext();
        appCtx = app;
        if (on) {
            refresh(app, "");
            return;
        }
        io.execute(() -> {
            try {
                CatalogDb d = db();
                if (d != null) {
                    d.deleteSource(FreeCatalog.TV_LABEL);
                    d.deleteSource(FreeCatalog.NATURE_LABEL);
                    d.deleteSource(FreeCatalog.OUTDOOR_LABEL);
                    d.deleteSource(FreeCatalog.RADIO_LABEL);
                }
            } catch (Throwable t) {
                Guard.log(Level.WARN, "catalog", "free catalogue purge failed: " + describe(t));
            }
            if (enabledSources().isEmpty()) {
                all = Collections.emptyList();
                CatalogPublish.publish(State.EMPTY, "");
            } else {
                reloadRepresentativesAndPublish();
            }
        });
    }


    /** Radio Browser fetch across mirrors; parsed by FreeCatalog (pure). */
    static List<Channel> loadFreeRadio() throws Exception {
        Exception last = null;
        for (String mirror : FreeCatalog.RADIO_MIRRORS) {
            try {
                File tmp = new File(appCtx.getFilesDir(), "radio.tmp");
                download(mirror + FreeCatalog.RADIO_PATH, tmp);
                String json = IoUtil.readString(tmp);
                tmp.delete();
                List<Channel> list = FreeCatalog.parseRadio(json);
                if (!list.isEmpty()) return list;
            } catch (Exception e) {
                last = e;
            }
        }
        throw last != null ? last : new java.io.IOException("radio empty");
    }


    /** Internal source tag used to link channels back to their origin. Never shown as-is. */
    /** Label of the active source (channel.sourceName match), "" when none. */
    static public String activeSourceLabel() {
        Source s = StoreSources.loadSource();
        return s == null ? "" : sourceLabel(s);
    }


    static String sourceLabel(Source s) {
        if (s.name != null && !s.name.trim().isEmpty()) return s.name.trim();
        if (s.type == Source.XTREAM || s.type == Source.STALKER) return s.host == null ? "" : s.host.trim();
        return s.url == null ? "" : s.url.trim();
    }


    /** Brand names stay Latin in both locales. */
    static String typeLabel(int type) {
        switch (type) {
            case Source.XTREAM: return "Xtream";
            case Source.STALKER: return "Stalker";
            case Source.STREMIO: return "Stremio";
            case Source.FREE: return "Free";
            default: return "M3U";
        }
    }


    /** True when a text carries a URL or credential fragment that must never reach the UI. */
    static boolean looksSensitive(String v) {
        if (v == null) return false;
        String l = v.trim().toLowerCase(Locale.ROOT);
        return l.startsWith("http://") || l.startsWith("https://")
                || l.contains("://") || l.contains("username=") || l.contains("password=")
                || l.contains("token=") || l.contains("&user=");
    }


    /** Host[:port] of an endpoint with userinfo, path and query stripped. */
    static String hostOf(String raw) {
        if (raw == null) return "";
        String v = raw.trim();
        if (v.isEmpty()) return "";
        try {
            java.net.URI u = new java.net.URI(v.contains("://") ? v : "http://" + v);
            String h = u.getHost();
            if (h == null || h.isEmpty()) return "";
            int port = u.getPort();
            return port > 0 && port != 80 && port != 443 ? h + ":" + port : h;
        } catch (Throwable t) {
            return "";
        }
    }


    /** Display-safe label for a saved source: never a URL, username, password or token. */
    public static String safeSourceLabel(Source s) {
        if (s == null) return "";
        String name = s.name == null ? "" : s.name.trim();
        if (!name.isEmpty() && !looksSensitive(name)) return name;
        String endpoint = s.type == Source.XTREAM || s.type == Source.STALKER ? s.host : s.url;
        String host = hostOf(endpoint);
        String type = typeLabel(s.type);
        return host.isEmpty() ? type : type + " \u00B7 " + host;
    }


    /** Sanitise a stored channel tag before showing it (hero subtitle, details, logs). */
    public static String displayLabel(String raw) {
        if (raw == null) return "";
        String v = raw.trim();
        if (v.isEmpty() || !looksSensitive(v)) return v;
        String host = hostOf(v);
        return host.isEmpty() ? typeLabel(Source.M3U) : host;
    }


    static File playlistCacheFor(Source s) {
        String h = Integer.toHexString(s.playlistUrl().hashCode());
        return new File(appCtx.getFilesDir(), "pl_" + h + ".m3u");
    }


    /**
     * Lazy incremental load (heaviness fix 2026-12-15): only the given
     * (stale or manually forced) sources touch the network. Each changed
     * source is deduped and persisted alone (CatalogDb.replaceSource);
     * fresh / 304 / dead sources keep their DB rows untouched — the whole
     * raw catalogue is never re-loaded or re-merged in memory. At the end,
     * representatives are re-read once (resident-capped) and published; if
     * nothing changed, the current snapshot simply stays and READY is
     * re-published. Known-dead sources are skipped at cold open inside
     * their backoff window (manual refresh retries everything).
     */
    static void loadAllEnabled(List<Source> sourcesIn, boolean forceDownload, java.util.Set<String> keepLabels) {
        final boolean hasSnapshot = !all.isEmpty()
                || (db() != null && CatalogPublish.safeDbCount() > 0);
        List<Source> sources = new ArrayList<>();
        List<Source> deferredDead = new ArrayList<>();
        // v1.150 single-flight: duplicate entries of the same account
        // (M3U + derived Xtream, or the same panel added twice) download
        // ONCE per refresh; the first entry wins, rows keep its label.
        java.util.Set<String> seenFingerprints = new HashSet<>();
        int dupSkipped = 0;
        for (Source s : sourcesIn) {
            String fp = ResourceGovernor.sourceFingerprint(s.url, s.host, s.user);
            if (!fp.isEmpty() && s.type != Source.FREE
                    && !seenFingerprints.add(fp)) { dupSkipped++; continue; }
            if (!forceDownload && !attemptedThisSession.add(CatalogHealth.sourceKey(s))) {
                continue; // one non-manual attempt per source per session
            }
            if (!forceDownload && hasSnapshot) {
                StoreHealth.SourceStatus ss = null;
                try { ss = StoreHealth.sourceStatus(CatalogHealth.sourceKey(s)); } catch (Throwable ignored) { Guard.ignored("catalog", ignored); }
                if (ss != null && !LazyPolicy.attemptAtColdOpen(ss.state, ss.lastFail,
                        System.currentTimeMillis(), true)) {
                    deferredDead.add(s);
                    continue;
                }
            }
            sources.add(s);
        }
        if (dupSkipped > 0) Guard.log(Level.INFO, "catalog",
                "single-flight: skipped " + dupSkipped + " duplicate-account source(s)");
        if (!deferredDead.isEmpty()) {
            Guard.log(Level.INFO, "catalog", "cold open: skipped " + deferredDead.size()
                    + " known-dead source(s) inside backoff; health probe deferred");
            scheduleHealthProbe(deferredDead);
        }
        if (sources.isEmpty()) {
            if (!all.isEmpty() || hasSnapshot) CatalogPublish.publish(State.READY, "");
            else fail("source");
            return;
        }
        final boolean manual = forceDownload;
        if (manual) attemptedThisSession.clear();
        if (manual) { refreshRunning = true; cancelRequested = false;
            postProgress(0, sources.size(), 0, 0, true, false); }
        // Active source first, then smallest cached catalogue first.
        try {
            Source act = StoreSources.activeSourceOrNull();
            if (act != null && sources.size() > 1) {
                String ak = CatalogHealth.sourceKey(act);
                for (int i = 0; i < sources.size(); i++) {
                    if (ak.equals(CatalogHealth.sourceKey(sources.get(i)))) {
                        if (i > 0) sources.add(0, sources.remove(i));
                        break;
                    }
                }
            }
            if (sources.size() > 2) {
                List<Source> tail = new ArrayList<>(sources.subList(1, sources.size()));
                tail.sort((a, b) -> Long.compare(cacheSizeOf(a), cacheSizeOf(b)));
                for (int i = 1; i < sources.size(); i++) sources.set(i, tail.get(i - 1));
            }
        } catch (Throwable ignored) { Guard.ignored("catalog", ignored); }
        final long now = System.currentTimeMillis();
        final Map<String, int[]> stats = Collections.synchronizedMap(new HashMap<>(sourceStats));
        final java.util.concurrent.atomic.AtomicInteger ok = new java.util.concurrent.atomic.AtomicInteger(0);
        final java.util.concurrent.atomic.AtomicBoolean changed = new java.util.concurrent.atomic.AtomicBoolean(false);
        final int perSourceCap = LazyPolicy.MAX_PER_SOURCE;
        ExecutorService pool = Executors.newFixedThreadPool(RefreshPolicy.poolSize(sources.size()));
        CompletionService<Source> completion = new ExecutorCompletionService<>(pool);
        for (final Source s : sources) {
            completion.submit(() -> {
                if (manual && cancelRequested) return s;
                awaitPlaybackIdle();
                if (manual && cancelRequested) return s;
                String key = CatalogHealth.sourceKey(s);
                String label = sourceLabel(s);
                long expMs = -1;
                boolean netValidated = false;
                Source eff = null;
                if (s.type == Source.XTREAM) eff = s;
                else if (s.type == Source.M3U) eff = s.derivedXtream();
                if (eff != null) {
                    try {
                        XtreamCatalog.UserInfoFull u = XtreamCatalog.userInfoFull(eff,
                                forceDownload ? 5000 : 3500, forceDownload ? 8000 : 5000);
                        expMs = u.expMs;
                        // v1.64: player_api rejection/expiry no longer cuts
                        // the playlist before trying it — panels that block
                        // player_api while get.php works were permanently
                        // "disconnected". Playlist result decides status.
                        if (u.auth == 0 || (expMs > 0 && expMs < now))
                            Guard.log(Level.WARN, "catalog", "player_api auth/expired - trying playlist anyway");
                        if (u.auth == 1) netValidated = true;
                    } catch (Exception e) {
                        if (!forceDownload && hasSnapshot) {
                            // Unreachable at cold open: do not stack a second
                            // long playlist timeout behind the failed probe.
                            // Snapshot rows stay; backoff starts now.
                            StoreHealth.recordSourceStatus(key, TrustPolicy.SRC_DEGRADED, 0, now, expMs, describe(e));
                            Guard.log(Level.WARN, "catalog", "source degraded at open - skipped, snapshot kept");
                            return s;
                        }
                    }
                }
                try {
                    List<Channel> list;
                    if (s.type == Source.FREE && FreeCatalog.RADIO_LABEL.equals(s.name)) {
                        list = loadFreeRadio();
                    } else if (s.type == Source.FREE) {
                        list = loadPlaylistSource(s, forceDownload);
                        if (list == null) {
                            // 304/unchanged: same honest renewal path as M3U.
                            if (Boolean.TRUE.equals(playlistRenewedTl.get())
                                    && CatalogPublish.dbRowsFor(label) > 0) {
                                StoreHealth.recordSourceStatus(key, 1, now, 0, expMs, "");
                                ok.incrementAndGet();
                            } else {
                                StoreHealth.recordSourceStatus(key, TrustPolicy.SRC_DEGRADED, 0, now, expMs, "refresh-failed");
                            }
                            return s;
                        }
                        if (Boolean.TRUE.equals(playlistFromNetworkTl.get())) netValidated = true;
                        list = (FreeCatalog.NATURE_LABEL.equals(s.name)
                                || FreeCatalog.OUTDOOR_LABEL.equals(s.name))
                                ? FreeCatalog.processNature(list)
                                : FreeCatalog.processTv(list);
                    } else if (s.type == Source.STALKER) {
                        list = StalkerClient.fetchChannels(s);
                    } else if (s.type == Source.STREMIO) {
                        list = StremioClient.fetchCatalogChannels(s);
                    } else if (s.type == Source.REMOVED_TYPE_3) {
                        Guard.log(Level.WARN, "catalog", "removed-type source skipped");
                        return s;
                    } else {
                        list = loadPlaylistSource(s, forceDownload);
                        if (list == null) {
                            // 304, or download failed with snapshot rows kept:
                            // zero parse, zero merge, zero DB rewrite.
                            if (Boolean.TRUE.equals(playlistRenewedTl.get())
                                    && CatalogPublish.dbRowsFor(label) > 0) {
                                netValidated = true;
                                StoreHealth.recordSourceStatus(key, 1, now, 0, expMs, "");
                                StoreHealth.setCatalogUpdatedAt(now);
                                Guard.log(Level.INFO, "catalog", "304 not modified: stamp renewed, rows kept");
                            } else {
                                StoreHealth.recordSourceStatus(key, TrustPolicy.SRC_DEGRADED, 0, now, expMs, "refresh-failed");
                                Guard.log(Level.WARN, "catalog", "refresh failed: snapshot rows kept, no re-parse");
                                return s; // failed: not counted as ok (honest partial)
                            }
                            ok.incrementAndGet();
                            return s;
                        }
                        if (Boolean.TRUE.equals(playlistFromNetworkTl.get())) netValidated = true;
                    }
                    if (s.type == Source.STALKER || s.type == Source.STREMIO
                            || s.type == Source.FREE) netValidated = true;
                    if (list.isEmpty()) {
                        // Empty parse/fetch must never wipe snapshot rows nor
                        // claim connected (v1.61: Live collapsed to 1 channel).
                        clearPendingValidators();
                        StoreHealth.recordSourceStatus(key, TrustPolicy.SRC_DEGRADED, 0, now, expMs, "empty-kept");
                        Guard.log(Level.WARN, "catalog", "empty list: snapshot rows kept, not connected");
                        return s;
                    }
                    // AUDIT P0-3: partial/truncated refresh (<30% of a
                    // >100-row snapshot) is rejected; snapshot kept, no
                    // validators/fingerprint committed for it.
                    int existingRows = CatalogPublish.dbRowsFor(label);
                    if (CatalogDb.shrinkRejected(existingRows, list.size())) {
                        clearPendingValidators();
                        StoreHealth.recordSourceStatus(key, TrustPolicy.SRC_DEGRADED, 0, now, expMs, "shrink-kept");
                        Guard.log(Level.WARN, "catalog", "shrink guard: new=" + list.size()
                                + " existing=" + existingRows + " snapshot kept");
                        return s;
                    }
                    int movies = 0, series = 0;
                    for (Channel c : list) {
                        if (BrowseActivity.inMode("movies", c)) movies++;
                        else if (BrowseActivity.inMode("series", c)) series++;
                    }
                    int liveCount = Math.max(0, list.size() - movies - series);
                    stats.put(key, new int[]{liveCount, movies, series});
                    // Persist this source alone, streaming dedupe, no copies:
                    // tagged/byKey/rows copies OOMed the 192MB TV heap.
                    int persisted = persistSourceRows(label, list, perSourceCap);
                    list = null;
                    if (persisted <= 0) {
                        clearPendingValidators();
                        StoreHealth.recordSourceStatus(key, TrustPolicy.SRC_DEGRADED, 0, now, expMs, "persist-failed");
                        Guard.log(Level.WARN, "catalog", "persist failed: source not counted connected");
                        return s;
                    }
                    // AUDIT P0-6: only now (parse + persist succeeded)
                    // may validators/fingerprint be saved.
                    commitPendingValidators(key);
                    changed.set(true);
                    if (netValidated) {
                        ok.incrementAndGet();
                        StoreHealth.recordSourceStatus(key, 1, now, 0, expMs, "");
                    } else {
                        // Cached playlist served after network failure:
                        // rows are usable, source is degraded, freshness
                        // stamp must not advance (source truth).
                        StoreHealth.recordSourceStatus(key,
                                TrustPolicy.SRC_DEGRADED, 0, now, expMs,
                                "refresh-failed");
                        Guard.log(Level.WARN, "catalog",
                                "cached playlist served: source degraded");
                    }
                } catch (Throwable t) {
                    clearPendingValidators();
                    StoreHealth.recordSourceStatus(key, 2, 0, now, expMs, describe(t));
                    Guard.log(Level.WARN, "catalog", "source type=" + s.type + " failed: " + describe(t));
                }
                return s;
            });
        }
        int doneCount = 0;
        try {
            for (int i = 0; i < sources.size(); i++) {
                Future<Source> f = completion.take();
                f.get();
                doneCount++;
                if (manual) postProgress(doneCount, sources.size(), ok.get(),
                        Math.max(0, doneCount - ok.get()), true, cancelRequested);
                // Progressive publish, throttled (council P0): Live fills
                // during refresh (v1.61) but a full DB re-read + publish
                // scan after EVERY source (26x) was the Live-slow root.
                // First change publishes immediately, then at most every
                // 8s; the final publish below is unconditional.
                if (manual && changed.get() && doneCount < sources.size()) {
                    long nowMs = System.currentTimeMillis();
                    if (nowMs - lastProgressivePublishMs >= 8000L) {
                        lastProgressivePublishMs = nowMs;
                        reloadRepresentativesAndPublish(false);
                    }
                }
            }
        } catch (Exception ignored) {
        } finally {
            pool.shutdownNow();
        }
        final boolean cancelled = manual && cancelRequested;
        if (manual) {
            refreshRunning = false;
            postProgress(doneCount, sources.size(), ok.get(),
                    Math.max(0, doneCount - ok.get()), false, cancelled);
            // AUDIT P0-7: cancel is consumed by this cycle; a stale flag
            // must not abort the next (possibly automatic) download.
            cancelRequested = false;
        }
        sourceStats = stats;
        if (ok.get() == 0 && !hasSnapshot) {
            fail("source");
            return;
        }
        if (manual && RefreshPolicy.stampUpdated(ok.get()))
            StoreHealth.setCatalogUpdatedAt(System.currentTimeMillis());
        if (!changed.get()) {
            Guard.log(Level.INFO, "catalog", "refresh cycle: no content change, snapshot kept as-is");
            CatalogPublish.publish(State.READY, "");
            return;
        }
        StoreHealth.setCatalogUpdatedAt(System.currentTimeMillis());
        reloadRepresentativesAndPublish();
    }


    /** Re-read resident-capped representatives once and publish. */
    static void reloadRepresentativesAndPublish() {
        reloadRepresentativesAndPublish(true);
    }


    static void reloadRepresentativesAndPublish(boolean complete) {
        try {
            CatalogDb d = db();
            if (d != null) {
                List<Channel> reps = d.loadRepresentatives(residentCap());
                if (!reps.isEmpty()) {
                    healthSnapshot = StoreHealth.healthAll();
                    alternatives = Collections.emptyMap();
                    Guard.log(Level.INFO, "catalog", "representatives resident: " + reps.size());
                    CatalogPublish.publishChannels(reps, "", complete);
                    return;
                }
            }
        } catch (Throwable t) {
            Guard.log(Level.WARN, "catalog", "representative reload failed: " + describe(t));
        }
        if (!all.isEmpty()) CatalogPublish.publish(State.READY, "");
        else fail("source");
    }


    /**
     * Dedupe one source's records (representative + up to 3 alternatives per
     * unified key, health-ranked) and persist only that source's rows.
     * Cross-source unification happens in the representatives query, so no
     * global in-memory merge is ever built.
     */
    static int persistSourceRows(String label, List<Channel> list, int cap) {
        try {
            CatalogDb d = db();
            if (d == null) return -1;
            int rows = d.replaceSourceStreaming(label, list, cap);
            Guard.log(Level.INFO, "catalog", "source persisted incrementally: " + rows + " rows");
            return rows;
        } catch (Throwable t) {
            Guard.log(Level.WARN, "catalog", "source persist failed: " + describe(t));
            return -1;
        }
    }


    /**
     * Delayed background health probe for backoff-skipped dead sources:
     * sequential, short timeouts, user-info only — no playlist download,
     * no parse, no merge. A revived source is marked connected so the next
     * open refreshes it; a still-dead one renews its backoff stamp.
     */
    static void scheduleHealthProbe(final List<Source> dead) {
        if (healthProbeScheduled || dead.isEmpty()) return;
        healthProbeScheduled = true;
        main.postDelayed(() -> io.execute(() -> {
            try {
                for (Source s : dead) {
                    if (playbackActive) break;
                    Source eff = s.type == Source.XTREAM ? s
                            : s.type == Source.M3U ? s.derivedXtream() : null;
                    if (eff == null) continue;
                    String key = CatalogHealth.sourceKey(s);
                    long now = System.currentTimeMillis();
                    try {
                        XtreamCatalog.UserInfoFull u = XtreamCatalog.userInfoFull(eff, 3000, 4000);
                        if (u.auth == 1 && (u.expMs <= 0 || u.expMs >= now)) {
                            StoreHealth.recordSourceStatus(key, 1, 0, 0, u.expMs, "");
                            Guard.log(Level.INFO, "catalog", "health probe: source revived, refresh next open");
                        } else if (u.expMs > 0 && u.expMs < now) {
                            StoreHealth.recordSourceStatus(key, 3, 0, now, u.expMs, "expired");
                        } else {
                            StoreHealth.recordSourceStatus(key,
                                    TrustPolicy.SRC_DEGRADED, 0, 0, u.expMs, "auth");
                        }
                    } catch (Throwable t) {
                        StoreHealth.recordSourceStatus(key, TrustPolicy.SRC_DEGRADED, 0, 0, 0, describe(t));
                    }
                }
            } finally {
                healthProbeScheduled = false;
            }
        }), 90_000L);
    }


    static long cacheSizeOf(Source s) {
        try {
            File f = playlistCacheFor(s);
            return f != null && f.exists() ? f.length() : 0L;
        } catch (Throwable ignored) {
            return 0L;
        }
    }


    static void clearPendingValidators() {
        pendingValidatorsTl.remove();
        pendingFingerprintTl.remove();
    }


    /** fingerprint recorded only after successful parse+persist (AUDIT P0-6). */
    static void commitPendingValidators(String key) {
        String[] v = pendingValidatorsTl.get();
        if (v != null) {
            try { StoreHealth.recordSourceValidators(key, v[0], v[1]); }
            catch (Throwable ignored) { Guard.ignored("catalog", ignored); }
        }
        String fp = pendingFingerprintTl.get();
        if (fp != null) {
            try { StoreHealth.recordSourceFingerprint(key, fp); }
            catch (Throwable ignored) { Guard.ignored("catalog", ignored); }
        }
        clearPendingValidators();
    }


    /**
     * Returns the parsed playlist, or null when a conditional refresh answers
     * 304 Not Modified (caller keeps snapshot rows, renews the stamp).
     * Called only for stale/manual sources — fresh sources never reach here.
     *
     * AUDIT P0-4: a 304 / fingerprint match may renew ONLY when this source
     * actually has DB rows. With rows=0 the validators are not even sent,
     * the unchanged shortcut is disabled, and the playlist is downloaded
     * and parsed (or the on-disk cache re-parsed) instead of renewed.
     * AUDIT P0-6: validators/fingerprint stay pending until the caller
     * has parsed AND persisted (commitPendingValidators).
     */
    static List<Channel> loadPlaylistSource(Source s, boolean forceDownload) throws Exception {
        playlistFromNetworkTl.set(Boolean.FALSE);
        playlistRenewedTl.set(Boolean.FALSE);
        clearPendingValidators();
        File dst = playlistCacheFor(s);
        if (!dst.exists()) {
            File legacy = cacheFile(appCtx);
            if (legacy.exists()) {
                try { legacy.renameTo(dst); } catch (Exception ignored) { Guard.ignored("catalog", ignored); }
            }
        }
        String key = CatalogHealth.sourceKey(s);
        String label = sourceLabel(s);
        int dbRows = CatalogPublish.dbRowsFor(label);
        boolean canRenew = dst.exists() && dbRows > 0;
        String[] validators = canRenew ? StoreHealth.sourceValidators(key) : new String[]{"", ""};
        // Per-source tmp: parallel sources shared one playlist.tmp and
        // corrupted each other's downloads (re-parse/re-persist cycles).
        File tmp = new File(appCtx.getFilesDir(),
                "playlist_" + Integer.toHexString(key.hashCode()) + ".tmp");
        try {
            long t0 = System.nanoTime();
            int code = downloadConditional(s.playlistUrl(), tmp,
                    validators[0], validators[1], forceDownload);
            if (FreshnessPolicy.conditionalResult(code) == FreshnessPolicy.Conditional.RENEW_ONLY) {
                tmp.delete();
                clearPendingValidators();
                if (canRenew) {
                    playlistRenewedTl.set(Boolean.TRUE);
                    return null;
                }
                // 304 with no DB rows (validators were not sent, so this
                // is a misbehaving panel): force a reparse of the cache
                // instead of renewing an empty catalogue.
                if (dst.exists()) {
                    Guard.log(Level.WARN, "catalog", "304 with zero DB rows: re-parsing cache");
                    return readPlaylist(dst);
                }
                throw new IOException("304-no-rows");
            }
            long tmpCrc = crcOf(tmp);
            String fp = tmp.length() + ":" + tmpCrc;
            if (canRenew && (fp.equals(StoreHealth.sourceFingerprint(key))
                    || RefreshPolicy.unchanged(dst.length(), crcOf(dst),
                    tmp.length(), tmpCrc))) {
                // Panel sent byte-identical playlist (no ETag support):
                // zero parse, zero merge, zero DB rewrite.
                tmp.delete();
                clearPendingValidators();
                playlistRenewedTl.set(Boolean.TRUE);
                Guard.log(Level.INFO, "catalog", "playlist unchanged by CRC: parse skipped");
                return null;
            }
            playlistFromNetworkTl.set(Boolean.TRUE);
            Guard.log(Level.INFO, "catalog", "downloaded " + (tmp.length() / 1024) + " KB in "
                    + ((System.nanoTime() - t0) / 1_000_000L) + " ms");
            // Parse the download BEFORE replacing the good cache, so a
            // parse failure never destroys the last usable playlist.
            java.util.List<Channel> parsed = readPlaylist(tmp);
            // Empty/shrunk parse is rejected BEFORE it may replace dst:
            // the caller's snapshot guard kept the DB rows, but dst had
            // already been overwritten with the broken playlist, so the
            // next cache re-parse served the shrink. The parsed list is
            // still returned so the caller records empty/shrink-kept.
            if (parsed.isEmpty() || CatalogDb.shrinkRejected(dbRows, parsed.size())) {
                tmp.delete();
                clearPendingValidators();
                Guard.log(Level.WARN, "catalog", "playlist replace rejected: new="
                        + parsed.size() + " existing=" + dbRows + " cache kept");
                return parsed;
            }
            if (!renameOver(tmp, dst)) {
                tmp.delete();
                Guard.log(Level.WARN, "catalog", "playlist cache replace failed; parsed list kept");
            }
            // Pending only: committed by the caller after persist.
            pendingFingerprintTl.set(fp);
            return parsed;
        } catch (Throwable t) {
            tmp.delete();
            clearPendingValidators();
            // Network/parse failure: when this source already has snapshot
            // rows in the DB, keep them and skip the cached-playlist
            // re-parse entirely (that parse was a major cold-open cost).
            // Parse the cache only when the DB has nothing for this source.
            if (dst.exists()) {
                if (CatalogPublish.dbRowsFor(label) > 0) {
                    Guard.log(Level.WARN, "catalog", "refresh failed, snapshot rows kept: " + describe(t));
                    return null;
                }
                Guard.log(Level.WARN, "catalog", "refresh failed, serving cached playlist: " + describe(t));
                return readPlaylist(dst);
            }
            throw t instanceof Exception ? (Exception) t : new IOException(t);
        }
    }


    /** Conditional GET: sends stored ETag/Last-Modified, stashes new
     *  validators as pending on a complete 200 (AUDIT P0-6: recorded only
     *  after parse+persist), returns the final HTTP code (304 = unchanged). */
    static int downloadConditional(String url, File dst, String etag, String lastMod,
                                    boolean manual) throws IOException {
        return downloadConditional(url, dst, etag, lastMod, manual, 0L);
    }

    /** deadlineMs > 0 caps total transfer time (bulk EPG keeps its
     *  45 s trickle guard instead of the playlist 90 s window). */
    static int downloadConditional(String url, File dst, String etag, String lastMod,
                                    boolean manual, long deadlineMs) throws IOException {
        long deadline = System.currentTimeMillis()
                + (deadlineMs > 0 ? deadlineMs : manual ? 180_000L : 90_000L);
        String cur = url;
        for (int hop = 0; hop < 6; hop++) {
            HttpURLConnection c = (HttpURLConnection) new URL(cur).openConnection();
            c.setInstanceFollowRedirects(false);
            // Cold-open refresh uses short timeouts so a dead panel cannot
            // stack tens of seconds behind the snapshot; manual refresh
            // (user waiting on purpose) keeps the generous limits.
            c.setConnectTimeout(manual ? 12000 : 6000);
            c.setReadTimeout(manual ? 20000 : 10000);
            c.setRequestProperty("User-Agent", "ITPV/1.0 (Android)");
            if (etag != null && !etag.isEmpty()) c.setRequestProperty("If-None-Match", etag);
            if (lastMod != null && !lastMod.isEmpty()) c.setRequestProperty("If-Modified-Since", lastMod);
            try {
                int code = c.getResponseCode();
                if (code >= 300 && code < 400 && code != 304) {
                    String loc = c.getHeaderField("Location");
                    if (loc == null) throw new IOException("redirect");
                    cur = new URL(new URL(cur), loc).toString();
                    continue;
                }
                if (code == 304) return 304;
                if (code != 200) throw new IOException("HTTP " + code);
                String newEtag = c.getHeaderField("ETag");
                String newLastMod = c.getHeaderField("Last-Modified");
                try (InputStream in = c.getInputStream(); FileOutputStream out = new FileOutputStream(dst)) {
                    byte[] buf = new byte[32768];
                    long total = 0;
                    int n;
                    while ((n = in.read(buf)) != -1) {
                        if (cancelRequested) throw new IOException("cancelled");
                        if (System.currentTimeMillis() > deadline)
                            throw new IOException("timeout");
                        out.write(buf, 0, n);
                        total += n;
                        if (total > MAX_BYTES) throw new IOException("size");
                    }
                }
                // Body fully received: validators become pending, not saved.
                pendingValidatorsTl.set(new String[]{
                        newEtag == null ? "" : newEtag,
                        newLastMod == null ? "" : newLastMod});
                return 200;
            } finally {
                c.disconnect();
            }
        }
        throw new IOException("redirects");
    }


    static long crcOf(File f) {
        java.util.zip.CRC32 crc = new java.util.zip.CRC32();
        try (InputStream in = new FileInputStream(f)) {
            byte[] buf = new byte[65536]; int n;
            while ((n = in.read(buf)) != -1) crc.update(buf, 0, n);
        } catch (Throwable t) { return -1; }
        return crc.getValue();
    }


    /** Rename tmp over dst (atomic where the FS allows — the old
     *  delete-then-rename left a window with NO cache file at all);
     *  delete-then-rename only as fallback when rename-over is refused. */
    static boolean renameOver(File tmp, File dst) {
        if (tmp.renameTo(dst)) return true;
        if (dst.exists() && !dst.delete()) return false;
        return tmp.renameTo(dst);
    }


    static List<Channel> readPlaylist(File f) throws Exception {
        activeParses.incrementAndGet();
        try (BufferedReader r = new BufferedReader(
                new InputStreamReader(new FileInputStream(f), StandardCharsets.UTF_8), 65536)) {
            long t0 = System.nanoTime();
            List<Channel> list = M3uParser.parse(r, LazyPolicy.MAX_PER_SOURCE,
                    System.currentTimeMillis() + PARSE_CAP_MS, () -> trimRequested);
            Guard.log(Level.INFO, "catalog", "parsed " + list.size() + " channels in "
                    + ((System.nanoTime() - t0) / 1_000_000L) + " ms");
            return list;
        } finally {
            // AUDIT P0-7: trim is consumed by the parse(s) it cancelled;
            // reset once the last running parse completes so the next
            // refresh is not born cancelled.
            if (activeParses.decrementAndGet() <= 0) trimRequested = false;
        }
    }


    static void fail(String msg) {
        Guard.log(Level.ERROR, "catalog", "load failed: " + msg);
        if (!all.isEmpty()) CatalogPublish.publish(State.READY, msg);   // keep showing the old list
        else CatalogPublish.publish(State.ERROR, msg);
    }


    static String describe(Throwable t) {
        if (t instanceof OutOfMemoryError) return "memory";
        if (t instanceof java.net.UnknownHostException) return "host";
        if (t instanceof java.net.SocketTimeoutException) return "timeout";
        String m = t.getMessage();
        if (m != null && m.startsWith("HTTP ")) return m;
        return t.getClass().getSimpleName();   // never include the URL (may hold credentials)
    }


    static void download(String url, File dst) throws IOException {
        download(url, dst, 0L);
    }


    /** deadlineMs > 0 caps total transfer time (bulk EPG: a trickling panel
     *  must not keep the guide on "Loading guide data…" for minutes). */
    static void download(String url, File dst, long deadlineMs) throws IOException {
        long started = System.currentTimeMillis();
        String cur = url;
        for (int hop = 0; hop < 6; hop++) {
            HttpURLConnection c = (HttpURLConnection) new URL(cur).openConnection();
            c.setInstanceFollowRedirects(false);
            c.setConnectTimeout(12000);
            c.setReadTimeout(20000);
            c.setRequestProperty("User-Agent", "ITPV/1.0 (Android)");
            try {
                int code = c.getResponseCode();
                if (code >= 300 && code < 400) {
                    String loc = c.getHeaderField("Location");
                    if (loc == null) throw new IOException("redirect");
                    cur = new URL(new URL(cur), loc).toString();
                    continue;
                }
                if (code != 200) throw new IOException("HTTP " + code);
                try (InputStream in = c.getInputStream(); FileOutputStream out = new FileOutputStream(dst)) {
                    byte[] buf = new byte[32768];
                    long total = 0;
                    int n;
                    while ((n = in.read(buf)) != -1) {
                        out.write(buf, 0, n);
                        total += n;
                        if (total > MAX_BYTES) throw new IOException("size");
                        if (deadlineMs > 0 && System.currentTimeMillis() - started > deadlineMs) {
                            throw new IOException("epg-deadline");
                        }
                    }
                }
                return;
            } finally {
                c.disconnect();
            }
        }
        throw new IOException("redirects");
    }


    static int residentCap() {
        long ramMb = 0;
        boolean low = false;
        try {
            android.app.ActivityManager am = (android.app.ActivityManager)
                    appCtx.getSystemService(Context.ACTIVITY_SERVICE);
            android.app.ActivityManager.MemoryInfo mi =
                    new android.app.ActivityManager.MemoryInfo();
            if (am != null) { am.getMemoryInfo(mi); ramMb = mi.totalMem / (1024 * 1024); }
            low = appCtx != null && UiAdaptive.isLowEnd(appCtx);
        } catch (Throwable ignored) { Guard.ignored("catalog", ignored); }
        return TrustPolicy.residentBudget(low, ramMb,
                StoreSettings.settingInt("residentrollback", 0) == 1);
    }
}
