#!/bin/bash
# One cross-platform test gate for the pure-Java suites.
#
# Why: the old entry points had drifted — run_tests.ps1 ran 37 suites from
# a hardcoded C:\Program Files\Java\jdk-21.0.12.1, while runtests.sh cd'd
# into /tmp/layali118, used a JDK under $HOME/workspace, compiled only 35
# sources and ran 17 suites (it could not even compile). Now both shells
# read the SAME two lists:
#
#   test/sources.txt  classes the harness compiles (main sources)
#   test/suites.txt   suites to run, in order
#
# and test/ApiLevelTest.java fails if a pure class is missing from them.
#
# Usage:  tools/run-tests.sh [--quiet]
#   JAVA_HOME=/path/to/jdk17 tools/run-tests.sh
set -u

ROOT="$(cd "$(dirname "$0")/.." && pwd)"
cd "$ROOT" || exit 1

QUIET=0
for arg in "$@"; do
  [ "$arg" = "--quiet" ] && QUIET=1
done

# ---- toolchain -------------------------------------------------------------
if [ -n "${JAVA_HOME:-}" ] && [ -x "$JAVA_HOME/bin/javac" ]; then
  JAVAC="$JAVA_HOME/bin/javac"
elif command -v javac >/dev/null 2>&1; then
  JAVAC="$(command -v javac)"
else
  echo "TEST ENV FAIL: no javac. Install a JDK 17+ or set JAVA_HOME."
  exit 1
fi
JAVA="$(dirname "$JAVAC")/java"
if [ ! -x "$JAVA" ]; then
  echo "TEST ENV FAIL: java not found next to javac ($JAVA)"
  exit 1
fi

emit() { [ "$QUIET" = 1 ] || echo "$@"; }

# ---- compile ---------------------------------------------------------------
OUT="$ROOT/out-test"
rm -rf "$OUT"
mkdir -p "$OUT"

SRCS=()
while IFS= read -r raw; do
  line="${raw%%#*}"
  line="$(printf '%s' "$line" | tr -d '\r' | sed 's/^[[:space:]]*//;s/[[:space:]]*$//')"
  [ -z "$line" ] && continue
  SRCS+=("app/src/main/java/dev/layali/tv/$line.java")
done < test/sources.txt

for t in test/*.java; do SRCS+=("$t"); done
# test/support holds the org.json shim + a no-op Guard, so the gate can
# compile and type-check the JSON client code that Android's framework
# classes otherwise hide from a plain JDK.
while IFS= read -r sup; do SRCS+=("$sup"); done < <(find test/support -name '*.java' | sort)

emit "javac: ${#SRCS[@]} files -> out-test"
if ! "$JAVAC" -encoding UTF-8 --release 17 -d "$OUT" "${SRCS[@]}"; then
  echo "TEST GATE FAIL: compilation"
  exit 1
fi

# ---- run -------------------------------------------------------------------
total=0
failed=0
failed_names=""
while IFS= read -r raw; do
  cls="${raw%%#*}"
  cls="$(printf '%s' "$cls" | tr -d '\r' | sed 's/^[[:space:]]*//;s/[[:space:]]*$//')"
  [ -z "$cls" ] && continue
  total=$((total + 1))
  if [ "$QUIET" = 1 ]; then
    if ! "$JAVA" -cp "$OUT" "dev.layali.tv.$cls" > "$OUT/$cls.log" 2>&1; then
      failed=$((failed + 1)); failed_names="$failed_names $cls"
      echo "--- $cls ---"; cat "$OUT/$cls.log"
    fi
  else
    "$JAVA" -cp "$OUT" "dev.layali.tv.$cls"
    if [ $? -ne 0 ]; then
      failed=$((failed + 1)); failed_names="$failed_names $cls"
    fi
  fi
done < test/suites.txt

if [ "$failed" -ne 0 ]; then
  echo "TEST GATE FAIL ${failed}/${total} failed:$failed_names"
  exit 1
fi
echo "TEST GATE OK ${total}/${total}"
exit 0
