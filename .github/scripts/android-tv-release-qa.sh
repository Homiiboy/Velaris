#!/usr/bin/env bash
# The emulator-runner executes each input line separately; keep this test
# and evidence collection in a single shell process.
set -euo pipefail

adb shell wm size "${1:?display size required}"
adb shell wm density 160
adb shell settings put system font_scale "${2:?font scale required}"
# Suppress only the phone emulator's one-time Android full-screen tutorial.
# Its system window intercepted D-pad input and overlaid the TV screenshots.
adb shell settings put secure immersive_mode_confirmations confirmed
adb shell settings put system screen_off_timeout 1800000
test "$(adb shell settings get secure immersive_mode_confirmations | tr -d '\r')" = confirmed

cd "$(dirname "${BASH_SOURCE[0]}")/../../apps/tv"
adb shell rm -f /data/local/tmp/velaris-release-ui-*.png /data/local/tmp/velaris-ui-audit.txt
result=0
gradle :app:connectedDebugAndroidTest --stacktrace || result=$?

mkdir -p build/release-ui
# Name the failed tests and their reason in the log, not only in the artifact.
python3 - <<'PY'
import glob
import re
import xml.etree.ElementTree as ET
# What the player and the activity did, enough to explain a rare failure.
relevant = re.compile(r"Velaris|PlayerActivity|ExoPlayer|PlaybackException|MediaCodecVideoRenderer|CodecException|Caused by|FATAL|ANR in")
for path in glob.glob("app/build/outputs/androidTest-results/**/*.xml", recursive=True):
    for case in ET.parse(path).iter("testcase"):
        for failure in case.findall("failure"):
            print("FAILED TEST", case.get("classname"), case.get("name"))
            print("\n".join((failure.text or "").splitlines()[:25]))
            pattern = f"app/build/outputs/androidTest-results/**/logcat-{case.get('classname')}-{case.get('name')}.txt"
            logs = glob.glob(pattern, recursive=True)
            if not logs:
                print("No device log found for this test")
            for log in logs:
                with open(log, errors="replace") as lines:
                    print("DEVICE LOG", log)
                    print("\n".join([line.rstrip()[:300] for line in lines if relevant.search(line)][-200:]))
PY
# Cut-off text and overlaps found by TvUiAuditTest, shown directly on the PR.
audit=build/release-ui/ui-audit.txt
if adb pull /data/local/tmp/velaris-ui-audit.txt "$audit"; then
  if [[ "$(cat "$audit")" != OK ]]; then
    printf '::error title=TV-UI %s (Schrift %s)::%s\n' "$1" "$2" \
      "$(head -c 12000 "$audit" | sed -e 's/%/%25/g' | awk '{printf "%s%%0A",$0}')"
  fi
else
  echo "::error title=TV-UI::Kein Ergebnis von TvUiAuditTest"
  if [[ "$result" == 0 ]]; then result=1; fi
fi
for screen in login home header series season player timeline; do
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
