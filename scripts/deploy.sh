#!/usr/bin/env bash
# Test, build, install and start the app on your own TV. Add --skip-tests for a quicker push.
#
# The TV's address is read from HEARTH_TV or from local.properties, which git ignores:
#   tv.address=<ip of the TV>:5555
set -euo pipefail
cd "$(dirname "$0")/.."

fail() { echo "deploy: $*" >&2; exit 1; }
prop() { [ ! -f local.properties ] || sed -n "s/^$1=//p" local.properties | tail -n 1 | tr -d '\r'; }

tasks=(testDebugUnitTest assembleDebug)
case "${1-}" in
  "") ;;
  --skip-tests) tasks=(assembleDebug) ;;
  *) fail "usage: scripts/deploy.sh [--skip-tests]" ;;
esac

tv=${HEARTH_TV:-$(prop tv.address)}
[ -n "$tv" ] || fail "no TV address. Add tv.address=<ip>:5555 to local.properties, or set HEARTH_TV."
[[ $tv == *:* ]] || tv=$tv:5555

sdk=$(prop sdk.dir)
sdk=${sdk:-${ANDROID_HOME:-}}
adb=$sdk/platform-tools/adb
[ -x "$adb" ] || adb=$(command -v adb) || fail "adb not found. Set sdk.dir in local.properties."

# Without JAVA_HOME or java on the PATH, use a JDK that an IDE has downloaded.
if [ -z "${JAVA_HOME:-}" ] && ! command -v java >/dev/null; then
  for jdk in "$HOME"/.jdks/*; do
    [ ! -x "$jdk/bin/java" ] || export JAVA_HOME=$jdk
  done
fi

./gradlew "${tasks[@]}"

state() { "$adb" -s "$tv" get-state 2>&1 || true; }
"$adb" connect "$tv" || true
if [[ $(state) == *unauthorized* ]]; then
  echo "Accept the debugging question on the TV (tick \"Always allow\"). Waiting up to a minute..."
  for _ in {1..30}; do
    [[ $(state) == *unauthorized* ]] || break
    sleep 2
  done
fi
[ "$(state)" = device ] || fail "no connection to the TV: $(state)"

"$adb" -s "$tv" install -r app/build/outputs/apk/debug/app-debug.apk
"$adb" -s "$tv" shell am start -n io.github.huleboer.hearth/.MainActivity
echo "Ambience for Spotify is installed and started on the TV."
