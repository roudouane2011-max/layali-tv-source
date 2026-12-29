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
#  11. locale-safe clocks: no formatter may take Locale.getDefault(), which
#      renders Arabic-Indic digits on an Arabic device while the SOURCES stay
#      clean, so check 3 cannot see it (live UI audit 2026-12-28, P0-3)
#  12. identity colour tokens: a colour that has a DesignTokens entry must not
#      be re-typed as a literal elsewhere (live UI audit, P1-6)
#  13. one grid column rule: no numeric-literal span count in a layout manager,
#      and the Android-side adapters must delegate to the pure rule
#  14. guard-owned logging: no android.util.Log outside guard/, so a
#      diagnostic survives into breadcrumbs()/report() instead of logcat
#      (live UI audit, P0-1)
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

echo "GATE 1/14 test suites"
bash tools/run-tests.sh --quiet || fail "test suites red"
echo "GATE 1/14 OK"

echo "GATE 2/14 identity scan"
# Audit 2026-12-28: the scan covered app/src/main/java only, so the flavour
# source sets (app/src/direct, app/src/play — where PlotTranslator/MlKitInit
# live) and every colour in res/*.xml escaped both identity checks.
PURPLE='(#|0x)(ff)?(A855F7|8B5CF6|7C3AED|F3E9FB|EFE6F7|A670EB|9578EB|9575EC|7C5CE0)'
if grep -rniE "$PURPLE" app/src --include='*.java' --include='*.kt' --include='*.xml' >/dev/null; then
  grep -rniE "$PURPLE" app/src --include='*.java' --include='*.kt' --include='*.xml'
  fail "purple/lavender identity hex in UI code or resources"
fi
echo "GATE 2/14 OK"

echo "GATE 3/14 western digits"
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
echo "GATE 3/14 OK"

echo "GATE 4/14 RTL"
grep -q 'android:supportsRtl="true"' app/src/main/AndroidManifest.xml \
  || fail "supportsRtl missing from manifest"
echo "GATE 4/14 OK"

echo "GATE 5/14 version source"
grep -q '^versionCode=[0-9]' version.properties || fail "versionCode missing"
grep -q '^versionName=' version.properties || fail "versionName missing"
echo "GATE 5/14 OK"

echo "GATE 6/14 screen inventory"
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
echo "GATE 6/14 OK"

echo "GATE 7/14 version monotonic"
# The in-app updater compares versionCode (UpdatePolicy.isNewer), so a
# duplicated code ships an APK that no installed app can ever see as an
# update. The identity has one SOURCE (check 5) but nothing required it to
# INCREASE past the last shipped identity (v* release tag), and never
# decrease. Equal to parent is fine while preparing that release.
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
    if [ "$CUR" -lt "$PREV" ]; then
      fail "versionCode decreased $PREV -> $CUR"
    elif [ "$CUR" -eq "$PREV" ]; then
      # Equal to parent is normal while a release is being prepared:
      # the bump happens once per SHIPPED build, not per commit (the
      # per-commit rule made CI red on a README commit and would block
      # fixing a compile error before shipping, 2026-12-29). The real
      # duplicate-identity risk is reusing a code that already shipped,
      # marked by a v* release tag: CUR must exceed the newest such
      # tag's versionCode unless HEAD itself carries that tag.
      RELTAG=$(git tag --list 'v*' --sort=-v:refname | head -1)
      if [ -n "$RELTAG" ] && ! git tag --points-at HEAD | grep -qx "$RELTAG"; then
        RELCODE=$(git show "$RELTAG:version.properties" 2>/dev/null | grep '^versionCode=' | cut -d= -f2 | tr -d '[:space:]')
        if [ -n "$RELCODE" ] && [ "$CUR" -le "$RELCODE" ]; then
          echo "versionCode=$CUR does not exceed shipped $RELTAG ($RELCODE)"
          [ "${GATE_ALLOW_SAME_VERSION:-0}" = "1" ] || fail "versionCode reuses a shipped identity"
        else
          echo "versionCode=$CUR, shipped $RELTAG=$RELCODE"
        fi
      else
        echo "versionCode=$CUR unchanged from parent, no shipped v* tag to exceed"
      fi
    else
      echo "versionCode $PREV -> $CUR"
    fi
  else
    echo "version monotonic: skipped (no parseable versionCode in parent)"
  fi
else
  echo "version monotonic: skipped (shallow checkout, no HEAD~1)"
fi
echo "GATE 7/14 OK"

echo "GATE 8/14 server contract"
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
echo "GATE 8/14 OK"

echo "GATE 9/14 play flavour honesty"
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
echo "GATE 9/14 OK"

echo "GATE 10/14 R8 compliance flag"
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
echo "GATE 10/14 OK"
echo "GATE 11/14 locale-safe clocks"
$PY - <<'PY' || fail "locale-dependent clock formatting"
import os, re, sys
# A clock built with Locale.getDefault() prints Arabic-Indic digits on an Arabic
# device (U+0660..U+0669) while the source text stays Western, so gate check 3
# cannot see it. Pin the formatter call instead. Comments are stripped first:
# this repo documents the bug it bans (same trap as check 10).
OPEN = re.compile(r'(new\s+\S*SimpleDateFormat\s*\(|String\.format\s*\(|'
                  r'get(?:Date|Time)Instance\s*\()')
hits = []
for root, _, files in os.walk('app/src'):
    for f in files:
        if not f.endswith(('.java', '.kt')):
            continue
        p = os.path.join(root, f)
        try:
            src = open(p, encoding='utf-8').read()
        except Exception:
            continue
        code = re.sub(r'/\*.*?\*/', '', src, flags=re.S)
        code = re.sub(r'//[^\n]*', '', code)
        for m in re.finditer(r'Locale\.getDefault\(\)', code):
            if OPEN.search(code[max(0, m.start() - 90):m.start()]):
                hits.append('%s:%d' % (p, code.count('\n', 0, m.start()) + 1))
for h in hits:
    print('locale-dependent formatting at', h)
print('clock formatters: %s' % ('FAIL' if hits else 'locale-pinned'))
sys.exit(1 if hits else 0)
PY
echo "GATE 11/14 OK"

echo "GATE 12/14 identity colour tokens"
$PY - <<'PY' || fail "identity colour hardcoded outside the token class"
import os, sys
# Each colour below already has a DesignTokens entry. A second copy of the
# literal is how two pages end up with two shades of the same meaning: the live
# grid and the Home hero badge each had their own "live red" (P1-6). Only the
# token class may spell them out. Both notations are scanned (0x and #), the
# same lesson gate check 2 learned.
TOKENS = {'FFE53935': 'DesignTokens.LIVE',
          'FFFCA5A5': 'DesignTokens.MUTED_ALERT',
          'FF2A2519': 'DesignTokens.DIVIDER'}
ALLOW = os.path.join('dev', 'layali', 'tv', 'design')
hits = []
for root, dirs, files in os.walk('app/src'):
    if ALLOW in root:
        continue
    for f in files:
        if not f.endswith(('.java', '.xml', '.kt')):
            continue
        p = os.path.join(root, f)
        try:
            src = open(p, encoding='utf-8').read().lower()
        except Exception:
            continue
        for hexpart, token in TOKENS.items():
            h = hexpart.lower()
            if ('0x' + h) in src or ('#' + h) in src or ('#' + h[2:]) in src:
                hits.append('%s: %s -> use %s' % (p, h, token))
for x in hits:
    print('colour literal outside the token class:', x)
print('identity colours: %s' % ('FAIL' if hits else 'tokenised'))
sys.exit(1 if hits else 0)
PY
echo "GATE 12/14 OK"

echo "GATE 13/14 one grid column rule"
$PY - <<'PY' || fail "grid column rule duplicated or bypassed"
import re, sys
# The live grid shipped GridLayoutManager(this, 6) for months while every other
# page asked UiAdaptive, because the shared helper imported Android and so could
# never be tested — nothing was watching. Both halves are pinned now: no
# hardcoded span count, and the Android-side adapters must call the pure rule.
def read(rel):
    return open('app/src/main/java/dev/layali/tv/' + rel, encoding='utf-8').read()
live, ua, pc, gc = read('LiveActivity.java'), read('UiAdaptive.java'), \
                   read('PlatformCapabilities.java'), read('GridColumnsPolicy.java')
bad = []
if re.search(r'new GridLayoutManager\s*\([^,)]+,\s*\d', live):
    bad.append('LiveActivity hardcodes a GridLayoutManager span count')
if 'GridColumnsPolicy.columnsForWidth' not in ua:
    bad.append('UiAdaptive.columnsForWidth no longer delegates to the pure rule')
if 'GridColumnsPolicy.columnsForWidth' not in pc:
    bad.append('PlatformCapabilities.posterColumns no longer delegates to it')
if re.search(r'-\s*190\s*\)\s*/\s*96', ua + pc):
    bad.append('the TV column formula was re-typed outside GridColumnsPolicy')
for t in ('TV_MIN', 'TV_MAX', 'TV_RESERVE_DP', 'TV_COL_DP'):
    if t not in gc:
        bad.append('GridColumnsPolicy lost its named constant ' + t)
for b in bad:
    print('column rule:', b)
sys.exit(1 if bad else 0)
PY
echo "GATE 13/14 OK"

echo "GATE 14/14 guard-owned logging"
$PY - <<'PY' || fail "raw android.util.Log outside guard"
import os, re, sys
# Guard.crumb/log/count is this project's diagnostic channel: it is redacted and
# it reaches breadcrumbs()/report(), which is the only thing available when the
# owner reports a fault on a TV two rooms away. A bare Log.i only exists in
# logcat, so it is invisible forensics (live UI audit 2026-12-28).
GUARD_DIR = os.path.join('dev', 'layali', 'tv', 'guard')
RAW = re.compile(r'\bLog\s*\.\s*[dweiv]\s*\(')
hits = []
for root, _, files in os.walk('app/src'):
    if GUARD_DIR in root:
        continue
    for f in files:
        if not f.endswith(('.java', '.kt')):
            continue
        p = os.path.join(root, f)
        try:
            src = open(p, encoding='utf-8').read()
        except Exception:
            continue
        src = re.sub(r'//[^\n]*', '', src)      # comments may name the ban
        src = re.sub(r'/\*.*?\*/', '', src, flags=re.S)
        for m in RAW.finditer(src):
            hits.append('%s:%d' % (p, src.count('\n', 0, m.start()) + 1))
for h in hits:
    print('raw logging outside guard at', h)
print('logging: %s' % ('FAIL' if hits else 'guard-owned'))
sys.exit(1 if hits else 0)
PY
echo "GATE 14/14 OK"

echo "LAYALI GATE OK"
