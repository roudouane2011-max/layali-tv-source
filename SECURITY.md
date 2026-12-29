# Security policy — Layali TV

> **عربي:** هذا الملف بالإنجليزية لأنه يواجه باحثي الثغرات. الملخص العربي
> المختصر في [`README.md`](README.md) (قسم «للإبلاغ عن ثغرة») و
> [`docs/PRIVACY.md`](docs/PRIVACY.md) بالعربية، وهو المرجع المعتمد للمستخدم.
> إن تعارض الملفان فالأرقام والحقائق تُقرأ من الكود لا من أيّهما. ثغرة؟ راسل
> **security@elgoleadevl.com** أو افتح *private security advisory* — لا Issue
> عامًّا.

## Reporting a vulnerability

Write to **security@elgoleadevl.com** (or open a *private* security advisory on
this repository). Do not open a public issue for anything that can be
exploited. Please include the app version (Settings → About shows the current
identity; see `version.properties` for the source of truth — `1.137 (138)` at
the time of writing), the Android version and, if you can, the redacted
diagnostic bundle from **Settings → Diagnostics** (the export runs
`guard/Redactor` over every line, so credentials are already masked).

> This document was corrected on 2026-12-28 after a full audit. Three of its
> rows described code that had already changed, which is worse than being
> undocumented: a triager uses SECURITY.md to decide whether a finding is
> "already accepted". The corrections are marked **[2026-12-28]** below.

We aim to acknowledge within 72 hours.

## What this app is

An IPTV player. It stores M3U playlists, Xtream-Codes credentials, Stalker
portal MACs and Stremio addon URLs **that the user supplies**, and it plays
whatever those servers send. It is not a content provider and ships with no
channels.

## Threat model

| Asset | Where it lives | Protection |
| --- | --- | --- |
| Playlist credentials (`user`/`pass`, MAC) | SharedPreferences, AES-GCM under an **Android Keystore** key (`StoreSources.key()`); catalogue rows in SQLite (`CatalogDb`) | Android app sandbox; masked in UI; redacted in every log/export |
| PIN (per profile) **[2026-12-28]** | `StorePins`, **PBKDF2-HMAC-SHA256, 60 000 iterations, per-PIN random salt** (format `pbkdf2$<iters>$<salt>$<hash>`). Legacy unsalted SHA-256 hashes verify once and upgrade in place | 5 tries then doubling lockout (30 s → 15 min cap). **The hash is NOT Keystore-bound** — a 4-digit PIN is offline-brute-forceable by anyone who can read the prefs; see `PinPolicy`'s note and item 3 below |
| Pairing payload (refresh token + user id) | Supabase row `layali_pairing_sessions` | Client-side encryption under the 6-digit code; **column-level grant** gives anon `SELECT (status)` only, so `payload`/`code_hash` are unreadable through the table API; server-side attempt cap + single-use exchange RPC; DDL in `supabase/layali-supabase-schema.sql` |
| Sync records | Supabase `layali_sync_records` | RLS `user_id = auth.uid()` on select/insert/update/delete; **no anon grant at all** |
| E2E data key (DEK) | Supabase `layali_account_keys`, wrapped under the user's recovery code | Insert-only + epoch-conditional rotation, no delete policy (dies only with the account). OFF by default |
| Diagnostics | Supabase `layali_diagnostics_reports` | **Opt-in** — see item 6. Anon may INSERT only (no read/update/delete), payload allowlist in `TelemetryPolicy`, size-capped, 30-day retention (needs pg_cron; see `supabase/layali-telemetry.sql`) |
| Update APK | `elgoleadevl.com` | HTTPS only per hop, sha256 **and** signing-certificate match before install; `direct` flavour only |

## Deliberate limitations (known, accepted)

> Entries tagged **[2026-12-28 — fixed]** are no longer accepted limitations;
> they are kept here as history and as a regression warning, because each one
> describes a protection that *looked* like it existed while the code did the
> opposite. Do not delete them, and do not read them as "known and tolerated".

These are **documented trade-offs**, not bugs to re-report:

1. **Cleartext HTTP for provider endpoints.** Xtream panels, M3U playlists and
   Stalker portals are overwhelmingly plain `http://` and the viewer pastes the
   URL. The app allows cleartext for *provider* hosts only (see
   `res/xml/network_security_config.xml`); Supabase, update checks and subtitle
   downloads are HTTPS-only in code.
2. **Sync encryption is `l1:` by default, not end-to-end.** Records are
   AES-256-GCM encrypted on-device under a key **derived from the account id**
   (PBKDF2, 120k rounds, `SbCrypto.deriveKey`). Anyone who knows an account id
   can therefore decrypt that account's sync blob — it protects the table
   against casual exposure, nothing more. **[2026-12-28]** the `l2:` E2E design
   is no longer "on the arena branch": `SbCrypto.encryptWithKey`,
   `SyncCipher`, `SyncKeyEnvelope` and `SyncKeyPolicy` are in `main`, and the
   `l2:` table DDL is committed. It stays **OFF by default** and only activates
   explicitly from the Account page with a recovery code, after a two-device
   proof (`docs/SYNC-E2E.md`). A failed `l2` write aborts the push rather than
   silently downgrading to `l1:`. Pairing payloads are sealed under the
   one-time 6-digit code.
3. **The PIN is a profile gate, not disk encryption.** Anyone with root or an
   ADB backup of a debuggable build can read the catalogue. Keep
   `android:debuggable` off in release (it is).
4. **The anon key ships in the APK.** It is public by design; every table is
   RLS-protected and the only anon-writable surfaces are pairing-row insert and
   diagnostics insert. See `supabase/*.sql`.
5. **`REQUEST_INSTALL_PACKAGES`** exists solely so the in-app updater can hand
   a verified APK to the system installer after the certificate check passes.
   The `play` flavour strips it (`app/src/play/AndroidManifest.xml`) and
   `UpdateChecker.check()` returns immediately when `Distribution.PLAY` is set,
   so no self-update path exists in a Play build.
6. **[2026-12-28 — fixed]** Opening the diagnostics page used to write
   `telemetry=1` whenever the key was absent, so **navigation granted consent**
   and three display sites read the unset value as ON. `TelemetryConsentPolicy`
   now defines the state machine (unanswered ≠ allowed, page open ≠ answer,
   anything displayed treats unanswered as OFF) and `TelemetryConsentTest` pins
   it. If you find a path that sends a report without an explicit `ALLOWED`,
   that is a new vulnerability, not an accepted limitation.
7. **[2026-12-28]** `Distribution.PLAY` is the single switch for every
   Play-forbidden feature (free catalogue, self-update, team crests, provider
   contact link, diagnostics behaviour). It used to be read reflectively with a
   `catch (Throwable) -> false`, i.e. a broken read **re-enabled all of them at
   once**. It is now a direct `BuildConfig.PLAY` constant, and `tools/gate.sh`
   check 10 fails the build if a reflective read or a swallowing catch returns.

## Security-relevant invariants (do not break)

* `PinPolicy` lockout state must be stored as **epoch millis in a `long`**
  (`int` truncation silently disabled the lockout).
* `UpdateChecker` must never let the platform follow a redirect; each hop is
  re-checked against `UpdatePolicy.isHttpsUrl`.
* `Redactor` must mask credentials in *any* scheme, not just `http(s)`.
* `Guard.log` writes to logcat only in `BuildConfig.DEBUG`.
* No API-26+ JDK class may be used (`minSdk` 24) — `test/ApiLevelTest.java`
  and `ApiLevelPolicyTest` fail the build if one appears.
* Telemetry consent: an answer that was never given is **not** consent, and
  navigating to a page is not an answer (`TelemetryConsentPolicy`).
* `SbCrypto.isValidDigest()` must be checked before a digest is **compared or
  used as a key**. A failed hash returns `""`, and `"" == ""` would read as
  "nothing changed" (sync silently stops pushing) or "same account" (storage
  keys collide). `SbSync`'s change hash and both `SyncKeyPolicy` fingerprints
  guard for it.
* `Distribution.PLAY` must remain a compile-time constant read from
  `BuildConfig` — never a reflective lookup with a catch-all (gate check 10).
* Every Supabase table/RPC called from `SbClient`/`Telemetry` must have DDL
  committed in `supabase/` (gate check 8). The anon grant on
  `layali_pairing_sessions` must stay **column-level (`status` only)**; a
  whole-table SELECT there leaks sealed pairing payloads.
