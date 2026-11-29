#!/usr/bin/env bash
# Build the face with sample data, install it on the emulator, and screenshot it.
#   tools/emu_preview.sh OUT.png [variant 0|1|2] [gen_watchface.py args...]
# Needs the DenseW6 emulator running (README "Previewing on the emulator"); EMU defaults to emulator-5600.
# Regenerates the real (non-sample) XML at the end so the tree is never left in sample mode.
set -euo pipefail
cd "$(dirname "$0")/.."
OUT=${1:?output png}; VARIANT=${2:-0}; shift $(( $# >= 2 ? 2 : 1 ))
EMU=${EMU:-emulator-5600}
adb_() { adb -s "$EMU" "$@"; }

python3 tools/gen_watchface.py --sample "$@" >/dev/null
trap 'python3 tools/gen_watchface.py >/dev/null' EXIT
./gradlew -q :sampledata:assembleDebug :app:assembleRelease 2>&1 | grep -vE "^INFO|^$" || true
adb_ install -r sampledata/build/outputs/apk/debug/sampledata-debug.apk >/dev/null
# Uninstall first so the DefaultProviderPolicy (sample providers / types) is applied fresh.
adb_ uninstall com.denseface >/dev/null 2>&1 || true
adb_ install app/build/outputs/apk/release/app-release.apk >/dev/null
adb_ shell am broadcast -a com.google.android.wearable.app.DEBUG_SURFACE \
    --es operation set-watchface --es watchFaceId com.denseface >/dev/null
sleep 3
adb_ shell am broadcast -a com.denseface.sampledata.SET_VARIANT \
    -n com.denseface.sampledata/.SetVariantReceiver --ei v "$VARIANT" >/dev/null
adb_ shell input keyevent KEYCODE_WAKEUP
sleep 4
adb_ exec-out screencap -p > "$OUT"
echo "$OUT"
