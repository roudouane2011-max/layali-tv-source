#!/bin/bash
# Layali build gate (stage 1 of the gradual rebuild, 2026-12-21).
# Fail-closed: app/build.gradle wires this into every assemble*/bundle*
# task as :app:layaliGate, so a red gate produces no deliverable APK from
# the Gradle route (the shipping route since v1.107). The retired manual
# pipelines (build-win.sh / build-vm.sh) also call it before packaging.
# TV_GATE=0 skips it and is for local diagnosis only, never for a shipped
# build.
#
# What runs here automatically:
#   1. pure-Java test suites (tools/run-tests.sh)
#   2. identity scan: no purple/lavender accent hexes in UI code
#   3. Western digits only: no Eastern Arabic numerals in app sources
#   4. RTL: manifest must declare supportsRtl=true
#   5. version: version.properties defines code+name (badging is
#      re-checked against it after packaging in both pipelines)
#   6. screen inventory: every Activity/Receiver/Provider in the manifest
#      has a class file, so a new component cannot escape the inventory
#      silently
#   7. version monotonicity: versionCode must increase (audit 2026-12-28)
#   8. server contract: every Supabase table/RPC the client calls has DDL
#      committed under supabase/ (audit item 2)
#   9. Play flavour honesty: nothing that contradicts "user sources only,
#      no self-update, no REQUEST_INSTALL_PACKAGES" is reachable when
#      BuildConfig.PLAY is true (audit item 1)
#  10. R8 policy: the compliance flag is a compile-time constant, not a
#      reflective read that can fail open (audit item 1)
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

echo "GATE 1/10 test suites"
bash tools/run-tests.sh --quiet || fail "test suites red"
echo "GATE 1/10 OK"

echo "GATE 2/10 identity scan"
# Audit 2026-12-28: the scan covered app/src/main/java only, so the flavour
# source sets (app/src/direct, app/src/play — where PlotTranslator/MlKitInit
# live) and every colour in res/*.xml escaped both identity checks.
PURPLE='(#|0x)(ff)?(A855F7|8B5CF6|7C3AED|F3E9FB|EFE6F7|A670EB|9578EB|9575EC|7C5CE0)'
if grep -rniE "$PURPLE" app/src --include='*.java' --include='*.kt' --include='*.xml' >/dev/null; then
  grep -rniE "$PURPLE" app/src --include='*.java' --include='*.kt' --include='*.xml'
  fail "purple/lavender identity hex in UI code or resources"
fi
echo "GATE 2/10 OK"

echo "GATE 3/10 western digits"
$PY - <<'PY' || fail "eastern arabic numerals in app sources"
import os, sys
bad = []
# Audit 2026-12-28: was app/src/main only — a digit in app/src/direct or
# app/src/play (both compiled into a shipping APK) passed the gate silently.
for base in ('app/src',):
    for root, _, files in os.walk(base):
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
echo "GATE 3/10 OK"

echo "GATE 4/10 RTL"
grep -q 'android:supportsRtl="true"' app/src/main/AndroidManifest.xml \
  || fail "supportsRtl missing from manifest"
echo "GATE 4/10 OK"

echo "GATE 5/10 version source"
grep -q '^versionCode=[0-9]' version.properties || fail "versionCode missing"
grep -q '^versionName=' version.properties || fail "versionName missing"
echo "GATE 5/10 OK"

echo "GATE 6/10 screen inventory"
$PY - <<'PY' || fail "manifest component without class file"
import re, os, sys
man = open('app/src/main/AndroidManifest.xml', encoding='utf-8').read()
base = 'app/src/main/java/dev/layali/tv/'

def exists(name):
    for ext in ('.java', '.kt'):
        for root in ('app/src/main/java/dev/layali/tv/',
                     'app/src/direct/java/dev/layali/tv/',
                     'app/src/play/java/dev/layali/tv/'):
            if os.path.exists(root + name.replace('.', '/') + ext):
                return True
    return False

missing = []
# Activities: the historical rule.
acts = re.findall(r'android:name="\.?([A-Za-z0-9_.]+Activity)"', man)
for a in sorted(set(acts)):
    if not exists(a):
        missing.append(a)
# Receivers and services were NOT covered before, so a new BOOT receiver or
# a mis-named reminder receiver passed the gate silently. Library components
# (android:name containing a dot, i.e. fully qualified) are skipped: they are
# merged from AARs, not ours.
local = re.findall(r'<(?:receiver|service)\b[^>]*android:name="\.([A-Za-z0-9_]+)"', man)
for c in sorted(set(local)):
    if not exists(c):
        missing.append(c)
print('screens in inventory:', len(set(acts)))
print('app receivers/services in inventory:', len(set(local)))
if missing:
    print('missing class files:', missing); sys.exit(1)
PY
echo "GATE 6/10 OK"

echo "GATE 7/10 version monotonic"
# The in-app updater compares versionCode (UpdatePolicy.isNewer), so a
# duplicated code ships an APK that no installed app can ever see as an
# update. The identity has one SOURCE (check 5) but nothing required it to
# INCREASE — two branches could both set 138 and both pass the old gate.
# Skipped on a shallow checkout (CI's actions/checkout default fetch-depth
# is 1), where there is no parent commit to compare against; push a branch
# with full history, or run this locally, to get the check.
if git rev-parse -q --verify 'HEAD~1^{commit}' >/dev/null 2>&1; then
  PREV=$($PY - <<'PY' || true
import subprocess, sys
try:
    t = subprocess.run(['git','show','HEAD~1:version.properties'],
                       capture_output=True, text=True, check=True).stdout
except Exception:
    sys.exit(0)
for line in t.splitlines():
    line = line.strip()
    if line.startswith('versionCode='):
        try: print(int(line.split('=',1)[1].strip()))
        except Exception: pass
PY
)
  CUR=$(grep '^versionCode=' version.properties | cut -d= -f2 | tr -d '[:space:]')
  if [ -n "$PREV" ] && [ -n "$CUR" ]; then
    if [ "$CUR" -le "$PREV" ]; then
      echo "versionCode=$CUR is not greater than parent commit's $PREV"
      echo "bump version.properties, or set GATE_ALLOW_SAME_VERSION=1 for a"
      echo "deliberate re-build of the same identity (never for a shipped APK)"
      [ "${GATE_ALLOW_SAME_VERSION:-0}" = "1" ] || fail "versionCode did not increase"
    else
      echo "versionCode $PREV -> $CUR"
    fi
  else
    echo "version monotonic: skipped (no parseable versionCode in parent)"
  fi
else
  echo "version monotonic: skipped (shallow checkout, no HEAD~1)"
fi
echo "GATE 7/10 OK"

echo "GATE 8/10 server contract"
$PY - <<'PY' || fail "supabase table/RPC without committed DDL"
import re, sys, glob
# Harvest every REST/RPC surface the client actually calls, so the list can
# never drift from the code. Only our own layali* objects are checked; auth/*
# endpoints are Supabase-managed and have no DDL of ours.
called = set()
for f in glob.glob('app/src/main/java/dev/layali/tv/*.java'):
    t = open(f, encoding='utf-8', errors='ignore').read()
    for m in re.finditer(r'"/rest/v1/(?:rpc/)?(layali[a-z0-9_]*)', t):
        called.add(m.group(1))
ddl = ''
for f in glob.glob('supabase/*.sql'):
    ddl += open(f, encoding='utf-8', errors='ignore').read().lower()
# An object is covered when a committed migration creates it OR names it in
# a grant/policy/delete — the layali-account-keys precedent.
missing = [n for n in sorted(called) if n.lower() not in ddl]
print('layali server surfaces called by the app:', len(called))
print('covered by committed DDL:', len(called) - len(missing))
if missing:
    print('no DDL committed for:', missing)
    print('add it under supabase/ (see layali-supabase-schema.sql)')
    sys.exit(1)
PY
echo "GATE 8/10 OK"

echo "GATE 9/10 play flavour honesty"
$PY - <<'PY' || fail "play flavour contradicts 'user sources only'"
import re, sys
main = open('app/src/main/AndroidManifest.xml', encoding='utf-8').read()
play = open('app/src/play/AndroidManifest.xml', encoding='utf-8').read()
store = open('app/src/play/res/values/strings.xml', encoding='utf-8',
             errors='ignore').read() if __import__('os').path.exists(
             'app/src/play/res/values/strings.xml') else ''
bad = []
# 9a — self-update installer permission must be stripped for play.
if 'REQUEST_INSTALL_PACKAGES' not in play or 'tools:node="remove"' not in play:
    bad.append('play manifest does not remove REQUEST_INSTALL_PACKAGES')
# 9b — the built-in free catalogue must be forced off for play.
ss = open('app/src/main/java/dev/layali/tv/StoreSettings.java',
          encoding='utf-8').read()
m = re.search(r'freeCatalogOn\(\)\s*\{(.*?)\n    \}', ss, re.S)
if not m or '!Distribution.PLAY' not in m.group(1):
    bad.append('StoreSettings.freeCatalogOn is not gated on !Distribution.PLAY')
# 9c — the source form must not offer ready-made iptv-org playlists in play.
sf = open('app/src/main/java/dev/layali/tv/SourceFormView.java',
          encoding='utf-8').read()
if 'iptv-org' in sf and 'addPreset' in sf:
    if not re.search(r'if\s*\(\s*!Distribution\.PLAY\s*\)', sf):
        bad.append('SourceFormView iptv-org presets are not gated on !Distribution.PLAY')
# 9d — ML Kit (a directImplementation dependency) must stay out of play.
bg = open('app/build.gradle', encoding='utf-8').read()
if re.search(r'^\s*implementation\s+.\S*mlkit', bg, re.M):
    bad.append('ML Kit is an all-flavour dependency; must be directImplementation only')
for b in bad:
    print('play violation:', b)
sys.exit(1 if bad else 0)
PY
echo "GATE 9/10 OK"

echo "GATE 10/10 R8 compliance flag"
$PY - <<'PY' || fail "Play flag can fail open"
import re, sys
src = open('app/src/main/java/dev/layali/tv/Distribution.java',
           encoding='utf-8').read()
# Strip comments before inspecting: the file documents the old reflective
# read in prose, and a naive scan would flag its own fix note.
code = re.sub(r'/\*.*?\*/', '', src, flags=re.S)
code = re.sub(r'//[^\n]*', '', code)
bad = []
# The compliance gate must be a compile-time constant read, not a reflective
# lookup whose catch-all silently re-enables Play-forbidden features.
if re.search(r'Class\.forName|getField\s*\(|getDeclaredField', code):
    bad.append('Distribution still reads BuildConfig reflectively')
if not re.search(r'PLAY\s*=\s*BuildConfig\.PLAY', code):
    bad.append('Distribution.PLAY is not a direct BuildConfig.PLAY constant')
if re.search(r'catch\s*\(\s*Throwable', code):
    bad.append('Distribution swallows a Throwable around the flavour flag')
# Belt and braces: the Gradle release build's own rule file must keep
# BuildConfig (it used to live only in the manual-pipeline file).
pr = open('app/proguard-rules.pro', encoding='utf-8').read()
if not re.search(r'-keep\s+class\s+dev\.layali\.tv\.BuildConfig', pr):
    bad.append('app/proguard-rules.pro does not keep dev.layali.tv.BuildConfig')
for b in bad:
    print('r8 risk:', b)
sys.exit(1 if bad else 0)
PY
echo "GATE 10/10 OK"
echo "LAYALI GATE OK"
