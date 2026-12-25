package dev.layali.tv;

import java.util.Locale;

/**
 * Pure performance policy for the v1.109 catalogue/sync phase
 * (owner order 2026-12-21: local SQLite catalogue + paged reading +
 * calmer sync). Every decision here is JVM-tested in PerfTest; the
 * Android glue (BrowseActivity, LiveActivity, CatalogDb, SbSync)
 * only applies it. No credentials, hosts or content names are ever
 * inputs to a decision that leaves the device.
 */
public final class PerfPolicy {
    private PerfPolicy() {}

    // ---- paged reading (windowed adapter) ----

    /** First page painted instantly from cache (existing behaviour). */
    public static final int PAGE_SIZE = 72;
    /** Rows added each time the viewer nears the window edge. */
    public static final int PAGE_GROW = 216;
    /** Grow when this many rows remain below the last visible row. */
    public static final int PAGE_PREFETCH = 48;

    /** Initial adapter window for a result set of {@code total} rows. */
    public static int initialWindow(int total) {
        if (total <= 0) return 0;
        return Math.min(PAGE_SIZE, total);
    }

    /** Window after one grow step; never exceeds the result set. */
    public static int nextWindow(int window, int total) {
        if (total <= 0) return 0;
        if (window >= total) return total;
        return Math.min(total, Math.max(window, 0) + PAGE_GROW);
    }

    /** True when scrolling/focus reached the prefetch zone and more
     *  rows exist beyond the current window. */
    public static boolean shouldGrow(int lastVisiblePos, int window,
                                     int total) {
        if (window >= total) return false;
        return lastVisiblePos >= window - PAGE_PREFETCH;
    }

    /** Window that also covers {@code pos} (focus restore / jump):
     *  grows in whole pages so the adapter never rebinds per row. */
    public static int windowCovering(int window, int total, int pos) {
        if (total <= 0) return 0;
        int w = Math.max(window, initialWindow(total));
        while (w <= pos && w < total) w = nextWindow(w, total);
        return Math.min(w, total);
    }

    // ---- repeated full-content rebuild guard ----

    /**
     * Change key for one browse filter pass. Two passes with the same
     * key over the same source list identity produce byte-identical
     * output, so the second pass (measured in perf_2.txt: the same
     * 37,991 movies rebuilt at pressAge 5s, 19s, 22s, 24s... inside
     * one session) must be skipped, not rescanned/rededuped/copied.
     * Any real change (query, group, sort, adult/hide-bad switches,
     * disconnected labels, catalogue generation, source identity or
     * size, favourites stamp) changes the key and re-runs the pass.
     */
    public static String filterKey(String mode, String query, String group,
                                   int sort, boolean hideBad, boolean adultOn,
                                   int disconnectedHash, long catalogueGen,
                                   int sourceIdentity, int sourceSize,
                                   long favouritesStamp) {
        return mode + '|' + (query == null ? "" : query)
                + '|' + (group == null ? "" : group)
                + '|' + sort + '|' + (hideBad ? 1 : 0)
                + '|' + (adultOn ? 1 : 0) + '|' + disconnectedHash
                + '|' + catalogueGen + '|' + sourceIdentity
                + '|' + sourceSize + '|' + favouritesStamp;
    }

    public static boolean sameFilter(String previousKey, String nextKey,
                                     boolean fullShown) {
        return fullShown && previousKey != null
                && previousKey.equals(nextKey);
    }

    // ---- title dedupe key (moved out of BrowseActivity, same rules) ----

    /** Same film in several qualities = one poster. Key: title
     *  stripped of quality tokens and punctuation, lower-cased.
     *  Hand-rolled token scan, no regex: this runs per title over
     *  38k movies and regex replaceAll per title was a measured
     *  heaviness contributor (2026-12-24). Equivalence with the old
     *  regex form is pinned in PerfTest. */
    public static String titleKey(String name) {
        if (name == null || name.isEmpty()) return "";
        String lower = name.toLowerCase(Locale.ROOT);
        StringBuilder out = new StringBuilder(lower.length());
        StringBuilder tok = new StringBuilder();
        for (int i = 0; i <= lower.length(); i++) {
            char ch = i < lower.length() ? lower.charAt(i) : ' ';
            if (Character.isLetterOrDigit(ch)) {
                tok.append(ch);
            } else if (tok.length() > 0) {
                String t = tok.toString();
                if (!isQualityToken(t)) {
                    if (out.length() > 0) out.append(' ');
                    out.append(t);
                }
                tok.setLength(0);
            }
        }
        return out.toString();
    }

    private static boolean isQualityToken(String t) {
        switch (t) {
            case "4k": case "uhd": case "fhd": case "hd": case "sd":
            case "1080": case "1080p": case "720": case "720p":
            case "480": case "480p": case "2160": case "2160p":
                return true;
            default:
                return false;
        }
    }

    // ---- sync calming (documented minimum intervals) ----

    /** Debounce after a real local change before a scheduled round. */
    public static final long SYNC_DEBOUNCE_MS = 4_000L;
    /** Minimum gap between two scheduled (change-driven) rounds.
     *  A change landing inside the gap is never dropped: it stays
     *  pending (lastChange > lastPush) and fires at the gap edge. */
    public static final long SYNC_MIN_GAP_MS = 60_000L;
    /** Minimum gap between automatic pull rounds with no local
     *  change (Home resume / catalogue READY). Manual sync and
     *  change-driven rounds are exempt. */
    public static final long AUTO_SYNC_MIN_GAP_MS = 5L * 60_000L;

    /**
     * Delay before the scheduled round may fire, or -1 when there is
     * nothing unpushed. Honours both the debounce (quiet period after
     * the last edit) and the minimum gap since the last round start,
     * whichever ends later — so history progress during playback can
     * no longer drive a round every few seconds, and no change is
     * lost because the pending flag is only cleared by a real push.
     */
    public static long scheduledSyncDelayMs(long lastChangeMs,
                                            long lastPushMs,
                                            long lastRoundStartMs,
                                            long nowMs) {
        if (lastChangeMs <= lastPushMs) return -1L;
        long fireAt = Math.max(lastChangeMs + SYNC_DEBOUNCE_MS,
                lastRoundStartMs + SYNC_MIN_GAP_MS);
        return Math.max(0L, fireAt - nowMs);
    }

    /** Automatic (no local change) pull allowed? Only when the last
     *  successful round is older than the documented minimum gap,
     *  or a local change is waiting (then it is change-driven). */
    public static boolean autoSyncAllowed(long lastSyncOkMs,
                                          boolean hasLocalChange,
                                          long nowMs) {
        if (hasLocalChange) return true;
        if (lastSyncOkMs <= 0) return true;
        return nowMs - lastSyncOkMs >= AUTO_SYNC_MIN_GAP_MS;
    }

    // ---- source health classification for diagnostics ----

    public static final int HEALTHY = 0, DEGRADED = 1, DEAD = 2,
            UNKNOWN = 3;

    /**
     * One honest class per source for the diagnostics line:
     * healthy / degraded / dead / unknown. Measured playback verdict
     * wins over catalogue state; catalogue presence alone never
     * promotes unknown to healthy; a disconnected catalogue with
     * mostly-successful playback is degraded, not dead.
     *
     * @param sourceState StoreHealth.SourceStatus state (0 unknown,
     *                    1 connected, 2 disconnected, 3 expired,
     *                    4 degraded)
     * @param verdict     HealthPolicy verdict from measured playback
     */
    public static int classifySource(int sourceState,
                                     HealthPolicy.Verdict verdict) {
        if (verdict == HealthPolicy.Verdict.DEAD) return DEAD;
        if (verdict == HealthPolicy.Verdict.SLOW) return DEGRADED;
        if (verdict == HealthPolicy.Verdict.WORKS) {
            return (sourceState == 2 || sourceState == 3)
                    ? DEGRADED : HEALTHY;
        }
        // Unmeasured playback: fall back to catalogue state only.
        switch (sourceState) {
            case 1: return HEALTHY;
            case 4: return DEGRADED;
            case 2:
            case 3: return DEAD;
            default: return UNKNOWN;
        }
    }

    // ---- catalogue DB migration plan (additive only) ----

    public static final int MIGRATE_ADD_KIND = 1;
    public static final int MIGRATE_ADD_META = 2;
    public static final int MIGRATE_ADD_KIND_INDEX = 4;

    /**
     * Additive migration steps for the catalogue DB. The old
     * onUpgrade dropped the channels table (272k rows on the owner's
     * TV); the v1.109 migration only ADDS a kind column, a per-source
     * meta table and an index. Nothing is dropped or rewritten, so
     * sources/favourites/history/settings (kept outside this DB) and
     * every catalogue row survive, and rolling back to the previous
     * build simply ignores the new column/table.
     */
    public static int migrationPlan(boolean hasKindColumn,
                                    boolean hasMetaTable,
                                    boolean hasKindIndex) {
        int plan = 0;
        if (!hasKindColumn) plan |= MIGRATE_ADD_KIND;
        if (!hasMetaTable) plan |= MIGRATE_ADD_META;
        if (!hasKindIndex) plan |= MIGRATE_ADD_KIND_INDEX;
        return plan;
    }

    // ---- browse scroll snap (field defect 2026-12-21) ----

    /**
     * Where the Movies/Series full-hero ScrollView may rest.
     * The old snap sent any mid-scroll back to the Hero (0) even
     * while focus sat in chips/sort/grid below the fold: DOWN
     * presses moved focus invisibly, LEFT/RIGHT switched the hero
     * title, and the poster lists never appeared (reproduced on
     * the owner's TV, v1.108). Focused content must never be
     * snapped out of view: with focus in content the only rest
     * position is the content top; with focus on the top bar the
     * Hero rest position is correct. Returns -1 = leave as is.
     */
    public static int snapTarget(int scrollY, int contentTop,
                                 int slackPx, boolean focusInContent) {
        if (focusInContent) {
            return scrollY < contentTop - slackPx ? contentTop : -1;
        }
        if (scrollY > slackPx && scrollY < contentTop - slackPx) {
            return scrollY < contentTop / 2 ? 0 : contentTop;
        }
        return -1;
    }

    // ---- watch-progress protection (field defect 2026-12-21) ----

    /** A history entry carries real resumable progress. */
    public static boolean hasProgress(long positionMs, long durationMs) {
        return positionMs > 1000L && durationMs > positionMs;
    }

    /**
     * May an incoming history write replace the stored entry?
     * A zero/invalid write (stream stopped, error, ended, not yet
     * seekable, position reset to 0 on return) must NEVER erase a
     * stored resumable progress — that is how Continue Watching
     * vanished after the owner stopped a film and came back.
     * A genuine newer progress write always replaces.
     */
    public static boolean historyWriteAllowed(long storedPos,
                                              long storedDur,
                                              long incomingPos,
                                              long incomingDur) {
        if (hasProgress(storedPos, storedDur)
                && !hasProgress(incomingPos, incomingDur)) return false;
        return true;
    }

    /** Kind backfill is complete only when no row is unclassified;
     *  until then readers must use the legacy full scan, never a
     *  kind-filtered query that would hide unclassified rows. */
    public static boolean kindIndexUsable(long unclassifiedRows) {
        return unclassifiedRows == 0;
    }
}
