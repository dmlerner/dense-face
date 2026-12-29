#!/usr/bin/env bash
# Reproduce "blank black face for a moment when Bedtime mode ends" (magic-todo s6z3) and measure it.
#   tools/bedtime_exit_check.sh SERIAL [OUTDIR] [IDLE_S]
# Runs the whole sequence ON the device (nohup), because Bedtime mode switches the watch's data/Wi-Fi
# off and the adb link drops while it is on; then waits for adb to come back and pulls the results.
#   A: screen on, Bedtime on, wake, Bedtime off while awake (like tapping the tile), screen recorded.
#   B: Bedtime on, screen off for IDLE_S (default 90), Bedtime off, wake, screen recorded from the wake.
# Prints, per run, the black stretches in the recording (frames whose mean luma < 3: the face with
# its Mandelbrot background is far above that; a not-yet-drawn surface is 0) and the key log lines
# (WFF visibility/ambient changes, runtime process starts, "loading time", display power modes).
# On the real watch: hold the adb lock (flock ~/.local/state/wear-adb/lock ...) and keep Wireless
# debugging up with chargedebug's on-timer first (connect-watch skill). Sets bedtime_mode back to 0.
# UNPLUG=1: fake "unplugged" on the device for the run (the charger screen would hide the face), reset
# by run.sh at the end and by an on-device backstop IDLE+120 s later (never a desktop-side reset).
set -euo pipefail
S=${1:?serial}; OUT=${2:-/tmp/bedtime-exit-$(date +%H%M%S)}; IDLE=${3:-90}; UNPLUG=${UNPLUG:-0}
mkdir -p "$OUT"
A() { adb -s "$S" "$@"; }
D=/data/local/tmp/bedtime_exit
A shell "rm -rf $D; mkdir -p $D"
cat > "$OUT/run.sh" <<EOF
D=$D
mark() { log -t S6Z3 "\$1"; echo "\$(date +%H:%M:%S.%N) \$1" >> \$D/marks.txt; }
logcat -T 1 -v time 2>/dev/null | grep -E "S6Z3|WatchFaceService|WatchFaceRenderer|WatchFaceViewer|Preparing WatchFaceDocument|Start proc|Killing|BedtimeMode|power mode|Waking up|Going to sleep|LiveMandel|WallpaperManager" | grep -v -E "loadData|WearComplicationProvider" >\$D/log.txt &
LP=\$!
if [ "$UNPLUG" = 1 ]; then  # the charging screen would cover the face; a backstop resets it however run.sh ends
    nohup sh -c "sleep $((IDLE + 120)); dumpsys battery reset" >/dev/null 2>&1 &
    dumpsys battery unplug
fi
sleep 1
input keyevent KEYCODE_WAKEUP; sleep 2
mark A_ON; settings put global bedtime_mode 1; sleep 6
input keyevent KEYCODE_WAKEUP; sleep 3
screenrecord --time-limit 9 \$D/a.mp4 & sleep 2
mark A_OFF; settings put global bedtime_mode 0
sleep 9
mark B_ON; settings put global bedtime_mode 1; sleep $IDLE
mark B_OFF; settings put global bedtime_mode 0; sleep 1
mark B_WAKE; input keyevent KEYCODE_WAKEUP; screenrecord --time-limit 6 \$D/b.mp4
mark DONE; settings put global bedtime_mode 0
sleep 1; kill \$LP; pkill -f "logcat -T 1" 2>/dev/null
[ "$UNPLUG" = 1 ] && dumpsys battery reset
echo done > \$D/done
EOF
A push "$OUT/run.sh" $D/run.sh >/dev/null
A shell "nohup sh $D/run.sh > $D/run.out 2>&1 &"
echo "started on device; waiting ~$((IDLE + 45)) s (adb may drop while Bedtime mode is on)"
sleep $((IDLE + 40))
for _ in $(seq 1 60); do
    A shell "test -f $D/done" 2>/dev/null && break
    adb connect "$S" >/dev/null 2>&1 || true; sleep 5
done
for f in a.mp4 b.mp4 log.txt marks.txt run.out; do A pull "$D/$f" "$OUT/$f" >/dev/null 2>&1 || echo "missing $f"; done
for v in a b; do
    [ -s "$OUT/$v.mp4" ] || continue
    ffmpeg -v error -i "$OUT/$v.mp4" -vf "signalstats,metadata=print:key=lavfi.signalstats.YAVG:file=$OUT/$v.yavg" -f null - || true
    echo "== run $v: black stretches (pts_time start-end, mean luma < 3)"
    awk '/pts_time/{split($0,p,"pts_time:"); t=p[2]+0} /YAVG/{split($0,q,"="); y=q[2]+0;
         if (y<3 && s=="") s=t; if (y>=3 && s!="") {printf "  %.3f-%.3f s (%.0f ms)\n", s, t, (t-s)*1000; s=""}}
         END{if (s!="") printf "  %.3f-end (black to the end)\n", s}' "$OUT/$v.yavg"
    ffmpeg -v error -y -i "$OUT/$v.mp4" -vf "fps=10,scale=120:120,tile=10x9" -frames:v 1 "$OUT/$v-sheet.png" || true
done
echo "== marks"; cat "$OUT/marks.txt" 2>/dev/null || true
echo "== log (filtered)"; grep -v -E "rendered/s|waypoint" "$OUT/log.txt" 2>/dev/null | cut -c1-170 | head -80 || true
echo "$OUT"
