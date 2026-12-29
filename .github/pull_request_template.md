# Layali TV pull request

<!--
Both the text and the checks below are in Arabic and English on purpose:
the repository is Arabic-first but SECURITY.md and the store listings are
English, and a contributor who cannot read the README still has to pass the
same gate.

Rules that are not negotiable (README.md -> المساهمة / Contributing):
  * identity: black #050505 + gold #D6A52C, no purple, no yellow frame
  * RTL from the root, Western digits (123456789) always
  * Arabic and English strings kept at exact key parity
  * every new navigation/playback/recovery decision enters as a PURE policy
    class with a suite in the gate
  * no secrets, no keys, no real source data in any commit
-->

## What changes / ماذا يتغير

One paragraph. Link the issue if there is one.

## Type / النوع

- [ ] Pure policy (`*Policy.java`) — no Android imports
- [ ] Android glue (Activity / View / Store / client)
- [ ] Resource or string
- [ ] Build, gate or CI
- [ ] Docs only

## Gate — must be green before review / البوابة

Run **both**; the Gradle gate calls `tools/gate.sh`, but run the fast one
first.

```bash
tools/run-tests.sh            # expect: TEST GATE OK <n>/<n>
./gradlew :app:layaliGate     # same gate inside Gradle
```

- [ ] `tools/run-tests.sh` passes, and the suite count is reported below
- [ ] If I added a pure class: it is listed in `test/sources.txt`, and a
      suite exists in `test/suites.txt` (otherwise `ApiLevelTest` fails)
- [ ] If I changed an identity/nav decision: a test pins the **old** wrong
      behaviour too, so it cannot come back
- [ ] `./gradlew :app:testDirectDebugUnitTest :app:testPlayDebugUnitTest`
- [ ] `./gradlew :app:lintPlayDebug` — no new `NewApi` / `MissingPermission`
      error (CI now fails on those)

Gate output line: `TEST GATE OK ___/___`

## Device proof / الإثبات على الجهاز

The gate cannot see rendered pixels, remote sequences or touch. Say what was
actually run on hardware and what is merely believed (`remote_gate.ps1`).

| Claim | Proven on | How |
|---|---|---|
|   | owner's TV / phone / not proven |   |

## Version / الهوية

- [ ] `version.properties` bumped (`versionCode` must INCREASE — gate check 7)

## Risks and rollbacks

* Does this touch a security invariant from `SECURITY.md`
  ("invariants that must not break")? Which one, and how is it now covered?
* Does it change the **play** flavour's compliance surface (built-in content,
  self-update, install permission, presets)? Gate check 9 covers the known
  ones; say so if you added a new one.
* Rollback:
