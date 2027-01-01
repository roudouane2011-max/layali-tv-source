package dev.layali.tv;

import android.app.Activity;
import android.content.Intent;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;

import dev.layali.tv.guard.Guard;
import dev.layali.tv.guard.Level;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;

/**
 * Supabase account glue — the sellable sign-in (Google via Supabase,
 * publishable key only, TV pairing by code, sources sync as a
 * client-encrypted blob, guest merge without loss). Offline-first:
 * local data is always the working copy; sync runs in the background
 * and never blocks the UI. Signing out removes the session only —
 * local sources/profiles stay (guest again). This is the sole
 * account/sync path (owner order 2026-12-15).
 */
public final class SbSync {
    public interface Callback { void onDone(boolean ok, String message); }

    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static volatile SbSession cached;
    private static volatile boolean loaded = false;
    // Dedicated locks: SYNC_LOCK is held for a whole network round and
    // must never be the monitor the UI thread touches via signedIn()
    // (that was the 2.5-4.7s session-start freeze). SESSION_LOCK only
    // guards the cached-session fields, held for microseconds.
    private static final Object SYNC_LOCK = new Object();
    private static final Object SESSION_LOCK = new Object();
    /** Single-flight token refresh: concurrent callers must not each
     *  spend the same rotating refresh token (reuse can revoke the
     *  whole session family server-side). */
    private static final Object REFRESH_LOCK = new Object();
    /** Account generation: bumped whenever the signed-in account
     *  identity changes (sign-in, sign-out, account switch). Async
     *  work captures it and aborts instead of applying/pushing one
     *  account's data under another account's session. */
    private static volatile long accountGen = 0;
    private static volatile long lastChangeMs = 0;
    private static volatile long lastPushMs = 0;
    /** Start of the last scheduled round (v1.109 minimum-gap gate). */
    private static volatile long lastRoundStartMs = 0;
    /** Scheduled rounds this session, for diagnostics. */
    private static volatile int sessionRounds = 0;
    public static int sessionRounds() { return sessionRounds; }
    public static boolean hasUnpushedChange() {
        return lastChangeMs > lastPushMs || StoreSync.syncDirty();
    }
    private static final ScheduledExecutorService exec =
            Executors.newSingleThreadScheduledExecutor();
    private static volatile int lastAppliedSources = -1;
    private static volatile boolean lastChanged = false;
    /** Debounce/retry scheduling state, guarded by SCHEDULE_LOCK.
     *  At most one scheduled sync task exists at a time: extra
     *  noteLocalChange() calls coalesce into it (or pull it earlier
     *  when a long failure-retry wait is pending). */
    private static final Object SCHEDULE_LOCK = new Object();
    private static boolean schedulePending = false;
    private static ScheduledFuture<?> scheduleFuture;
    private static long scheduleFireAtMs = 0;
    private static long scheduleGen = 0;
    /** Consecutive scheduled-sync failures (exec thread only). */
    private static int scheduleAttempt = 0;
    /** Retry-After from the last failed round, -1 = none. */
    private static volatile long lastRetryAfterMs = -1L;
    /** syncNow coalescing: one round running + at most one queued
     *  follow-up; further callers join the follow-up's callbacks
     *  instead of each queueing a full round on SYNC_LOCK. */
    private static final Object SYNC_COALESCE_LOCK = new Object();
    private static boolean syncNowRunning = false;
    private static boolean syncNowQueued = false;
    private static final List<Callback> queuedSyncCallbacks =
            new ArrayList<>();

    /** Settings synced field-by-field with per-field stamps (v1.44).
     *  displaymode stays device-local; freecat has its own flag. */
    static final String[] SYNCED_SETTINGS = {
        "quality", "screenmode", "resume", "nextep", "sleepdef",
        "healthbeh", "audiolang", "volnorm", "sublang", "subsize",
        "subbg", "catorder", "radiohome", "hideadult", "epgauto",
        "autorefresh", "buffer", "abr", "subfont", "hidebad", "applang"
    };

    public static final class DeviceInfo {
        public String id = "", name = "", kind = "", appVersion = "";
        public String lastSeen = "", revokedAt = "";
        public boolean thisDevice;
    }

    public interface DevicesCallback {
        void onDevices(boolean activated, List<DeviceInfo> list);
    }

    private SbSync() {}

    public static SbSession session() {
        if (!loaded) {
            synchronized (SESSION_LOCK) {
                if (!loaded) {
                    cached = SbSession.fromJson(StoreSession.loadSbSession());
                    loaded = true;
                }
            }
        }
        return cached;
    }

    public static boolean signedIn() {
        SbSession s = session();
        return s != null && s.valid();
    }

    public static String accountEmail() {
        SbSession s = session();
        return s == null ? "" : s.email;
    }

    /**
     * Session with a LIVE access token, refreshing first when expired.
     * Synchronous — call off the UI thread. Pairing confirm MUST use
     * this (Siro field defect: stale token misreported as expired code).
     */
    public static SbSession freshSession(boolean force) {
        SbSession s = session();
        if (s == null || !SbConfig.configured()) return s;
        if (!force && !s.needsRefresh(System.currentTimeMillis())) return s;
        synchronized (REFRESH_LOCK) {
            SbSession cur = session();
            if (cur == null) return null; // signed out while waiting
            if (!cur.refreshToken.equals(s.refreshToken)) {
                // Another thread already refreshed (or the account
                // changed): never spend the rotated-out token again.
                return cur.userId.equals(s.userId) ? cur : null;
            }
            if (!force && !cur.needsRefresh(System.currentTimeMillis())) {
                return cur;
            }
            long gen = accountGen;
            SbSession next = SbClient.fromConfig().refresh(cur);
            if (next != null && next.userId.isEmpty()) {
                next.userId = cur.userId;
                next.email = cur.email;
            }
            if (next != null) {
                // Signed out / switched account during the network
                // call: do not resurrect the old account's session.
                if (gen != accountGen) return null;
                SbSession now = session();
                if (now == null || !now.userId.equals(cur.userId)) {
                    return null;
                }
                saveSession(next);
                return next;
            }
            // Refresh failed: fall back to the stale session only if
            // it is still the current account.
            SbSession now = session();
            return (now != null && now.userId.equals(cur.userId))
                    ? cur : null;
        }
    }

    public static void saveSession(SbSession s) {
        synchronized (SESSION_LOCK) {
            String oldId = cached == null ? "" : cached.userId;
            String newId = s == null ? "" : s.userId;
            if (!oldId.equals(newId)) accountGen++;
            cached = s;
            loaded = true;
        }
        StoreSession.saveSbSession(s == null ? null : s.toJson());
    }

    /** True while the account captured at {@code gen} is still the
     *  signed-in account. Async rounds check this before applying
     *  remote data or pushing. */
    private static boolean accountStill(long gen, String userId) {
        if (gen != accountGen) return false;
        SbSession s = session();
        return s != null && s.userId.equals(userId);
    }

    public static String deviceId() {
        String id = StoreSession.accountPref("sb_device_id");
        if (id == null || id.isEmpty()) {
            id = UUID.randomUUID().toString();
            StoreSession.putAccountPref("sb_device_id", id);
        }
        return id;
    }

    // ---- sign-in (phone/browser PKCE; TV uses pairing) ----

    public static void signInBrowser(Activity a) {
        String verifier = SbCrypto.pkceVerifier();
        StoreSession.putAccountPref("sb_pkce_verifier", verifier);
        String url = SbClient.fromConfig().googleAuthorizeUrl(verifier);
        try {
            a.startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(url)));
        } catch (Exception e) {
            Guard.log(Level.WARN, "sb", "no browser for sign-in");
            android.widget.Toast.makeText(a,
                    R.string.sb_no_browser,
                    android.widget.Toast.LENGTH_LONG).show();
        }
    }

    /** Deep-link return layali://auth-callback?code=… → session + first sync. */
    public static void handleCallback(String code, final Callback cb) {
        final String verifier = StoreSession.accountPref("sb_pkce_verifier");
        final long gen = accountGen;
        new Thread(() -> {
            SbSession s = (code == null || verifier == null
                    || verifier.isEmpty())
                ? null
                : SbClient.fromConfig().exchangeCode(code, verifier);
            if (s == null || gen != accountGen) {
                // Account changed while exchanging: do not overwrite
                // the newer sign-in/sign-out with this stale result.
                post(cb, false, "sb_signin_failed");
                return;
            }
            StoreSession.putAccountPref("sb_pkce_verifier", "");
            saveSession(s);
            boolean ok = syncNowInternal();
            post(cb, true, ok ? "sb_synced" : "sb_signed_in_sync_pending");
        }).start();
    }

    /** Phone confirms a TV pairing code (fresh token first, 401 retry). */
    public static void confirmPairing(final String code, final Callback cb) {
        new Thread(() -> {
            SbSession s = freshSession(false);
            if (s == null) { post(cb, false, "pair_signin_first"); return; }
            long gen = accountGen;
            String uid = s.userId;
            SbPairing.ConfirmResult r =
                SbClient.fromConfig().confirmPairing(s, code);
            if (r == SbPairing.ConfirmResult.UNAUTHENTICATED
                    && accountStill(gen, uid)) {
                s = freshSession(true);
                if (s != null && accountStill(gen, uid)) {
                    r = SbClient.fromConfig().confirmPairing(s, code);
                }
            }
            post(cb, r == SbPairing.ConfirmResult.CONFIRMED,
                r.messageKey);
        }).start();
    }

    public static void signOut() {
        SbSession s = session();
        SbCrypto.forget();
        SyncKeys.forget(s == null ? "" : s.userId);
        saveSession(null);
        StoreSession.putAccountPref("sb_last_sync_at", "");
        StoreSession.putAccountPref("sb_last_result", "");
        if (s != null && SbConfig.configured()) {
            new Thread(() -> SbClient.fromConfig().signOut(s)).start();
        }
    }

    // ---- sync orchestration ----

    // v1.154: scheduled/auto sync defers while playback is active
    // (field: merged/applied rounds every seconds during a film,
    // competing with the stream). Manual syncNow is exempt.
    private static volatile boolean playbackActive = false;
    public static void setPlaybackActive(boolean active) {
        playbackActive = active;
        if (!active && lastChangeMs > lastPushMs) schedule();
    }

    public static void noteLocalChange() {
        lastChangeMs = System.currentTimeMillis();
        schedule();
    }

    private static void schedule() {
        // v1.109 calming: debounce AND minimum gap since the last
        // scheduled round (PerfPolicy). A change inside the gap
        // stays pending and fires at the gap edge — never dropped.
        long delay = PerfPolicy.scheduledSyncDelayMs(lastChangeMs,
                lastPushMs, lastRoundStartMs, System.currentTimeMillis());
        if (delay >= 0) scheduleDelayed(delay);
    }

    /**
     * Queue the one scheduled sync task. Nothing is queued when
     * signed out/unconfigured or when every local change is already
     * pushed (lastChangeMs <= lastPushMs) — the old code rescheduled
     * unconditionally whenever shouldPush() was false, so after a
     * successful push it re-armed itself every DEBOUNCE_MS forever,
     * once per noteLocalChange() chain. A request that would fire
     * sooner than the pending task (a fresh edit during a long
     * failure-retry wait) replaces it; a later one coalesces.
     */
    private static void scheduleDelayed(long delayMs) {
        if (!signedIn() || !SbConfig.configured()) return;
        if (lastChangeMs <= lastPushMs) return; // nothing to push
        long now = System.currentTimeMillis();
        long fireAt = now + Math.max(0L, delayMs);
        synchronized (SCHEDULE_LOCK) {
            if (schedulePending && fireAt >= scheduleFireAtMs - 250L) {
                return; // coalesce into the pending task
            }
            if (scheduleFuture != null) scheduleFuture.cancel(false);
            schedulePending = true;
            scheduleFireAtMs = fireAt;
            final long gen = ++scheduleGen;
            try {
                scheduleFuture = exec.schedule(() -> {
                    synchronized (SCHEDULE_LOCK) {
                        if (gen == scheduleGen) {
                            schedulePending = false;
                            scheduleFuture = null;
                        }
                    }
                    runScheduledSync();
                }, Math.max(0L, delayMs), TimeUnit.MILLISECONDS);
            } catch (RuntimeException e) {
                schedulePending = false;
                scheduleFuture = null;
            }
        }
    }

    private static void runScheduledSync() {
        if (!signedIn() || !SbConfig.configured()) return;
        if (playbackActive) { scheduleDelayed(60_000L); return; }
        if (lastChangeMs <= lastPushMs) return; // already pushed: stop
        long now = System.currentTimeMillis();
        long wait = PerfPolicy.scheduledSyncDelayMs(lastChangeMs,
                lastPushMs, lastRoundStartMs, now);
        if (wait > 0) {
            // Debounce or minimum gap still outstanding (a newer
            // edit landed after this task was queued): wait out the
            // remainder once — never re-arm blindly, never drop.
            scheduleDelayed(wait);
            return;
        }
        lastRoundStartMs = now;
        sessionRounds++;
        boolean ok;
        try { ok = syncNowInternal(); }
        catch (Throwable t) { ok = false; }
        if (ok) {
            scheduleAttempt = 0;
            // A change that landed during the round still needs its
            // own push; otherwise the chain ends here.
            if (lastChangeMs > lastPushMs) schedule();
            return;
        }
        // Failure retry with backoff, only while there is still an
        // unpushed change under a live sign-in (a revoked device
        // signs out in registerAndCheckDevice, which stops this).
        if (!signedIn() || !SbConfig.configured()) return;
        if (lastChangeMs <= lastPushMs) return;
        long delay = NetPolicy.backoffMs(scheduleAttempt++);
        long retryAfter = lastRetryAfterMs;
        if (retryAfter > delay) {
            delay = Math.min(retryAfter, NetPolicy.MAX_RETRY_AFTER_MS);
        }
        scheduleDelayed(delay);
    }

    public static void syncInBackground() {
        if (!signedIn() || !SbConfig.configured()) return;
        if (playbackActive) return; // resumes on player pause/exit
        // v1.109: automatic rounds respect the documented 5-minute
        // minimum gap unless a local change is waiting. Manual
        // syncNow (user action) is exempt.
        if (!PerfPolicy.autoSyncAllowed(lastSyncAt(),
                hasUnpushedChange(), System.currentTimeMillis())) return;
        syncNow(null); // coalesced; never piles rounds onto exec
    }

    /**
     * Manual sync, coalesced: if a round is already running, the
     * caller joins at most one queued follow-up round (started after
     * the current one, so it sees the latest local state) instead of
     * queueing its own full round behind SYNC_LOCK.
     */
    public static void syncNow(final Callback cb) {
        synchronized (SYNC_COALESCE_LOCK) {
            if (syncNowRunning) {
                syncNowQueued = true;
                queuedSyncCallbacks.add(cb);
                return;
            }
            syncNowRunning = true;
        }
        new Thread(() -> runSyncNowCoalesced(cb)).start();
    }

    private static void runSyncNowCoalesced(Callback first) {
        List<Callback> batch = null;
        while (true) {
            boolean ok;
            try { ok = syncNowInternal(); }
            catch (Throwable t) { ok = false; }
            String msg = ok ? "sb_synced" : "sb_sync_failed";
            if (batch == null) {
                post(first, ok, msg);
            } else {
                for (Callback cb : batch) post(cb, ok, msg);
            }
            synchronized (SYNC_COALESCE_LOCK) {
                if (!syncNowQueued) {
                    syncNowRunning = false;
                    return;
                }
                syncNowQueued = false;
                batch = new ArrayList<>(queuedSyncCallbacks);
                queuedSyncCallbacks.clear();
            }
        }
    }

    public static int lastAppliedSources() { return lastAppliedSources; }
    public static boolean lastSyncChanged() { return lastChanged; }
    public static long lastSyncAt() {
        try {
            return Long.parseLong(StoreSession.accountPref("sb_last_sync_at"));
        } catch (Exception e) { return 0; }
    }
    public static String lastResult() {
        String r = StoreSession.accountPref("sb_last_result");
        return r == null ? "" : r;
    }

    /**
     * One full sync round. Guest merge = this same path on first
     * sign-in: local profiles/sources union with the account's
     * (per-profile LWW + per-source union in Store), nothing lost.
     * Returns true on success; honest counts in lastResult().
     */
    public static boolean syncNowInternal() {
        synchronized (SYNC_LOCK) {
            return syncRoundLocked();
        }
    }

    private static boolean syncRoundLocked() {
        lastRetryAfterMs = -1L;
        SbSession s = freshSession(false);
        if (s == null || !SbConfig.configured()) return false;
        long gen = accountGen;
        String uid = s.userId;
        SbClient client = SbClient.fromConfig();
        // E2E (off by default): load local key / refresh locked hint.
        // Never creates a key in the background (v1.105).
        SyncKeys.prepare(client, s);
        String raw = client.pullRecordsRaw(s);
        if (raw == null && accountStill(gen, uid)) {
            // One forced-refresh retry (stale token), then honest failure.
            s = freshSession(true);
            if (s != null && accountStill(gen, uid)) {
                raw = client.pullRecordsRaw(s);
            }
        }
        if (!accountStill(gen, uid)) {
            Guard.log(Level.WARN, "sb", "sync aborted: account changed");
            return false;
        }
        if (raw == null) {
            lastRetryAfterMs = client.lastRetryAfterMs();
            recordResult("sb_sync_failed");
            return false;
        }
        List<SbMerge.Record> remote = parseRowsStrict(raw);
        if (remote == null) {
            // Malformed pull: merging against an empty/garbled remote
            // and pushing would overwrite the account's real records.
            // Abort the whole round; nothing applied, nothing pushed.
            Guard.log(Level.WARN, "sb", "sync aborted: malformed pull");
            recordResult("sb_sync_failed");
            return false;
        }
        // Build local records BEFORE applying anything: an encrypt
        // failure must abort the push, not ship an empty sources blob
        // over the account's real one.
        // Push watermark: local changes stamped after this instant
        // are not in the snapshot below, so a successful push must
        // not mark them pushed (lastPushMs = completion time did
        // exactly that and silently dropped mid-round edits).
        long pushWatermarkMs = System.currentTimeMillis() - 1L;
        List<SbMerge.Record> local = localRecords(uid);
        if (local == null) {
            Guard.log(Level.WARN, "sb", "sync aborted: local encrypt failed");
            recordResult("sb_sync_failed");
            return false;
        }
        // Profile tombstones (v1.44): union local + every payload's map
        // (pure computation here; applied below, after the account
        // check), never resurrect or re-push the dead.
        Map<String, Long> tombs = StoreProfiles.exportProfileTombs();
        for (SbMerge.Record r : remote) {
            try {
                tombs = SbMerge.unionTombs(tombs, parseLongMap(
                    new JSONObject(r.payload).optJSONObject("prof_tombs")));
            } catch (Exception ignored) { Guard.ignored("sync", ignored); }
        }
        int[] dropped = new int[1];
        List<SbMerge.Record> merged = SbMerge.filterTombstoned(
                SbMerge.merge(local, remote, dropped), tombs);
        if (!registerAndCheckDevice(client, s)) {
            recordResult("device_revoked");
            return false;
        }
        if (!accountStill(gen, uid)) {
            Guard.log(Level.WARN, "sb", "sync aborted before apply: account changed");
            return false;
        }
        // Tombstones are applied only now, under the account they
        // came from: applying them earlier deleted local profiles
        // (and issued server deletes) even when the account had
        // switched mid-round and the round was about to abort.
        for (Map.Entry<String, Long> e : tombs.entrySet()) {
            StoreProfiles.applyProfileTombstone(e.getKey(), e.getValue());
        }
        // Best-effort server cleanup of tombstoned rows (own-row delete;
        // harmless failure when the policy is not pasted yet).
        for (SbMerge.Record r : remote) {
            if (!accountStill(gen, uid)) break;
            long tomb = tombs.getOrDefault(r.profileId, 0L);
            if (SbMerge.tombstoneWins(tomb, r.updatedAt)) {
                try { client.deleteRecord(s, r.profileId); }
                catch (Exception ignored) { Guard.ignored("sync", ignored); }
            }
        }

        int before = StoreSources.loadSources().size();
        int applied = -1;
        SbMerge.Record newestRemote = null;
        for (SbMerge.Record r : remote) {
            long tomb = tombs.getOrDefault(r.profileId, 0L);
            if (SbMerge.tombstoneWins(tomb, r.updatedAt)) continue;
            if (newestRemote == null || SbMerge.wins(r, newestRemote)) {
                newestRemote = r;
            }
            applyProfileRecord(uid, r);
        }
        if (newestRemote != null) {
            applied = applySourcesRecord(s.userId, newestRemote);
        }
        lastAppliedSources = applied;
        lastChanged = StoreSources.loadSources().size() != before || applied > 0;

        if (!accountStill(gen, uid)) {
            Guard.log(Level.WARN, "sb", "sync aborted before push: account changed");
            return false;
        }
        if (!pushAllowedNow(uid, remote)) {
            // Locked device / rollback device facing l2 records, or
            // E2E enabled without the key: pull-only. Pushing l1 (or a
            // subset) over unreadable l2 would destroy account data.
            Guard.log(Level.WARN, "sb", "sync pull-only: e2e guard");
            recordResult("sb_sync_locked");
            return true;
        }
        boolean ok = client.pushRecords(s, SbMerge.toPush(merged, remote));
        if (ok) {
            lastPushMs = pushWatermarkMs;
            StoreSession.putAccountPref("sb_last_sync_at",
                Long.toString(System.currentTimeMillis()));
            recordResult("applied=" + Math.max(0, applied)
                + " profiles=" + merged.size()
                + " sources=" + StoreSources.loadSources().size()
                + (dropped[0] > 0 ? " dropped=" + dropped[0] : ""));
        } else {
            lastRetryAfterMs = client.lastRetryAfterMs();
            recordResult("sb_sync_failed");
        }
        Guard.log(Level.INFO, "sb", "sync ok=" + ok
            + " applied=" + applied + " profiles=" + merged.size());
        return ok;
    }

    private static void recordResult(String r) {
        StoreSession.putAccountPref("sb_last_result", r);
        StoreSession.putAccountPref("sb_last_result_at",
            Long.toString(System.currentTimeMillis()));
    }

    static List<SbMerge.Record> parseRows(String body) {
        List<SbMerge.Record> strict = parseRowsStrict(body);
        return strict == null ? new ArrayList<>() : strict;
    }

    /** Strict pull parsing: null = malformed (not a JSON array, a
     *  non-object row, a missing profile_id, or a payload that is
     *  present but not an object). An empty array is a legitimately
     *  empty account and returns an empty list. Callers must abort
     *  the round on null instead of merging against garbage. */
    static List<SbMerge.Record> parseRowsStrict(String body) {
        if (body == null) return null;
        String t = body.trim();
        if (!t.startsWith("[") || !t.endsWith("]")) return null;
        List<SbMerge.Record> out = new ArrayList<>();
        try {
            JSONArray a = new JSONArray(t);
            for (int i = 0; i < a.length(); i++) {
                JSONObject o = a.optJSONObject(i);
                if (o == null) return null;
                SbMerge.Record r = new SbMerge.Record();
                r.profileId = o.optString("profile_id", "");
                if (r.profileId.isEmpty()) return null;
                r.updatedAt = o.optLong("updated_at", 0);
                // v1.93: future/negative stamps would win LWW forever.
                if (r.updatedAt < 0 || r.updatedAt > System.currentTimeMillis() + 86_400_000L) return null;
                r.deviceId = o.optString("device_id", "");
                if (o.has("payload") && !o.isNull("payload")) {
                    JSONObject p = o.optJSONObject("payload");
                    if (p == null) return null;
                    if (p.has("prof_tombs") && !p.isNull("prof_tombs")
                            && p.optJSONObject("prof_tombs") == null) {
                        return null;
                    }
                    if (p.has("sources_enc_blob")
                            && !p.isNull("sources_enc_blob")
                            && !(p.opt("sources_enc_blob") instanceof String)) {
                        return null;
                    }
                    r.payload = p.toString();
                } else {
                    r.payload = "{}";
                }
                out.add(r);
            }
        } catch (Exception e) {
            return null;
        }
        return out;
    }

    /** Local records; sources leave only as SbCrypto ciphertext.
     *  Returns null when the sources plaintext or its encryption
     *  fails: the caller must abort the push rather than overwrite
     *  the account's blob with an empty/unencrypted one. */
    static List<SbMerge.Record> localRecords(String accountId) {
        List<SbMerge.Record> out = new ArrayList<>();
        String sourcesPlain;
        try { sourcesPlain = StoreSources.sourcesPlainJson(); }
        catch (Exception e) { return null; }
        if (sourcesPlain == null || sourcesPlain.isEmpty()) return null;
        // Write l2 only when the user activated E2E AND this device
        // holds the key. Enabled-but-locked builds an l1 snapshot for
        // merge/apply only; the push guard blocks pushing it.
        boolean wantE2e = SyncKeys.enabled(accountId);
        SyncCipher syncCipher = SyncCipher.forAccount(accountId,
                wantE2e && SyncCipher.e2eActive(accountId));
        String cipher = syncCipher.encrypt(sourcesPlain);
        if (cipher == null || cipher.isEmpty()) return null;
        for (StoreProfiles.ProfileInfo p : StoreProfiles.profiles()) {
            if (p.uuid == null || p.uuid.isEmpty()) continue;
            JSONObject payload = new JSONObject();
            String historyPlain;
            try {
                payload.put("name", p.name);
                payload.put("color", p.color);
                payload.put("kids", p.kids);
                payload.put("fav_stamps",
                    new JSONObject(longMapJson(
                        StoreFavourites.favoriteStampsForUuid(p.uuid))));
                payload.put("fav_tombs",
                    new JSONObject(longMapJson(
                        StoreFavourites.favoriteTombsForUuid(p.uuid))));
                payload.put("sources_enc_blob", cipher);
                try { historyPlain = historyPlainJson(p.uuid); }
                catch (Exception e) { return null; }
                String historyCipher = syncCipher.encrypt(historyPlain);
                if (historyCipher == null || historyCipher.isEmpty()) return null;
                // Watch history contains stream URLs (which may carry credentials),
                // so it is encrypted with the same account-scoped AES-GCM envelope.
                payload.put("history_enc_blob", historyCipher);
                // App language rides the profile settings blob so it
                // follows the account across devices (LWW by stamp).
                payload.put("applang", StoreSettings.hasSetting("applang")
                    ? StoreSettings.settingInt("applang", 0) : -1);
                payload.put("applang_at", StoreSettings.settingAt("applang"));
                payload.put("v", 3);
                payload.put("prof_tombs",
                    new JSONObject(longMapJson(StoreProfiles.exportProfileTombs())));
                payload.put("settings", settingsJson());
            } catch (Exception e) {
                return null; // partial payload must never be pushed
            }
            // Change detection on plaintext payload minus ciphertext
            // (IV changes every encryption).
            String hashInput = p.name + "|" + p.color + "|" + p.kids
                + "|" + StoreFavourites.favoriteStampsForUuid(p.uuid)
                + "|" + StoreFavourites.favoriteTombsForUuid(p.uuid)
                + "|" + SbCrypto.sha256Hex(sourcesPlain)
                + "|" + (StoreSettings.hasSetting("applang")
                    ? StoreSettings.settingInt("applang", 0) : -1)
                + "@" + StoreSettings.settingAt("applang")
                + "|" + StoreProfiles.exportProfileTombs()
                + "|" + SbCrypto.sha256Hex(historyPlain)
                + "|" + settingsJson().toString()
                // Migration: mode/key change alone re-pushes every
                // record in the new format (l1->l2 and rotation).
                + "|" + syncCipher.migrationTag();
            String hash = SbCrypto.sha256Hex(hashInput);
            String hashKey = "sb_hash_" + p.uuid;
            String updKey = "sb_updated_" + p.uuid;
            long updated = parseLong(StoreSession.accountPref(updKey));
            // AUDIT-2: an unusable digest must never read as "unchanged".
            // With "" == "" every payload looked identical after the first
            // push and real changes were silently dropped. Treat it as
            // changed (re-push) but do not store the bad digest, so the next
            // round compares against a real value again.
            boolean usable = SbCrypto.isValidDigest(hash);
            if (!usable || !hash.equals(StoreSession.accountPref(hashKey))) {
                updated = Math.max(System.currentTimeMillis(),
                    Math.max(p.updatedAt, updated + 1));
                if (usable) StoreSession.putAccountPref(hashKey, hash);
                else StoreSession.putAccountPref(hashKey, "");
                StoreSession.putAccountPref(updKey, Long.toString(updated));
            }
            SbMerge.Record r = new SbMerge.Record();
            r.profileId = p.uuid;
            r.updatedAt = updated;
            r.deviceId = deviceId();
            r.payload = payload.toString();
            out.add(r);
        }
        return out;
    }

    private static String longMapJson(Map<String, Long> m) {
        JSONObject o = new JSONObject();
        try {
            for (Map.Entry<String, Long> e : m.entrySet()) {
                o.put(e.getKey(), e.getValue());
            }
        } catch (Exception ignored) { Guard.ignored("sync", ignored); }
        return o.toString();
    }

    private static Map<String, Long> parseLongMap(JSONObject o) {
        Map<String, Long> m = new HashMap<>();
        if (o == null) return m;
        java.util.Iterator<String> it = o.keys();
        while (it.hasNext()) {
            String k = it.next();
            m.put(k, o.optLong(k));
        }
        return m;
    }

    private static void applyProfileRecord(String accountId, SbMerge.Record r) {
        try {
            JSONObject p = new JSONObject(r.payload);
            StoreProfiles.applyRemoteProfile(r.profileId,
                p.optString("name", ""), p.optInt("color", 0),
                r.updatedAt, null, p.optBoolean("kids", false));
            StoreFavourites.applyRemoteFavorites(r.profileId,
                parseLongMap(p.optJSONObject("fav_stamps")),
                parseLongMap(p.optJSONObject("fav_tombs")));
            applyHistoryRecord(accountId, r.profileId, p);
            int remoteLang = p.optInt("applang", -1);
            long remoteLangAt = p.optLong("applang_at", 0);
            if (remoteLang >= 0 && remoteLang <= 1
                    && remoteLangAt > StoreSettings.settingAt("applang")) {
                boolean changed = !StoreSettings.hasSetting("applang")
                    || StoreSettings.settingInt("applang", 0) != remoteLang;
                StoreSettings.putSettingRemote("applang", remoteLang, remoteLangAt);
                if (changed) {
                    Guard.log(Level.INFO, "sb", "applang synced=" + remoteLang);
                    MAIN.post(LayaliActivity::recreateResumedForLanguage);
                }
            }
            applySettings(p.optJSONObject("settings"));
        } catch (Exception ignored) { Guard.ignored("sync", ignored); }
    }

    /** Stable plaintext representation; the entire object is encrypted before upload. */
    private static String historyPlainJson(String profileUuid) throws Exception {
        JSONObject root = new JSONObject();
        JSONArray entries = new JSONArray();
        for (StoreHistory.HistoryEntry e : StoreHistory.historyForUuid(profileUuid)) {
            JSONObject row = new JSONObject();
            row.put("key", e.key == null ? "" : e.key);
            row.put("name", e.name == null ? "" : e.name);
            row.put("group", e.group == null ? "" : e.group);
            row.put("logo", e.logo == null ? "" : e.logo);
            row.put("url", e.url == null ? "" : e.url);
            row.put("pos", e.positionMs);
            row.put("dur", e.durationMs);
            row.put("at", e.at);
            entries.put(row);
        }
        root.put("entries", entries);
        root.put("tombs", sortedLongMapObject(StoreHistory.historyTombsForUuid(profileUuid)));
        return root.toString();
    }

    private static JSONObject sortedLongMapObject(Map<String, Long> values) throws Exception {
        JSONObject out = new JSONObject();
        List<String> keys = new ArrayList<>(values.keySet());
        java.util.Collections.sort(keys);
        for (String key : keys) out.put(key, values.get(key));
        return out;
    }

    private static void applyHistoryRecord(String accountId, String profileUuid,
                                            JSONObject payload) {
        String encrypted = payload.optString("history_enc_blob", "");
        if (encrypted.isEmpty()) return; // older clients did not publish watch history
        try {
            String plain = SyncCipher.forAccount(accountId,
                    SyncKeys.enabled(accountId)).decrypt(encrypted);
            if (plain == null) {
                Guard.log(Level.WARN, "sb", "watch history decrypt failed; local history preserved");
                return;
            }
            JSONObject root = new JSONObject(plain);
            JSONArray rows = root.optJSONArray("entries");
            if (rows == null) return; // malformed payload: never clear local history
            List<StoreHistory.HistoryEntry> entries = new ArrayList<>();
            for (int i = 0; i < rows.length(); i++) {
                JSONObject row = rows.optJSONObject(i);
                if (row == null) continue;
                String key = row.optString("key", "");
                if (key.isEmpty()) continue;
                StoreHistory.HistoryEntry e = new StoreHistory.HistoryEntry();
                e.key = key;
                e.name = row.optString("name", "");
                e.group = row.optString("group", "");
                e.logo = row.optString("logo", "");
                e.url = row.optString("url", "");
                e.positionMs = Math.max(0L, row.optLong("pos", 0));
                e.durationMs = Math.max(0L, row.optLong("dur", 0));
                e.at = Math.max(0L, row.optLong("at", 0));
                entries.add(e);
            }
            Map<String, Long> tombs = parseLongMap(root.optJSONObject("tombs"));
            // v1.154: no noteLocalChange here — this merge runs
            // INSIDE a sync round; noting it re-armed a new round
            // after every push (merged/applied loop in the field).
            StoreHistory.mergeHistoryForUuid(profileUuid, entries, tombs);
        } catch (Exception e) {
            Guard.log(Level.WARN, "sb", "watch history payload rejected; local history preserved");
        }
    }

    /** Settings payload: {key:{v,at}} for every synced key present. */
    static JSONObject settingsJson() {
        JSONObject o = new JSONObject();
        try {
            for (String k : SYNCED_SETTINGS) {
                if (!StoreSettings.hasSetting(k)) continue;
                JSONObject f = new JSONObject();
                f.put("v", StoreSettings.settingInt(k, 0));
                f.put("at", StoreSettings.settingAt(k));
                o.put(k, f);
            }
        } catch (Exception ignored) { Guard.ignored("sync", ignored); }
        return o;
    }

    /** Field-level LWW apply; language flip recreates front screen. */
    static void applySettings(JSONObject o) {
        if (o == null) return;
        boolean langChanged = false;
        for (String k : SYNCED_SETTINGS) {
            JSONObject f = o.optJSONObject(k);
            if (f == null) continue;
            long at = f.optLong("at", 0);
            if (!SbMerge.fieldWins(at, StoreSettings.settingAt(k))) continue;
            int v = f.optInt("v", 0);
            if ("applang".equals(k) && (v < 0 || v > 1)) continue;
            boolean changed = !StoreSettings.hasSetting(k)
                    || StoreSettings.settingInt(k, 0) != v;
            StoreSettings.putSettingRemote(k, v, at);
            if ("applang".equals(k) && changed) langChanged = true;
        }
        if (langChanged) MAIN.post(LayaliActivity::recreateResumedForLanguage);
    }

    /** Decrypt + union-merge sources; returns merged count or -1. */
    private static int applySourcesRecord(String accountId,
                                          SbMerge.Record r) {
        try {
            JSONObject p = new JSONObject(r.payload);
            String plain = SyncCipher.forAccount(accountId,
                    SyncKeys.enabled(accountId))
                .decrypt(p.optString("sources_enc_blob", ""));
            if (plain == null) return -1;
            return StoreSources.mergeRemoteSourcesDetailed(plain)[0];
        } catch (Exception e) {
            return -1;
        }
    }



    // ---- end-to-end sync keys (v1.105; off by default) ----

    public interface CodeCallback { void onCode(String code); }

    public static int e2eState() {
        SbSession s = session();
        return s == null ? SyncKeyPolicy.MODE_L1
                : SyncKeys.stateFast(s.userId);
    }

    public static boolean e2eEnabled() {
        SbSession s = session();
        return s != null && SyncKeys.enabled(s.userId);
    }

    public static String e2eNote() { return SyncKeys.lastNote(); }

    public static String e2eRecoveryCode() {
        SbSession s = session();
        return s == null ? "" : SyncKeys.recoveryCode(s.userId);
    }

    /** Begin activation/rotation: returns the code to DISPLAY. The
     *  caller must show it and get explicit confirmation before
     *  e2eCommit; cancelling writes nothing anywhere. */
    public static String e2eBegin(boolean rotation) {
        SbSession s = session();
        return s == null ? null : SyncKeys.beginActivation(s.userId, rotation);
    }

    public static void e2eCancelPending() { SyncKeys.cancelPending(); }

    public static void e2eCommit(final boolean rotation, final Callback cb) {
        new Thread(() -> {
            SbSession s = freshSession(false);
            if (s == null) { post(cb, false, "e2e_failed"); return; }
            long gen = accountGen;
            boolean ok = rotation
                    ? SyncKeys.commitRotation(SbClient.fromConfig(), s)
                    : SyncKeys.commitActivation(SbClient.fromConfig(), s);
            if (ok && accountStill(gen, s.userId)) {
                boolean synced = syncNowInternal();
                post(cb, true, synced ? "sb_synced" : "e2e_on_pending");
            } else {
                post(cb, false, "e2e_" + SyncKeys.lastNote());
            }
        }).start();
    }

    public static void e2eUnlock(final String code, final Callback cb) {
        new Thread(() -> {
            SbSession s = freshSession(false);
            if (s == null) { post(cb, false, "e2e_failed"); return; }
            long gen = accountGen;
            boolean ok = SyncKeys.unlock(SbClient.fromConfig(), s, code);
            if (ok && accountStill(gen, s.userId)) {
                boolean synced = syncNowInternal();
                post(cb, true, synced ? "sb_synced" : "e2e_on_pending");
            } else {
                post(cb, false, "e2e_" + SyncKeys.lastNote());
            }
        }).start();
    }

    public static void e2eDisable() {
        SbSession s = session();
        if (s != null) SyncKeys.disable(s.userId);
    }

    public static void e2eReencrypt() {
        SyncKeys.reencryptNow();
        syncInBackground();
    }

    /** Any remote record sealed l2 (sources or history blob)? */
    static boolean remoteHasL2(List<SbMerge.Record> remote) {
        if (remote == null) return false;
        for (SbMerge.Record r : remote) {
            if (r == null || r.payload == null) continue;
            try {
                JSONObject p = new JSONObject(r.payload);
                if (SbCrypto.isEndToEnd(p.optString("sources_enc_blob", ""))
                        || SbCrypto.isEndToEnd(
                                p.optString("history_enc_blob", ""))) {
                    return true;
                }
            } catch (Exception ignored) { Guard.ignored("sync", ignored); }
        }
        return false;
    }

    /** Can this device actually open the remote l2 blobs (right key)? */
    static boolean remoteL2Readable(String uid, List<SbMerge.Record> remote) {
        SyncCipher c = SyncCipher.forAccount(uid, SyncKeys.enabled(uid));
        if (!c.canReadE2e()) return false;
        if (remote == null) return true;
        for (SbMerge.Record r : remote) {
            if (r == null || r.payload == null) continue;
            try {
                JSONObject p = new JSONObject(r.payload);
                String src = p.optString("sources_enc_blob", "");
                if (SbCrypto.isEndToEnd(src) && c.decrypt(src) == null) {
                    return false;
                }
            } catch (Exception ignored) { Guard.ignored("sync", ignored); }
        }
        return true;
    }

    static boolean pushAllowedNow(String uid, List<SbMerge.Record> remote) {
        boolean enabled = SyncKeys.enabled(uid);
        SyncCipher c = SyncCipher.forAccount(uid, enabled);
        if (enabled && !c.canReadE2e()) return false; // locked: pull-only
        return SyncKeyPolicy.pushAllowed(remoteHasL2(remote),
                c.encryptsEndToEnd(), remoteL2Readable(uid, remote));
    }

    // ---- device registry (prepared schema; honest when absent) ----

    private static String deviceName() {
        String m = android.os.Build.MODEL == null ? "" : android.os.Build.MODEL;
        String maker = android.os.Build.MANUFACTURER == null
                ? "" : android.os.Build.MANUFACTURER;
        String n = (maker + " " + m).trim();
        return n.isEmpty() ? "Android" : n;
    }

    private static String deviceKind() {
        String k = StoreSession.accountPref("sb_device_kind");
        return "tv".equals(k) ? "tv" : "phone";
    }

    /** Register this device and honour a remote revocation.
     *  Returns false only when this device was revoked. */
    private static boolean registerAndCheckDevice(SbClient client,
                                                  SbSession s) {
        try {
            client.registerDevice(s, deviceId(), deviceName(),
                    deviceKind(), StoreSession.accountPref("sb_app_version"));
            SbClient.Resp r = client.listDevices(s);
            if (!r.ok) return true; // not activated yet: never block sync
            for (DeviceInfo d : parseDevices(r.body)) {
                if (d.thisDevice && d.revokedAt != null
                        && !d.revokedAt.isEmpty()
                        && !"null".equals(d.revokedAt)) {
                    Guard.log(Level.WARN, "sb", "this device revoked");
                    // Only sign out if the revoked account is still
                    // the current one (not a newer sign-in).
                    SbSession now = session();
                    if (now != null && now.userId.equals(s.userId)) {
                        signOut();
                    }
                    return false;
                }
            }
        } catch (Exception ignored) { Guard.ignored("sync", ignored); }
        return true;
    }

    static List<DeviceInfo> parseDevices(String body) {
        List<DeviceInfo> out = new ArrayList<>();
        try {
            JSONArray a = new JSONArray(body);
            for (int i = 0; i < a.length(); i++) {
                JSONObject o = a.optJSONObject(i);
                if (o == null) continue;
                DeviceInfo d = new DeviceInfo();
                d.id = o.optString("device_id", "");
                d.name = o.optString("name", "");
                d.kind = o.optString("device_kind", "");
                d.appVersion = o.optString("app_version", "");
                d.lastSeen = o.optString("last_seen", "");
                d.revokedAt = o.isNull("revoked_at")
                        ? "" : o.optString("revoked_at", "");
                d.thisDevice = d.id.equals(deviceId());
                if (!d.id.isEmpty()) out.add(d);
            }
        } catch (Exception ignored) { Guard.ignored("sync", ignored); }
        return out;
    }

    public static void fetchDevices(final DevicesCallback cb) {
        new Thread(() -> {
            SbSession s = freshSession(false);
            if (s == null || !SbConfig.configured()) {
                MAIN.post(() -> cb.onDevices(false, new ArrayList<>()));
                return;
            }
            long gen = accountGen;
            SbClient client = SbClient.fromConfig();
            client.registerDevice(s, deviceId(), deviceName(),
                    deviceKind(), StoreSession.accountPref("sb_app_version"));
            SbClient.Resp r = client.listDevices(s);
            boolean activated = r.ok && accountStill(gen, s.userId);
            List<DeviceInfo> list = activated
                    ? parseDevices(r.body) : new ArrayList<>();
            MAIN.post(() -> cb.onDevices(activated, list));
        }).start();
    }

    public static void revokeDevice(final String id, final Callback cb) {
        new Thread(() -> {
            SbSession s = freshSession(false);
            if (s == null) { post(cb, false, "not_activated"); return; }
            long gen = accountGen;
            String uid = s.userId;
            // The refresh above can take seconds: if the account
            // switched meanwhile, this revoke belongs to the old
            // account and must not be sent (or reported) as the
            // current account's action.
            if (!accountStill(gen, uid)) {
                post(cb, false, "revoke_failed");
                return;
            }
            SbClient.Resp r = SbClient.fromConfig().revokeDevice(s, id);
            if (r.ok && accountStill(gen, uid)) post(cb, true, "revoked");
            else post(cb, false, SbClient.notActivated(r)
                    ? "not_activated" : "revoke_failed");
        }).start();
    }

    /** Account deletion: server RPC first; local sign-out only on
     *  success. Prepared schema absent = honest not_activated. */
    public static void deleteAccount(final Callback cb) {
        new Thread(() -> {
            SbSession s = freshSession(false);
            if (s == null || !SbConfig.configured()) {
                post(cb, false, "not_activated");
                return;
            }
            long gen = accountGen;
            SbClient.Resp r = SbClient.fromConfig().deleteAccount(s);
            if (r.ok) {
                // Do not sign out a different account that signed in
                // while the deletion RPC was in flight.
                if (accountStill(gen, s.userId)) signOut();
                post(cb, true, "delete_done");
            } else {
                post(cb, false, SbClient.notActivated(r)
                        ? "not_activated" : "delete_failed");
            }
        }).start();
    }

    // ---- backup export / restore (user's own file, explicit action) ----

    /** Full backup JSON: profiles, favourites, settings, sources.
     *  Contains source credentials — the UI warns before sharing. */
    public static String exportBackupJson() {
        try {
            JSONObject w = new JSONObject();
            w.put("app", "layali");
            w.put("version", 1);
            w.put("exportedAt", System.currentTimeMillis());
            JSONArray profs = new JSONArray();
            for (StoreProfiles.ProfileInfo p : StoreProfiles.profiles()) {
                JSONObject o = new JSONObject();
                o.put("uuid", p.uuid == null ? "" : p.uuid);
                o.put("name", p.name);
                o.put("color", p.color);
                o.put("kids", p.kids);
                o.put("updatedAt", p.updatedAt);
                o.put("fav_stamps", new JSONObject(longMapJson(
                        StoreFavourites.favoriteStampsForUuid(p.uuid))));
                o.put("fav_tombs", new JSONObject(longMapJson(
                        StoreFavourites.favoriteTombsForUuid(p.uuid))));
                profs.put(o);
            }
            w.put("profiles", profs);
            w.put("prof_tombs",
                    new JSONObject(longMapJson(StoreProfiles.exportProfileTombs())));
            w.put("settings", settingsJson());
            w.put("sources", new JSONObject(StoreSources.sourcesPlainJson()));
            return w.toString();
        } catch (Exception e) {
            return null;
        }
    }

    /** Merge a backup file into this device. False = not a backup. */
    public static boolean importBackupJson(String text) {
        try {
            JSONObject w = new JSONObject(text);
            if (!"layali".equals(w.optString("app"))) return false;
            Map<String, Long> tombs = parseLongMap(
                    w.optJSONObject("prof_tombs"));
            for (Map.Entry<String, Long> e : tombs.entrySet())
                StoreProfiles.applyProfileTombstone(e.getKey(), e.getValue());
            JSONArray profs = w.optJSONArray("profiles");
            if (profs != null) {
                for (int i = 0; i < profs.length(); i++) {
                    JSONObject o = profs.optJSONObject(i);
                    if (o == null) continue;
                    String uuid = o.optString("uuid", "");
                    if (uuid.isEmpty()) continue;
                    long upd = o.optLong("updatedAt", 0);
                    if (SbMerge.tombstoneWins(
                            tombs.getOrDefault(uuid, 0L), upd)) continue;
                    StoreProfiles.applyRemoteProfile(uuid, o.optString("name", ""),
                            o.optInt("color", 0), upd, null,
                            o.optBoolean("kids", false));
                    StoreFavourites.applyRemoteFavorites(uuid,
                            parseLongMap(o.optJSONObject("fav_stamps")),
                            parseLongMap(o.optJSONObject("fav_tombs")));
                }
            }
            applySettings(w.optJSONObject("settings"));
            JSONObject sources = w.optJSONObject("sources");
            if (sources != null) {
                StoreSources.mergeRemoteSourcesDetailed(sources.toString());
            }
            noteLocalChange();
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    private static long parseLong(String s) {
        try { return s == null ? 0 : Long.parseLong(s); }
        catch (Exception e) { return 0; }
    }

    private static void post(final Callback cb, final boolean ok,
                             final String msg) {
        if (cb != null) MAIN.post(() -> cb.onDone(ok, msg));
    }
}
