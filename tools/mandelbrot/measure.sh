#!/usr/bin/env bash
# What does the Mandelbrot background cost? Measures each mode on a device (emulator or watch).
#
#   tools/mandelbrot/measure.sh SERIAL [SECONDS] [MODE...]
#   MODE = rate[:speed], e.g. off still minute:s60 second:s2 smooth:s2 smooth:s1 (default: all of those)
#   UNPLUG=1  watch on its charger: fake "unplugged" for the run so the face shows instead of the
#             charging screen and rails read like on the wrist. Safe: the reset is scheduled on the
#             watch itself (README: never a bare `dumpsys battery unplug`), and adb is expected to
#             drop and come back; the script reconnects with the connect-watch skill.
#
# Each mode is built as a separate app, com.denseface.bench (-Pbench), freshly installed so its
# default mode applies; Alex's com.denseface and its settings are never touched. Dense is made
# the active face again at the end. Per mode it records, over SECONDS with the screen on:
#   - CPU time of the WFF runtime process (com.google.wear.watchface.runtime), % of one core
#   - frames it drew (dumpsys gfxinfo), and frame time percentiles
#   - energy per power rail (IPowerStats), mW, where the device has rail meters (Pixel does)
# Raw dumps go to $OUT (default /tmp/mandel-measure/<serial>-<time>/); summary via summarize.py.
set -euo pipefail
cd "$(dirname "$0")/../.."
S=${1:?serial}; DUR=${2:-60}; shift $(( $# >= 2 ? 2 : 1 ))
MODES=("$@"); [ ${#MODES[@]} -gt 0 ] || MODES=(off still minute:s60 second:s2 smooth:s2 smooth:s1)
OUT=${OUT:-/tmp/mandel-measure/$(echo "$S" | tr -c 'A-Za-z0-9\n' _)-$(date +%Y%m%d-%H%M)}
mkdir -p "$OUT"
RT=com.google.wear.watchface.runtime
adb_() { adb -s "$S" "$@"; }
reconnect() {
  case "$S" in emulator-*) return ;; esac
  for _ in $(seq 1 30); do
    if adb_ shell true 2>/dev/null; then return; fi
    S=$(~/.claude/skills/connect-watch/connect.sh 2>/dev/null) && return || sleep 10
  done
  echo "lost the device" >&2; exit 1
}
trap 'python3 tools/gen_watchface.py >/dev/null' EXIT

OLD_TIMEOUT=$(adb_ shell settings get system screen_off_timeout | tr -d '\r')
for mode in "${MODES[@]}"; do
  rate=${mode%%:*}; speed=${mode#*:}; [ "$speed" = "$mode" ] && speed=s2
  tag="${rate}_${speed}"
  echo "== $tag"
  python3 tools/gen_watchface.py --mandel "$rate" --mandel-speed "$speed" >/dev/null
  ./gradlew -q -Pbench :app:assembleRelease 2>&1 | grep -vE "^INFO|^$" || true
  reconnect
  adb_ uninstall com.denseface.bench >/dev/null 2>&1 || true
  adb_ install app/build/outputs/apk/release/app-release.apk >/dev/null
  adb_ shell am broadcast -a com.google.android.wearable.app.DEBUG_SURFACE \
      --es operation set-watchface --es watchFaceId com.denseface.bench >/dev/null
  adb_ shell settings put system screen_off_timeout $(( (DUR + 60) * 1000 ))
  unplug=""; reset=""
  if [ "${UNPLUG:-0}" = 1 ]; then unplug="dumpsys battery unplug;"; reset="dumpsys battery reset;"; fi
  # Runs on the device under nohup, so it finishes even if adb drops.
  adb_ shell "nohup sh -c '
    f=/data/local/tmp/mandel_$tag.txt; exec >\$f 2>&1
    sleep 3; $unplug input keyevent KEYCODE_WAKEUP; sleep 10
    p=\$(pidof $RT); dumpsys gfxinfo $RT reset >/dev/null
    echo T0 \$(date +%s.%N); cat /proc/\$p/stat; head -1 /proc/stat
    dumpsys android.hardware.power.stats.IPowerStats/default
    sleep $DUR
    echo T1 \$(date +%s.%N); cat /proc/\$p/stat; head -1 /proc/stat
    dumpsys android.hardware.power.stats.IPowerStats/default
    dumpsys gfxinfo $RT
    $reset echo DONE' >/dev/null 2>&1 &"
  sleep $(( DUR + 20 ))
  reconnect
  until adb_ shell "grep -q DONE /data/local/tmp/mandel_$tag.txt" 2>/dev/null; do sleep 5; reconnect; done
  adb_ exec-out screencap -p > "$OUT/$tag.png" || true
  adb_ pull "/data/local/tmp/mandel_$tag.txt" "$OUT/$tag.txt" >/dev/null
done
adb_ shell settings put system screen_off_timeout "$OLD_TIMEOUT"
adb_ shell am broadcast -a com.google.android.wearable.app.DEBUG_SURFACE \
    --es operation set-watchface --es watchFaceId com.denseface >/dev/null
adb_ uninstall com.denseface.bench >/dev/null 2>&1 || true
python3 tools/mandelbrot/summarize.py "$OUT"
