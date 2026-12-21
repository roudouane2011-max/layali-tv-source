#!/bin/bash
# Layali build gate (stage 1 of the gradual rebuild, 2026-12-21).
# Fail-closed: build-win.sh and build-vm.sh run this BEFORE packaging;
# a red gate produces no deliverable APK. TV_GATE=0 skips it and is
# for local diagnosis only, never for a shipped build.
#
# What runs here automatically:
#   1. pure-Java test suites (tools/run-tests.sh)
#   2. identity scan: no purple/lavender accent hexes in UI code
#   3. Western digits only: no Eastern Arabic numerals in app sources
#   4. RTL: manifest must declare supportsRtl=true
#   5. version: version.properties defines code+name (badging is
#      re-checked against it after packaging in both pipelines)
#   6. screen inventory: every Activity in the manifest has a class
#      file, so a new screen cannot escape the inventory silently
# What cannot run here: rendered screenshots, TV remote gate and
# phone touch sequences need the owner's devices (remote_gate.ps1);
# they stay a delivery step, declared unproven until run there.
set -u
ROOT="$(cd "$(dirname "$0")/.." && pwd)"
cd "$ROOT" || exit 1
fail() { echo "GATE FAIL: $1"; exit 1; }
# Windows Git Bash: python3 is often the Store alias stub; the real
# interpreter is python/py. Pick the first that actually runs.
PY=""
for c in python3 python "py -3"; do
  if $c -c 'import sys' >/dev/null 2>&1; then PY="$c"; break; fi
done
[ -n "$PY" ] || fail "no working python for gate checks"

echo "GATE 1/6 test suites"
bash tools/run-tests.sh --quiet || fail "test suites red"
echo "GATE 1/6 OK"

echo "GATE 2/6 identity scan"
if grep -rniE '0xFF(A855F7|8B5CF6|7C3AED|F3E9FB|EFE6F7)' app/src/main/java >/dev/null; then
  grep -rniE '0xFF(A855F7|8B5CF6|7C3AED|F3E9FB|EFE6F7)' app/src/main/java
  fail "purple/lavender identity hex in UI code"
fi
echo "GATE 2/6 OK"

echo "GATE 3/6 western digits"
$PY - <<'PY' || fail "eastern arabic numerals in app sources"
import os, sys
bad = []
for root, _, files in os.walk('app/src/main'):
    for f in files:
        if not f.endswith(('.java', '.xml', '.kt')):
            continue
        p = os.path.join(root, f)
        # SbPairing normalizes user-typed Eastern numerals to Western:
        # input handling, never display. Sole documented exception.
        if p.endswith('SbPairing.java'):
            continue
        t = open(p, encoding='utf-8', errors='ignore').read()
        for ch in t:
            if '\u0660' <= ch <= '\u0669' or '\u06f0' <= ch <= '\u06f9':
                bad.append(p); break
if bad:
    print('eastern numerals in:', bad); sys.exit(1)
PY
echo "GATE 3/6 OK"

echo "GATE 4/6 RTL"
grep -q 'android:supportsRtl="true"' app/src/main/AndroidManifest.xml \
  || fail "supportsRtl missing from manifest"
echo "GATE 4/6 OK"

echo "GATE 5/6 version source"
grep -q '^versionCode=[0-9]' version.properties || fail "versionCode missing"
grep -q '^versionName=' version.properties || fail "versionName missing"
echo "GATE 5/6 OK"

echo "GATE 6/6 screen inventory"
$PY - <<'PY' || fail "manifest activity without class file"
import re, os, sys
man = open('app/src/main/AndroidManifest.xml', encoding='utf-8').read()
acts = re.findall(r'android:name="\.?([A-Za-z0-9_.]+Activity)"', man)
missing = []
for a in sorted(set(acts)):
    rel = a.replace('.', '/') + '.java'
    kt = a.replace('.', '/') + '.kt'
    base = 'app/src/main/java/dev/layali/tv/'
    if not (os.path.exists(base + rel) or os.path.exists(base + kt)):
        missing.append(a)
print('screens in inventory:', len(set(acts)))
if missing:
    print('missing class files:', missing); sys.exit(1)
PY
echo "GATE 6/6 OK"
echo "LAYALI GATE OK"
