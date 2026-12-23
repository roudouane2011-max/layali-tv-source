# Security policy — Layali TV

## Reporting a vulnerability

Write to **security@elgoleadevl.com** (or open a *private* security advisory on
this repository). Do not open a public issue for anything that can be
exploited. Please include the app version (Settings → About shows
`1.113 (114)`), the Android version and, if you can, the redacted diagnostic
bundle from **Settings → Diagnostics** (the export runs
`guard/Redactor` over every line, so credentials are already masked).

We aim to acknowledge within 72 hours.

## What this app is

An IPTV player. It stores M3U playlists, Xtream-Codes credentials, Stalker
portal MACs and Stremio addon URLs **that the user supplies**, and it plays
whatever those servers send. It is not a content provider and ships with no
channels.

## Threat model

| Asset | Where it lives | Protection |
| --- | --- | --- |
| Playlist credentials (`user`/`pass`, MAC) | SQLite (`CatalogDb`), good-prefs | Android app sandbox; masked in UI; redacted in every log/export |
| PIN (per profile) | `Store`, salted SHA-256 | 5 tries then 30 s doubling lockout, 15 min cap |
| Pairing payload (refresh token + user id) | Supabase row | Client-side encryption under the 6-digit code; column grants hide `payload_enc` from the table API; single-use exchange |
| Sync records | Supabase | RLS `user_id = auth.uid()` on every verb; no anon access |
| Diagnostics | Supabase insert-only table | Opt-in, redacted, insert-only, 30-day retention |
| Update APK | `elgoleadevl.com` | HTTPS only per hop, sha256 **and** signing-certificate match before install |

## Deliberate limitations (known, accepted)

These are **documented trade-offs**, not bugs to re-report:

1. **Cleartext HTTP for provider endpoints.** Xtream panels, M3U playlists and
   Stalker portals are overwhelmingly plain `http://` and the viewer pastes the
   URL. The app allows cleartext for *provider* hosts only (see
   `res/xml/network_security_config.xml`); Supabase, update checks and subtitle
   downloads are HTTPS-only in code.
2. **Sync encryption is `l1:` today, not end-to-end.** Records are
   AES-256-GCM encrypted on-device under a key derived from the account
   id (PBKDF2, `SbCrypto`). That protects the sync table against casual
   exposure; it is not user-key E2E. An `l2:` E2E design exists on the
   arena branch and enters only in stage 5 of the staged merge, after
   its data-loss blockers are fixed and proven on two devices, and only
   with the owner's explicit activation. Pairing payloads are sealed
   under the one-time 6-digit code.
3. **The PIN is a profile gate, not disk encryption.** Anyone with root or an
   ADB backup of a debuggable build can read the catalogue. Keep
   `android:debuggable` off in release (it is).
4. **The anon key ships in the APK.** It is public by design; every table is
   RLS-protected and the only anon-writable surfaces are pairing-row insert and
   diagnostics insert. See `supabase/*.sql`.
5. **`REQUEST_INSTALL_PACKAGES`** exists solely so the in-app updater can hand
   a verified APK to the system installer after the certificate check passes.

## Security-relevant invariants (do not break)

* `PinPolicy` lockout state must be stored as **epoch millis in a `long`**
  (`int` truncation silently disabled the lockout).
* `UpdateChecker` must never let the platform follow a redirect; each hop is
  re-checked against `UpdatePolicy.isHttpsUrl`.
* `Redactor` must mask credentials in *any* scheme, not just `http(s)`.
* `Guard.log` writes to logcat only in `BuildConfig.DEBUG`.
* No API-26+ JDK class may be used (`minSdk` 24) — `test/ApiLevelTest.java`
  and `ApiLevelPolicyTest` fail the build if one appears.
