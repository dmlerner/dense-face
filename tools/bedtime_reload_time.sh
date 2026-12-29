#!/usr/bin/env bash
# How long the face is blank after Bedtime mode ends (magic-todo s6z3 / 7r0h), N times, from the log.
#   tools/bedtime_reload_time.sh SERIAL [N] [OUTDIR]
# On the Pixel Watch, Bedtime mode swaps the active face for Google's BedtimeModeWatchFaceService, which
# destroys Dense; ending it swaps back and the WFF runtime loads Dense from scratch (watch run 2026-12-01:
# ~1.6 s from the swap to the first frame). Per cycle this prints, in ms after the runtime is set as the
# wallpaper again: "Preparing WatchFaceDocument", "WatchFaceRenderer create", WFF's own "loading time" and
# the first draw ("project ... canvas"). Runs on the device (Bedtime can take Wi-Fi down); screen kept on.
# MANDEL_STOP=1 (experiment) force-stops com.denseface.mandel while Bedtime is on, so its renderer isn't
# competing with the reload (the face restarts it when it fetches the background).
# UNPLUG=1 fakes "unplugged" so the charger screen doesn't cover the face (reset at the end + a backstop).
# Hold the adb lock around it on the real watch: flock ~/.local/state/wear-adb/lock tools/bedtime_reload_time.sh ...
set -euo pipefail
S=${1:?serial}; N=${2:-3}; OUT=${3:-/tmp/bedtime-reload-$(date +%H%M%S)}; UNPLUG=${UNPLUG:-1}; MANDEL_STOP=${MANDEL_STOP:-0}
mkdir -p "$OUT"
A() { adb -s "$S" "$@"; }
D=/data/local/tmp/bedtime_reload
A shell "rm -rf $D; mkdir -p $D"
cat > "$OUT/run.sh" <<EOF
D=$D
logcat -T 1 -v epoch 2>/dev/null | grep -E "S6Z3|setWallpaperComponent|Preparing WatchFaceDocument|WatchFaceRenderer create|loading time|canvas [0-9]" >\$D/log.txt &
LP=\$!
if [ "$UNPLUG" = 1 ]; then
    nohup sh -c "sleep $((N * 16 + 60)); dumpsys battery reset" >/dev/null 2>&1 &
    dumpsys battery unplug
fi
sleep 1
for i in \$(seq 1 $N); do
    input keyevent KEYCODE_WAKEUP; sleep 1
    log -t S6Z3 "ON \$i"; settings put global bedtime_mode 1; sleep 5
    input keyevent KEYCODE_WAKEUP; sleep 1
    [ "$MANDEL_STOP" = 1 ] && am force-stop com.denseface.mandel
    log -t S6Z3 "OFF \$i"; settings put global bedtime_mode 0; sleep 8
done
settings put global bedtime_mode 0
sleep 1; kill \$LP; pkill -f "logcat -T 1" 2>/dev/null
[ "$UNPLUG" = 1 ] && dumpsys battery reset
echo done > \$D/done
EOF
A push "$OUT/run.sh" $D/run.sh >/dev/null
A shell "nohup sh $D/run.sh > $D/run.out 2>&1 &"
sleep $((N * 15 + 5))
for _ in $(seq 1 60); do
    A shell "test -f $D/done" 2>/dev/null && break
    adb connect "$S" >/dev/null 2>&1 || true; sleep 5
done
A pull "$D/log.txt" "$OUT/log.txt" >/dev/null
# t0 = the runtime set as wallpaper again (after an OFF mark); then the first of each later step.
awk '
  /S6Z3/ && /OFF/ {cyc++; t0=""; p=c=l=d=""; next}
  /setWallpaperComponent/ && /watchface.runtime/ && cyc && t0=="" {t0=$1; next}
  t0=="" {next}
  /Preparing WatchFaceDocument/ && p=="" {p=$1}
  /WatchFaceRenderer create/ && c=="" {c=$1}
  /loading time/ && l=="" {l=$1; match($0, /loading time\(res:\/\/\): [0-9]+/); lt=substr($0, RSTART + 21, RLENGTH - 21)}
  /canvas [0-9]/ && d=="" {d=$1; printf "cycle %d: prepare +%d  renderer +%d  loaded +%d (WFF loading time %s)  first draw +%d ms\n",
      cyc, (p-t0)*1000, (c-t0)*1000, (l-t0)*1000, lt, (d-t0)*1000}
' "$OUT/log.txt"
echo "$OUT"
