#!/bin/bash
# VM unsigned build mirroring build-win.sh pipeline (PC build dies at AAR extract via SSH).
# Signing happens on the PC with the key in D:\App\layali-keys.
# Supabase is the sole account/sync path (v1.14).
set -e
ROOT=$HOME/workspace/layali-v114
SDK=$HOME/workspace/tools/android-sdk
BT=$SDK/build-tools/34.0.0
D8BT=$SDK/build-tools/35.0.0
AJAR=$SDK/platforms/android-34/android.jar
JH=$HOME/workspace/tools/jdk17
export PATH="$JH/bin:$PATH"
APP=$ROOT/appvm
LIBS=$HOME/workspace/layali-syncfix/libs
OUT=$ROOT/outvm
rm -rf "$OUT" "$APP"
mkdir -p "$APP/src/main" "$OUT/aars" "$OUT/gen" "$OUT/classes" "$OUT/dex" "$OUT/assets" "$OUT/compiled-res"
cp -r "$ROOT/src/main/." "$APP/src/main/"
chmod -R u+rwX "$APP"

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

EXTRA_PKGS=$(for m in "$OUT"/aars/*/AndroidManifest.xml; do
  grep -o 'package="[^"]*"' "$m" | head -1 | sed 's/package="//; s/"//'
done | sort -u | paste -sd: -)
echo "extra-packages: $EXTRA_PKGS"

python3 "$ROOT/merge_manifest.py" "$APP/src/main/AndroidManifest.xml" "$OUT/aars" "$OUT/AndroidManifest.xml"

RESZIPS=""
for d in "$OUT"/aars/*/res; do
  if [ -d "$d" ] && [ -n "$(ls -A "$d" 2>/dev/null)" ]; then
    n=$(basename "$(dirname "$d")")
    "$BT/aapt2" compile --dir "$d" -o "$OUT/compiled-res/$n.zip"
    RESZIPS="$RESZIPS $OUT/compiled-res/$n.zip"
  fi
done
"$BT/aapt2" compile --dir "$APP/src/main/res" -o "$OUT/compiled-res/app-res.zip"
RESZIPS="$RESZIPS $OUT/compiled-res/app-res.zip"

"$BT/aapt2" link -o "$OUT/base.apk" -I "$AJAR" \
  --manifest "$OUT/AndroidManifest.xml" \
  -A "$OUT/assets" --java "$OUT/gen" \
  --extra-packages "$EXTRA_PKGS" \
  --min-sdk-version 24 --target-sdk-version 34 \
  --auto-add-overlay $RESZIPS

mkdir -p "$OUT/gen/dev/layali/tv"
cat > "$OUT/gen/dev/layali/tv/BuildConfig.java" <<'EOF'
package dev.layali.tv;
public final class BuildConfig {
    public static final boolean DEBUG = false;
}
EOF
echo "BuildConfig written"

find "$APP/src/main/java" "$OUT/gen" -name '*.java' > "$OUT/sources.txt"
javac -encoding UTF-8 --release 17 -cp "$AJAR$CP" -d "$OUT/classes" @"$OUT/sources.txt"
echo "javac ok"

jar cf "$OUT/classes.jar" -C "$OUT/classes" .
JARS=""
for j in "$LIBS"/*.jar "$OUT"/aars/*/classes.jar; do
  [ -f "$j" ] && JARS="$JARS $j"
done
"$D8BT/d8" --min-api 24 --lib "$AJAR" --output "$OUT/dex" "$OUT/classes.jar" $JARS
echo "d8 ok"

cp "$OUT/base.apk" "$OUT/app-unsigned.apk"
cd "$OUT/dex" && jar uf "$OUT/app-unsigned.apk" classes*.dex && cd "$ROOT"
"$BT/zipalign" -f 4 "$OUT/app-unsigned.apk" "$OUT/app-aligned.apk"
python3 - "$OUT/app-aligned.apk" <<'PYEOF'
import sys, zipfile
names = zipfile.ZipFile(sys.argv[1]).namelist()
bad = [n for n in names if "\\" in n]
assert not bad, bad
for need in ("assets/fonts/cairo_regular.ttf", "assets/fonts/cairo_bold.ttf"):
    assert need in names, need
print("APK GATE OK: %d entries" % len(names))
PYEOF
ls -la "$OUT/app-aligned.apk"
echo VM_UNSIGNED_OK
