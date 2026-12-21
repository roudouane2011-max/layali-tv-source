# v1.107 — Gradle equivalence stage (owner order 2026-12-21)

Gradle is the official build route from this stage, but Compose does
not start until equivalence is proven on the owner's devices. This
build changes the build route only: same code as v1.106, no feature,
no visual change, E2E still off.

## What changed
- `app/build.gradle` release: conservative R8 identical to the manual
  pipeline — `proguard-android.txt` (not `-optimize`) +
  `r8-manual.pro` (`-dontobfuscate -dontoptimize`) +
  `proguard-rules.pro` keeps. Obfuscation is a later decision alone.
- Signing only when `../layali-keys/layali-release.keystore` exists
  (owner PC). CI/VM builds are unsigned; the key never leaves his PC.
- `layaliGate` Gradle task runs `tools/gate.sh` fail-closed before
  every `assemble*` task — same gate as the manual pipelines.
- CI `android` job also runs `assembleRelease` and uploads the
  unsigned APK as `layali-gradle-release-unsigned`.
- `tools/compare-apks.py <aapt2> <manual.apk> <gradle.apk>` compares
  package/version/sdk, permissions, activities/services/receivers/
  providers, meta-data (ML Kit registrars), native libs, entry
  counts and size. Component differences exit 1.

## Equivalence proof required before the manual pipeline dies
1. `compare-apks.py` on manual v1.107 vs Gradle v1.107: components OK.
2. Gradle APK signed on the owner PC, installed over v1.106 on TV
   (and phone) with data preserved (`firstInstallTime` unchanged).
3. Screenshots Home/Settings/Live/Movies/Series + remote gate on TV,
   touch sequence on phone.
4. Only then: v1.108 Settings Compose behind a rollback switch, and
   the manual pipeline is removed.
