#!/usr/bin/env bash
# The emulator-runner executes each input line separately; keep this test
# and evidence collection in a single shell process.
set -euo pipefail

adb shell wm size "${1:?display size required}"
adb shell wm density 160
adb shell settings put system font_scale "${2:?font scale required}"

cd "$(dirname "${BASH_SOURCE[0]}")/../../apps/tv"
result=0
gradle :app:connectedDebugAndroidTest --stacktrace || result=$?

mkdir -p build/release-ui
for screen in login home series season player; do
  output="build/release-ui/$screen.png"
  if ! adb exec-out run-as com.novarion.velaristv cat "files/release-ui-$screen.png" > "$output" || [[ ! -s "$output" ]]; then
    rm -f "$output"
  fi
done

exit "$result"
