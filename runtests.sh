#!/bin/bash
# Kept so every old habit and doc link keeps working: the gate now lives
# in exactly one place (tools/run-tests.sh) and this file only forwards
# to it. The previous body cd'd into /tmp/layali118, used a JDK under
# $HOME/workspace and ran 17 of the 37 suites — it could not compile.
exec "$(cd "$(dirname "$0")" && pwd)/tools/run-tests.sh" "$@"
