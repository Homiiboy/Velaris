#!/usr/bin/env bash
# The emulator-runner executes each input line separately; keep this test
# and evidence collection in a single shell process.
set -euo pipefail

adb shell wm size "${1:?display size required}"
adb shell wm density 160
adb shell settings put system font_scale "${2:?font scale required}"

cd "$(dirname "${BASH_SOURCE[0]}")/../../apps/tv"
adb shell rm -f /data/local/tmp/velaris-release-ui-*.png
result=0
gradle :app:connectedDebugAndroidTest --stacktrace || result=$?

mkdir -p build/release-ui
for screen in login home series season player; do
  output="build/release-ui/$screen.png"
  # Gradle removes the app after connected tests; screenshots were copied by
  # the instrumentation test to a location retained by the emulator.
  if ! adb pull "/data/local/tmp/velaris-release-ui-$screen.png" "$output" ||
     ! python3 -c 'import sys; sys.exit(0 if open(sys.argv[1],"rb").read(8)==b"\x89PNG\r\n\x1a\n" else 1)' "$output"; then
    rm -f "$output"
    echo "Missing or invalid QA screenshot: $screen" >&2
    if [[ "$result" == 0 ]]; then result=1; fi
  fi
done

exit "$result"
