#!/usr/bin/env bash
# Can Bedtime mode leave Dense loaded, so the face is there instantly when Bedtime ends? (magic-todo 2qaj)
#   tools/bedtime_noswap_test.sh SERIAL [N] [OUTDIR]     disable Google's bedtime face, run N Bedtime cycles
#   tools/bedtime_noswap_test.sh SERIAL undo             re-enable it (back to stock behaviour)
# Background (README "Bedtime-mode exit"): Bedtime ON makes WearServices switchTo Google's
# BedtimeModeWatchFaceService (reason MODE_SWITCH), destroying Dense; Bedtime OFF reloads Dense from scratch,
# ~1.2 s of black. This disables the bedtime face's package with `pm disable-user` (see P/C below; Dense and
# the WFF runtime are separate packages) and checks per cycle: which face is active during Bedtime and after it,
# zen_mode (informational: Bedtime's own silencing may not use it), and whether the runtime reloads Dense at the exit (the black gap).
# The component stays disabled at the end only if every cycle kept Dense (the WFF runtime) active; otherwise
# it is re-enabled. Runs on the device (Bedtime can take Wi-Fi down). Hold the adb lock on the real watch:
#   flock ~/.local/state/wear-adb/lock tools/bedtime_noswap_test.sh SERIAL 4
set -euo pipefail
S=${1:?serial}; N=${2:-4}; OUT=${3:-/tmp/bedtime-noswap-$(date +%H%M%S)}
P=com.google.android.wearable.watchface.rwf
# On the Pixel Watch 5 shell may not disable one component of a non-debuggable app (SecurityException, 2026-12-04),
# so the default target is the whole rwf package (Google's Pixel faces, not Dense); NOSWAP_TARGET=component tries just the bedtime face.
C=$P; [ "${NOSWAP_TARGET:-pkg}" = component ] && C=$P/com.google.android.wearable.watchface.koru.bedtimemode.BedtimeModeWatchFaceService
A() { adb -s "$S" "$@"; }
if [ "$N" = undo ]; then A shell pm enable --user 0 "$C"; exit; fi
mkdir -p "$OUT"
D=/data/local/tmp/bedtime_noswap
A shell "rm -rf $D; mkdir -p $D"
cat > "$OUT/run.sh" <<EOF
D=$D; C=$C
face() { dumpsys wallpaper | grep -m1 -o 'mWallpaperComponent=[^ ]*' | cut -d= -f2; }
logcat -T 1 -v epoch 2>/dev/null | grep -E "S6Z3|switchTo|setWallpaperComponent|Preparing WatchFaceDocument|WatchFaceRenderer create|loading time|canvas [0-9]|BedtimeModeController|AndroidXWatchFaceEngine|WatchFaceSetter|E/WearServices|E/SysUI" >\$D/log.txt &
LP=\$!
nohup sh -c "sleep $((N * 18 + 60)); dumpsys battery reset" >/dev/null 2>&1 &
dumpsys battery unplug
echo "before: face=\$(face)" >\$D/result.txt
ok=1
pm disable-user --user 0 \$C >>\$D/result.txt 2>&1 || { ok=0; echo "could not disable \$C" >>\$D/result.txt; }
pm list packages -d | grep rwf >>\$D/result.txt
pm dump com.google.android.wearable.watchface.rwf | grep -A3 -i "disabledComponents" | head -5 >>\$D/result.txt
for i in \$(seq 1 $N); do
    input keyevent KEYCODE_WAKEUP; sleep 1
    log -t S6Z3 "ON \$i"; settings put global bedtime_mode 1; sleep 5
    input keyevent KEYCODE_WAKEUP; sleep 1
    f=\$(face); z=\$(settings get global zen_mode); b=\$(settings get global bedtime_mode)
    screencap -p \$D/on\$i.png
    echo "cycle \$i ON: face=\$f zen_mode=\$z bedtime_mode=\$b" >>\$D/result.txt
    case "\$f" in *runtime*) ;; *) ok=0;; esac
    log -t S6Z3 "OFF \$i"; settings put global bedtime_mode 0; sleep 3
    f=\$(face); screencap -p \$D/off\$i.png
    echo "cycle \$i OFF+3s: face=\$f zen_mode=\$(settings get global zen_mode)" >>\$D/result.txt
    case "\$f" in *runtime*) ;; *) ok=0;; esac
    sleep 5
done
settings put global bedtime_mode 0
if [ \$ok = 1 ]; then echo "RESULT: PASS, bedtime face left disabled" >>\$D/result.txt
else pm enable --user 0 \$C >/dev/null 2>&1; echo "RESULT: FAIL, bedtime face re-enabled" >>\$D/result.txt; fi
echo "end: face=\$(face)" >>\$D/result.txt
sleep 1; kill \$LP; pkill -f "logcat -T 1" 2>/dev/null
dumpsys battery reset
echo done > \$D/done
EOF
A push "$OUT/run.sh" $D/run.sh >/dev/null
A shell "nohup sh $D/run.sh > $D/run.out 2>&1 &"
sleep $((N * 18 + 5))
for _ in $(seq 1 60); do
    A shell "test -f $D/done" 2>/dev/null && break
    adb connect "$S" >/dev/null 2>&1 || true; sleep 5
done
A pull "$D/." "$OUT/" >/dev/null
cat "$OUT/result.txt"
# Exit gap: from each OFF mark to the first Dense draw. A reload shows "Preparing WatchFaceDocument" in between.
awk '/S6Z3/ && /OFF/ {cyc++; t0=$1; r=""; d=""; next}
     t0=="" {next}
     /Preparing WatchFaceDocument/ && r=="" {r=$1}
     /canvas [0-9]/ && d=="" {d=$1; printf "cycle %d: first draw +%d ms after OFF%s\n", cyc, (d-t0)*1000, (r=="" ? ", no reload" : ", RELOADED")}' "$OUT/log.txt"
echo "$OUT"
