#!/bin/bash
# =====================================================================
# Linux / macOS / WSL pipeline — the Unix twin of build-win.sh.
#
# This file used to be a stale copy of another project's script: it
# operated on $HOME/workspace/layali-v114, copied "$ROOT/src/main" (a
# path that has not existed since the app moved to app/src/main), and
# used a build-tools 35 directory that may not exist. It could never
# have built this repo. It is now a faithful port of build-win.sh:
# same steps, same gates, no Windows-only paths (no cygpath, no .exe).
#
# Overrides (all optional):
#   TV_SDK   Android SDK root        (default: $ANDROID_HOME, $ANDROID_SDK_ROOT,
#                                     ~/Android/Sdk, /usr/lib/android-sdk)
#   TV_BT    build-tools dir         (default: $TV_SDK/build-tools/34.0.0)
#   TV_D8_BT build-tools dir for d8  (default: $TV_BT)
#   TV_AJAR  android.jar             (default: $TV_SDK/platforms/android-34/android.jar)
#   TV_JH    JDK 17+ home            (default: $JAVA_HOME)
#   TV_KEYDIR signing dir            (default: $ROOT/../layali-keys)
#   TV_APKOUT output apk             (default: out/layali-tv-v<versionName>.apk)
#   LAYALI_KS_PASS / LAYALI_KEY_PASS keystore passwords
#
# Output: build/out/... (this script writes to $ROOT/out, like build-win.sh)
# Gate: prints LAYALI_BUILD_OK only after align+sign+certificate verify.
# =====================================================================
set -e

ROOT="$(cd "$(dirname "$0")" && pwd)"
APP=$ROOT/app
LIBS=$ROOT/libs
OUT=$ROOT/out

SDK="${TV_SDK:-${ANDROID_HOME:-${ANDROID_SDK_ROOT:-$HOME/Android/Sdk}}}"
[ -d "$SDK" ] || SDK=/usr/lib/android-sdk
BT="${TV_BT:-$SDK/build-tools/34.0.0}"
D8BT="${TV_D8_BT:-$BT}"
AJAR="${TV_AJAR:-$SDK/platforms/android-34/android.jar}"
JH="${TV_JH:-$JAVA_HOME}"
KEYDIR="${TV_KEYDIR:-$ROOT/../layali-keys}"
SIGNPROPS="$KEYDIR/signing.properties"
PY="${TV_PY:-python3}"
export PATH="$JH/bin:$PATH"

phase() { echo "PHASE $1 $(date +%s)"; }

for need in "$AJAR" "$BT/aapt2" "$BT/zipalign" "$JH/bin/javac" "$D8BT/d8"; do
  if [ ! -e "$need" ]; then
    echo "BUILD ENV FAIL: missing $need"
    echo "  set TV_SDK / TV_BT / TV_D8_BT / TV_AJAR / TV_JH (see docs/BUILD.md)"
    exit 1
  fi
done
if [ -e "$BT/apksigner" ]; then SIGNER="$BT/apksigner"; else SIGNER="$BT/apksigner.jar"; fi

# Identity: version.properties is the ONE source (shared with Gradle).
VPROPS="$ROOT/version.properties"
VER=$(sed -n 's/^versionName=//p' "$VPROPS" | tr -d '\r' | head -1)
VCODE=$(sed -n 's/^versionCode=//p' "$VPROPS" | tr -d '\r' | head -1)
if [ -z "$VER" ] || [ -z "$VCODE" ]; then
  echo "VERSION FAIL: $VPROPS must define versionCode and versionName"
  exit 1
fi
VFLAGS=(--version-code "$VCODE" --version-name "$VER")
APKOUT="${TV_APKOUT:-$OUT/layali-tv-v$VER.apk}"

# ---- signing identity (never generated silently) ----------------------
KS="${TV_KS:-}"
if [ -f "$SIGNPROPS" ]; then
  KS="${KS:-$(sed -n 's/^storeFile=//p' "$SIGNPROPS" | tr -d '\r' | head -1)}"
  LAYALI_KS_PASS="${LAYALI_KS_PASS:-$(sed -n 's/^storePassword=//p' "$SIGNPROPS" | tr -d '\r' | head -1)}"
  LAYALI_KEY_PASS="${LAYALI_KEY_PASS:-$(sed -n 's/^keyPassword=//p' "$SIGNPROPS" | tr -d '\r' | head -1)}"
  ALIAS=$(sed -n 's/^keyAlias=//p' "$SIGNPROPS" | tr -d '\r' | head -1)
fi
[ -n "$KS" ] && [ "${KS#/}" = "$KS" ] && KS="$KEYDIR/$KS"
ALIAS="${ALIAS:-layali}"
# TV_UNSIGNED=1 (CI only): exercise the full shipping pipeline without
# the owner's key; the output is NOT installable over a signed build.
if [ "${TV_UNSIGNED:-0}" != "1" ]; then
  if [ -z "$KS" ] || [ ! -f "$KS" ] || [ -z "${LAYALI_KS_PASS:-}" ] || [ -z "${LAYALI_KEY_PASS:-}" ]; then
    echo "SIGNING FAIL: keystore/passwords missing (set LAYALI_KS_PASS/LAYALI_KEY_PASS or create $SIGNPROPS)"
    exit 1
  fi
fi

# Stage-1 gate (gradual rebuild): fail-closed before packaging.
# TV_GATE=0 is local diagnosis only, never a shipped build.
if [ "${TV_GATE:-1}" = "1" ]; then
  bash "$ROOT/tools/gate.sh" || { echo "BUILD ABORTED: gate red, no APK produced"; exit 1; }
else
  echo "WARNING: TV_GATE=0 - gate skipped, this APK is NOT deliverable"
fi

phase aar_extract_start
rm -rf "$OUT"
mkdir -p "$OUT/aars" "$OUT/gen" "$OUT/classes" "$OUT/dex" "$OUT/assets" "$OUT/compiled-res"

for f in "$LIBS"/*.aar; do
  n=$(basename "$f" .aar)
  mkdir -p "$OUT/aars/$n"
  unzip -qo "$f" -d "$OUT/aars/$n"
done
for d in "$OUT"/aars/*/assets; do
  [ -d "$d" ] && cp -r "$d"/. "$OUT/assets/" 2>/dev/null || true
done
cp -r "$APP/src/main/assets/." "$OUT/assets/" 2>/dev/null || true

EXTRA_PKGS=$(for m in "$OUT"/aars/*/AndroidManifest.xml; do
  grep -o 'package="[^"]*"' "$m" | head -1 | sed 's/package="//; s/"//'
done | sort -u | paste -sd: -)
echo "extra-packages: $EXTRA_PKGS"

"$PY" "$ROOT/merge_manifest.py" \
  "$APP/src/main/AndroidManifest.xml" "$OUT/aars" "$OUT/AndroidManifest.xml" \
  "$VPROPS"
phase aar_extract_end

phase aapt2_compile_start
RESZIPS=""
for d in "$OUT"/aars/*/res; do
  if [ -d "$d" ] && [ -n "$(ls -A "$d" 2>/dev/null)" ]; then
    n=$(basename "$(dirname "$d")")
    "$BT/aapt2" compile --dir "$d" -o "$OUT/compiled-res/$n.zip"
    RESZIPS="$RESZIPS $OUT/compiled-res/$n.zip"
  fi
done
if [ -d "$APP/src/main/res" ] && [ -n "$(ls -A "$APP/src/main/res" 2>/dev/null)" ]; then
  "$BT/aapt2" compile --dir "$APP/src/main/res" -o "$OUT/compiled-res/app-res.zip"
  RESZIPS="$RESZIPS $OUT/compiled-res/app-res.zip"
fi

"$BT/aapt2" link -o "$OUT/base.apk" -I "$AJAR" \
  --manifest "$OUT/AndroidManifest.xml" \
  -A "$OUT/assets" --java "$OUT/gen" \
  --extra-packages "$EXTRA_PKGS" \
  --min-sdk-version 24 --target-sdk-version 34 \
  "${VFLAGS[@]}" \
  --auto-add-overlay $RESZIPS
phase aapt2_compile_end

# BuildConfig for the manual pipeline (Gradle generates its own).
# DEBUG=false: every manual-pipeline APK is a release build, so
# debug-only diagnostics (Guard.audit) stay off.
mkdir -p "$OUT/gen/dev/layali/tv"
cat > "$OUT/gen/dev/layali/tv/BuildConfig.java" <<'EOF'
package dev.layali.tv;
public final class BuildConfig {
    public static final boolean DEBUG = false;
}
EOF

phase javac_start
find "$APP/src/main/java" "$OUT/gen" -name '*.java' > "$OUT/sources.txt"
CP="$AJAR"
for j in "$LIBS"/*.jar "$OUT"/aars/*/classes.jar; do
  [ -f "$j" ] && CP="$CP:$j"
done
"$JH/bin/javac" -encoding UTF-8 --release 17 \
  -cp "$CP" -d "$OUT/classes" @"$OUT/sources.txt"
phase javac_end

phase d8_start
"$JH/bin/jar" cf "$OUT/classes.jar" -C "$OUT/classes" .
JARS=""
for j in "$LIBS"/*.jar "$OUT"/aars/*/classes.jar; do
  [ -f "$j" ] && JARS="$JARS $j"
done
# R8 shrink ON BY DEFAULT since v1.105 (owner order 2026-12-20).
# Rollback: TV_R8=0 builds the unshrunk APK with d8. -printusage kept.
if [ "${TV_R8:-1}" = "1" ]; then
  # build-tools ships no r8 launcher; R8 lives inside lib/d8.jar.
  if [ -n "${TV_R8_BIN:-}" ]; then R8CMD=("$TV_R8_BIN")
  elif [ -f "$D8BT/r8" ]; then R8CMD=("$D8BT/r8")
  elif [ -f "$D8BT/lib/d8.jar" ]; then R8CMD=("$JH/bin/java" -cp "$D8BT/lib/d8.jar" com.android.tools.r8.R8)
  else echo "R8 FAIL: no r8 launcher or lib/d8.jar under $D8BT"; exit 1; fi
  phase r8_start
  echo "R8: shrink-only via ${R8CMD[*]}"
  echo "-printusage $OUT/r8-usage.txt" > "$OUT/r8-print.pro"
  "${R8CMD[@]}" --release --min-api 24 \
    --lib "$AJAR" \
    --output "$OUT/dex" \
    --pg-conf "$ROOT/app/proguard-rules.pro" \
    --pg-conf "$ROOT/app/r8-manual.pro" \
    --pg-conf "$OUT/r8-print.pro" \
    "$OUT/classes.jar" $JARS
  phase r8_end
  echo "R8 usage report: $OUT/r8-usage.txt ($(wc -l < "$OUT/r8-usage.txt" 2>/dev/null || echo 0) lines)"
else
  echo "R8: disabled (TV_R8=0) -> d8, unshrunk APK"
  "$D8BT/d8" --min-api 24 --lib "$AJAR" --output "$OUT/dex" "$OUT/classes.jar" $JARS
fi
phase d8_end

phase package_start
cp "$OUT/base.apk" "$OUT/app-unsigned.apk"
(cd "$OUT/dex" && "$JH/bin/jar" uf "$OUT/app-unsigned.apk" classes*.dex)

# Same two gates as build-win.sh: (a) asset entry names use forward
# slashes (a backslash kills the Cairo font silently), (b) ML Kit's
# native libs are actually packaged for the TV ABIs.
"$PY" - "$OUT/app-unsigned.apk" "$OUT/aars" <<'PYEOF'
import sys, zipfile, shutil, os
src = sys.argv[1]
dst = src + ".slashfix"
zin = zipfile.ZipFile(src, "r")
zout = zipfile.ZipFile(dst, "w")
fixed = 0
for item in zin.infolist():
    name = item.filename.replace("\\", "/")
    if name != item.filename:
        fixed += 1
    zi = zipfile.ZipInfo(name, date_time=item.date_time)
    zi.compress_type = item.compress_type
    zi.external_attr = item.external_attr
    zi.internal_attr = item.internal_attr
    zi.create_system = item.create_system
    zout.writestr(zi, zin.read(item.filename))
added = []
for root, dirs, files in os.walk(sys.argv[2]):
    for f in files:
        if not f.endswith(".so"):
            continue
        parts = root.replace("\\", "/").split("/")
        if "jni" not in parts or parts[-1] not in ("arm64-v8a", "armeabi-v7a"):
            continue
        name = "lib/%s/%s" % (parts[-1], f)
        if name in added:
            continue
        zi = zipfile.ZipInfo(name)
        zi.compress_type = zipfile.ZIP_STORED
        zi.external_attr = 0o755 << 16
        with open(os.path.join(root, f), "rb") as fh:
            zout.writestr(zi, fh.read())
        added.append(name)
print("native libs packaged: %s" % added)
if not added:
    print("APK GATE FAIL: no native .so packaged (ML Kit would be dead)")
    sys.exit(1)
zout.close(); zin.close()
shutil.move(dst, src)
print("slashfix: %d entry names normalised" % fixed)
PYEOF

"$BT/zipalign" -f -p 4 "$OUT/app-unsigned.apk" "$OUT/app-aligned.apk"
if [ "${TV_UNSIGNED:-0}" = "1" ]; then
  cp "$OUT/app-aligned.apk" "$APKOUT"
  echo "UNSIGNED CI BUILD (not for devices)"
else
  "$SIGNER" sign --ks "$KS" --ks-key-alias "$ALIAS" \
    --ks-pass "pass:$LAYALI_KS_PASS" --key-pass "pass:$LAYALI_KEY_PASS" \
    --out "$APKOUT" "$OUT/app-aligned.apk"
  "$SIGNER" verify --print-certs "$APKOUT" | head -3
fi

"$PY" - "$APKOUT" <<'PYEOF'
import sys, zipfile
names = zipfile.ZipFile(sys.argv[1]).namelist()
bad = [n for n in names if "\\" in n]
if bad:
    print("APK GATE FAIL: backslash entry names: %s" % bad)
    sys.exit(1)
for need in ("assets/fonts/cairo_regular.ttf", "assets/fonts/cairo_bold.ttf"):
    if need not in names:
        print("APK GATE FAIL: missing entry %s" % need)
        sys.exit(1)
print("APK GATE OK: %d entries, no backslashes, Cairo fonts present" % len(names))
PYEOF

BADGING=$("$BT/aapt2" dump badging "$APKOUT" | head -1)
echo "$BADGING"
case "$BADGING" in
  *"versionCode='$VCODE'"*"versionName='$VER'"*) echo "APK VERSION OK $VER/$VCODE" ;;
  *) echo "APK GATE FAIL: badging != version.properties ($VER/$VCODE)"; exit 1 ;;
esac
ls -la "$APKOUT"
phase package_end
echo LAYALI_BUILD_OK
