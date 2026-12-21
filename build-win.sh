#!/bin/bash
# PC (Windows / Git Bash) port of build.sh â€” see BUILD-WIN-NOTES.md for the diff list.
# Same pipeline: extract AARs -> merge manifests -> aapt2 compile+link ->
# javac -> d8 -> sign. Paths parameterised via env, defaults = this PC.
set -e
SDK="${TV_SDK:-/c/Users/admin/AppData/Local/Android/Sdk}"
BT="${TV_BT:-$SDK/build-tools/34.0.0}"
AJAR="${TV_AJAR:-$SDK/platforms/android-34/android.jar}"
JH="${TV_JH:-/c/Program Files/Java/jdk-21.0.12.1}"
export PATH="$JH/bin:$PATH"
ROOT="${TV_ROOT:-$(cd "$(dirname "$0")" && pwd)}"
APP=$ROOT/app
LIBS=$ROOT/libs
OUT=$ROOT/out
# Phase 0: signing identity lives OUTSIDE the project (../layali-keys/).
KEYDIR="${LAYALI_KEYDIR:-$ROOT/../layali-keys}"
KS="${LAYALI_KS:-$KEYDIR/layali-release.keystore}"
SIGNPROPS="$KEYDIR/signing.properties"
if [ -z "$LAYALI_KS_PASS" ] && [ -f "$SIGNPROPS" ]; then
  LAYALI_KS_PASS=$(sed -n 's/^storePassword=//p' "$SIGNPROPS" | tr -d '\r')
  LAYALI_KEY_PASS=$(sed -n 's/^keyPassword=//p' "$SIGNPROPS" | tr -d '\r')
fi
if [ -z "$LAYALI_KS_PASS" ] || [ -z "$LAYALI_KEY_PASS" ]; then
  echo "SIGNING FAIL: set LAYALI_KS_PASS/LAYALI_KEY_PASS or create $SIGNPROPS (outside project, never commit)"
  exit 1
fi
# Identity: version.properties is the ONE source (shared with app/build.gradle).
VPROPS="$ROOT/version.properties"
VER=$(sed -n 's/^versionName=//p' "$VPROPS" 2>/dev/null | tr -d '\r' | head -1)
VCODE=$(sed -n 's/^versionCode=//p' "$VPROPS" 2>/dev/null | tr -d '\r' | head -1)
if [ -z "$VER" ] || [ -z "$VCODE" ]; then
  echo "VERSION FAIL: $VPROPS must define versionCode and versionName"
  exit 1
fi
VFLAGS="--version-code $VCODE --version-name $VER"
APKOUT="${TV_APKOUT:-$OUT/layali-tv-v${VER:-unknown}.apk}"
PY="${TV_PY:-python}"

phase() { echo "PHASE $1 $(date +%s)"; }
# Stage-1 gate (gradual rebuild): fail-closed before packaging.
# TV_GATE=0 is local diagnosis only, never a shipped build.
if [ "${TV_GATE:-1}" = "1" ]; then
  bash "$ROOT/tools/gate.sh" || { echo "BUILD ABORTED: gate red, no APK produced"; exit 1; }
else
  echo "WARNING: TV_GATE=0 - gate skipped, this APK is NOT deliverable"
fi


# Fail early and clearly when this machine is not the owner's: every path
# above is overridable (TV_SDK / TV_BT / TV_AJAR / TV_JH / TV_ROOT).
for need in "$AJAR" "$BT/aapt2.exe" "$BT/zipalign.exe" "$BT/apksigner.bat" "$JH/bin/javac"; do
  if [ ! -e "$need" ]; then
    echo "BUILD ENV FAIL: missing $need"
    echo "  set TV_SDK / TV_BT / TV_AJAR / TV_JH (see docs/BUILD.md)"
    exit 1
  fi
done

phase aar_extract_start
for i in 1 2 3 4 5 6 7 8 9 10 11 12 13 14 15; do
  # Retry a locked folder (Antivirus / lingering handle) instead of aborting the
  # build: a guarded rm keeps `set -e` from treating a busy file as a hard failure.
  if rm -rf "$OUT" 2>/dev/null; then break; fi
  sleep 2
done
mkdir -p "$OUT/aars" "$OUT/gen" "$OUT/classes" "$OUT/dex" "$OUT/assets" "$OUT/compiled-res"
if [ ! -f "$KS" ]; then
  echo "SIGNING FAIL: keystore not found at $KS - refusing to silently generate a new identity"
  exit 1
fi

# 1) Extract every AAR; collect jars, assets, library packages
for f in "$LIBS"/*.aar; do
  n=$(basename "$f" .aar)
  mkdir -p "$OUT/aars/$n"
  unzip -qo "$f" -d "$OUT/aars/$n"
done
CP=""
for j in "$LIBS"/*.jar "$OUT"/aars/*/classes.jar; do
  [ -f "$j" ] && CP="$CP:$j"
done
for d in "$OUT"/aars/*/assets; do
  [ -d "$d" ] && cp -r "$d"/. "$OUT/assets/" 2>/dev/null || true
done
cp -r "$APP/src/main/assets/." "$OUT/assets/" 2>/dev/null || true

# library package names for --extra-packages (R class generation)
EXTRA_PKGS=$(for m in "$OUT"/aars/*/AndroidManifest.xml; do
  grep -o 'package="[^"]*"' "$m" | head -1 | sed 's/package="//; s/"//'
done | sort -u | paste -sd: -)
echo "extra-packages: $EXTRA_PKGS"

# 2) Merge manifests
"$PY" "$ROOT/merge_manifest.py" \
  "$APP/src/main/AndroidManifest.xml" "$OUT/aars" "$OUT/AndroidManifest.xml" \
  "$VPROPS"
phase aar_extract_end

# 3) Compile library + app resources
phase aapt2_compile_start
RESZIPS=""
for d in "$OUT"/aars/*/res; do
  if [ -d "$d" ] && [ -n "$(ls -A "$d" 2>/dev/null)" ]; then
    n=$(basename "$(dirname "$d")")
    "$BT/aapt2.exe" compile --dir "$d" -o "$OUT/compiled-res/$n.zip"
    RESZIPS="$RESZIPS $OUT/compiled-res/$n.zip"
  fi
done
if [ -d "$APP/src/main/res" ] && [ -n "$(ls -A "$APP/src/main/res" 2>/dev/null)" ]; then
  "$BT/aapt2.exe" compile --dir "$APP/src/main/res" -o "$OUT/compiled-res/app-res.zip"
  RESZIPS="$RESZIPS $OUT/compiled-res/app-res.zip"
fi

# 4) Link
"$BT/aapt2.exe" link -o "$OUT/base.apk" -I "$AJAR" \
  --manifest "$OUT/AndroidManifest.xml" \
  -A "$OUT/assets" --java "$OUT/gen" \
  --extra-packages "$EXTRA_PKGS" \
  --min-sdk-version 24 --target-sdk-version 34 \
  $VFLAGS \
  --auto-add-overlay $RESZIPS
phase aapt2_compile_end

# BuildConfig for the manual pipeline (Gradle generates its own).
# DEBUG=false: every manual-pipeline APK is a release build, so
# on-screen debug-only diagnostics (Guard.audit) stay off.
mkdir -p "$OUT/gen/dev/layali/tv"
cat > "$OUT/gen/dev/layali/tv/BuildConfig.java" <<'EOF'
package dev.layali.tv;
public final class BuildConfig {
    public static final boolean DEBUG = false;
}
EOF
echo "BuildConfig written"

# 5) Compile app code (+ generated R). Argfile converted to Windows paths
# (JDK 21 on Windows does not understand MSYS /d/... paths inside @files).
phase javac_start
find "$APP/src/main/java" "$OUT/gen" -name '*.java' > "$OUT/sources-unix.txt"
for i in 1 2 3 4 5 6 7 8 9 10; do cygpath -w -f "$OUT/sources-unix.txt" > "$OUT/sources.txt" && break; sleep 1; done
# CP is a colon-joined POSIX path list -> one cygpath -wp converts it to a
# semicolon-joined Windows list.
WCP=$(cygpath -wp "$AJAR$CP")
"$JH/bin/javac" -encoding UTF-8 --release 17 \
  -cp "$WCP" -d "$(cygpath -w "$OUT/classes")" @"$(cygpath -w "$OUT/sources.txt")"
phase javac_end

# 6) Dex everything. Windows cmd line length forbids passing every .class
# file to d8.bat, so classes are jarred first (d8 accepts jar input; the
# resulting dex content is equivalent). Library jars are passed as a
# Windows path list.
phase d8_start
"$JH/bin/jar" cf "$(cygpath -w "$OUT/classes.jar")" -C "$(cygpath -w "$OUT/classes")" .
JARS=""
for j in "$LIBS"/*.jar "$OUT"/aars/*/classes.jar; do
  [ -f "$j" ] && JARS="$JARS $j"
done
WJARS=""
for j in $JARS; do WJARS="$WJARS $(cygpath -w "$j")"; done
D8BT="${TV_D8_BT:-/c/Users/admin/AppData/Local/Android/Sdk/build-tools/35.0.0}"
# R8 shrink is ON BY DEFAULT since v1.105 (owner order 2026-12-20,
# after the stage-4 experimental TV proof). Rollback: TV_R8=0 builds
# the unshrunk d8 APK. The -printusage report is kept in out/.
if [ "${TV_R8:-1}" = "1" ]; then
  # build-tools ships no r8.bat; R8 lives inside lib/d8.jar (same
  # fallback as build-vm.sh). TV_R8_BIN overrides when set.
  if [ -n "${TV_R8_BIN:-}" ]; then R8CMD=("$TV_R8_BIN")
  elif [ -f "$D8BT/r8.bat" ]; then R8CMD=("$D8BT/r8.bat")
  elif [ -f "$D8BT/lib/d8.jar" ]; then
    R8CMD=("$JH/bin/java" -cp "$(cygpath -w "$D8BT/lib/d8.jar")" com.android.tools.r8.R8)
  else
    echo "R8 FAIL: no r8.bat or lib/d8.jar under $D8BT"
    echo "  set TV_R8_BIN or build unshrunk with TV_R8=0"
    exit 1
  fi
  phase r8_start
  echo "R8: shrink-only via ${R8CMD[*]}"
  echo "-printusage $(cygpath -w "$OUT/r8-usage.txt")" > "$OUT/r8-print.pro"
  "${R8CMD[@]}" --release --min-api 24 \
    --lib "$(cygpath -w "$AJAR")" \
    --output "$(cygpath -w "$OUT/dex")" \
    --pg-conf "$(cygpath -w "$ROOT/app/proguard-rules.pro")" \
    --pg-conf "$(cygpath -w "$ROOT/app/r8-manual.pro")" \
    --pg-conf "$(cygpath -w "$OUT/r8-print.pro")" \
    "$(cygpath -w "$OUT/classes.jar")" $WJARS
  phase r8_end
else
  echo "R8: off (TV_R8=0 rollback) -> d8, unshrunk APK"
  "$D8BT/d8.bat" --min-api 24 --lib "$(cygpath -w "$AJAR")" --output "$(cygpath -w "$OUT/dex")" \
    "$(cygpath -w "$OUT/classes.jar")" $WJARS
fi
phase d8_end

# 7) Package, align, sign
phase package_start
cp "$OUT/base.apk" "$OUT/app-unsigned.apk"
cd "$OUT/dex" && "$JH/bin/jar" uf "$(cygpath -w "$OUT/app-unsigned.apk")" classes*.dex && cd "$ROOT"

# v3.11 (item 7a): Windows aapt2 writes ASSET entry names with the OS
# separator (assets/fonts\cairo_bold.ttf) — Android's AssetManager
# cannot resolve those names, so the Cairo font silently failed to
# load in every station build (v3.9/v3.10). Normalise ALL entry
# names to forward slashes before align+sign (the VM pipeline's
# entries are correct by construction; this makes the station's
# identical). Compression type per entry is preserved, so
# resources.arsc stays STORED and zipalign re-aligns it below.
"$PY" - "$(cygpath -w "$OUT/app-unsigned.apk")" "$(cygpath -w "$OUT/aars")" <<'PYEOF'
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
# Package native libraries (ML Kit translate) for ARM TV/phone ABIs;
# jni/*.so was silently dropped before, disabling plot translation.
added = []
if len(sys.argv) > 2:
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
"$BT/zipalign.exe" -f -p 4 "$(cygpath -w "$OUT/app-unsigned.apk")" "$(cygpath -w "$OUT/app-aligned.apk")"
"$BT/apksigner.bat" sign --ks "$(cygpath -w "$KS")" --ks-pass "pass:$LAYALI_KS_PASS" --key-pass "pass:$LAYALI_KEY_PASS" \
  --out "$(cygpath -w "$APKOUT")" "$(cygpath -w "$OUT/app-aligned.apk")"
"$BT/apksigner.bat" verify --print-certs "$(cygpath -w "$APKOUT")" | head -3
# v3.11 (item 7b) HARD GATE: fail the build if any APK entry name
# contains a backslash, or if the Cairo fonts are not present under
# their forward-slash names. (set -e turns a gate failure into a
# failed build — this defect class must never ship silently again.)
"$PY" - "$(cygpath -w "$APKOUT")" <<'PYEOF'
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
# Hard gate: the shipped APK identity must equal version.properties.
BADGING=$("$BT/aapt2.exe" dump badging "$(cygpath -w "$APKOUT")" | head -1)
echo "$BADGING"
case "$BADGING" in
  *"versionCode='$VCODE'"*"versionName='$VER'"*) echo "APK VERSION OK $VER/$VCODE" ;;
  *) echo "APK GATE FAIL: badging != version.properties ($VER/$VCODE)"; exit 1 ;;
esac
ls -la "$APKOUT"
phase package_end
echo LAYALI_BUILD_OK
