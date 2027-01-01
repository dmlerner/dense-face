#!/usr/bin/env bash
# Does Bedtime mode stay on once it is switched on, and if not, does turning Auto-bedtime off fix it? (magic-todo kg8f)
#   tools/bedtime_hold_check.sh SERIAL state [OUTDIR]    read only: settings, Bedtime history, screen wakes, alert logs
#   tools/bedtime_hold_check.sh SERIAL fix [OUTDIR]      state, then hold Bedtime 40 s with auto_bedtime_mode as it is;
#                                                        if it cancels itself, set the setting to 0 and hold again
#   tools/bedtime_hold_check.sh SERIAL undo VALUE        put auto_bedtime_mode back to VALUE
# Background: README "Bedtime mode cancels itself". The setting stays 0 only if Bedtime held with 0 and not before;
# otherwise the old value is restored. `fix` refuses while Bedtime is on (Alex may be asleep). It runs on the watch,
# since Bedtime can take Wi-Fi down. Hold the adb lock:
#   flock ~/.local/state/wear-adb/lock tools/bedtime_hold_check.sh SERIAL fix
set -euo pipefail
S=${1:?serial}; MODE=${2:-state}
A() { adb -s "$S" "$@"; }
if [ "$MODE" = undo ]; then
    V=${3:?value to restore}; case "$V" in null) A shell settings delete global auto_bedtime_mode;; *) A shell settings put global auto_bedtime_mode "$V";; esac
    exit
fi
OUT=${3:-/tmp/bedtime-hold-$(date +%m%d-%H%M%S)}; mkdir -p "$OUT"

A shell 'for k in auto_bedtime_mode bedtime_mode ambient_enabled ambient_tilt_to_wake ambient_touch_to_wake zen_mode theater_mode_on; do
    echo "$k=$(settings get global $k)"; done; date' | tee "$OUT/settings.txt"
A shell dumpsys ModeManager > "$OUT/modemanager.txt" 2>&1 || true
A shell dumpsys WearConnectivityService > "$OUT/connectivity.txt" 2>&1 || true   # MODE_MANAGER_UPDATE = Bedtime on/off times
A shell dumpsys power > "$OUT/power.txt" 2>&1 || true
A shell 'logcat -d -v time -b all | grep -iE "Waking up|wakefulness|Bedtime|screen_toggled|power_screen_state"' > "$OUT/wakes.txt" 2>&1 || true
A shell 'cat /data/local/tmp/glareguard.log' > "$OUT/glareguard.txt" 2>&1 || true
echo "--- Bedtime on (OFF_NO_DATA_ENABLED) and off times"
grep -hE 'MODE_MANAGER_UPDATE' "$OUT/connectivity.txt" | grep -vE 'LINGER' | sed 's/^ *//' | sort -u | tail -40 || true
[ "$MODE" = fix ] || { echo "$OUT"; exit 0; }

if grep -q '^bedtime_mode=1' "$OUT/settings.txt"; then echo "Bedtime is on now: not testing" >&2; exit 3; fi
D=/data/local/tmp/bedtime_hold_$(date +%s)
cat > "$OUT/run.sh" <<EOF
D=$D
old=\$(settings get global auto_bedtime_mode)
# prints HELD, or how long Bedtime lasted
hold() {
    input keyevent KEYCODE_WAKEUP; sleep 1
    log -t KG8F "ON auto=\$1"; settings put global bedtime_mode 1
    i=0; r=HELD
    while [ \$i -lt 40 ]; do
        sleep 1; i=\$((i + 1))
        if [ "\$(settings get global bedtime_mode)" != 1 ]; then r="CANCELLED after \${i}s"; break; fi
    done
    log -t KG8F "OFF auto=\$1 \$r"; settings put global bedtime_mode 0; sleep 4
    echo "\$r"
}
t0=\$(date "+%m-%d %H:%M:%S.000")
# the watch must never be left thinking it is unplugged: this reset runs whatever happens below
nohup sh -c "sleep 150; dumpsys battery reset" >/dev/null 2>&1 &
dumpsys battery unplug; sleep 2
a=\$(hold "\$old"); echo "auto_bedtime_mode=\$old: \$a" >\$D/result.txt
case "\$a" in
HELD) echo "RESULT: NOT REPRODUCED, nothing changed" >>\$D/result.txt ;;
*)  settings put global auto_bedtime_mode 0; sleep 2
    b=\$(hold 0); echo "auto_bedtime_mode=0: \$b" >>\$D/result.txt
    if [ "\$b" = HELD ] && [ "\$old" != 0 ]; then
        echo "RESULT: FIXED, auto_bedtime_mode left at 0 (was \$old)" >>\$D/result.txt
    else
        if [ "\$old" = null ]; then settings delete global auto_bedtime_mode; else settings put global auto_bedtime_mode "\$old"; fi
        echo "RESULT: NOT FIXED, auto_bedtime_mode back to \$old" >>\$D/result.txt
    fi ;;
esac
settings put global bedtime_mode 0
dumpsys battery reset
logcat -d -v time -t "\$t0" 2>/dev/null | grep -iE "KG8F|bedtime|ModeManager|Waking up" >\$D/log.txt
echo "end: auto_bedtime_mode=\$(settings get global auto_bedtime_mode) bedtime_mode=\$(settings get global bedtime_mode)" >>\$D/result.txt
echo done >\$D/done
EOF
A shell mkdir -p "$D"
A push "$OUT/run.sh" "$D/run.sh" >/dev/null
A shell "nohup sh $D/run.sh > $D/run.out 2>&1 &"
ok=0
for _ in $(seq 1 60); do
    sleep 5
    adb connect "$S" >/dev/null 2>&1 || true
    if A shell "test -f $D/done" 2>/dev/null; then ok=1; break; fi
done
[ $ok = 1 ] || { echo "no answer from the watch in 5 min; results stay in $D on the watch" >&2; exit 2; }
A pull "$D/." "$OUT/" >/dev/null
cat "$OUT/result.txt"; echo "$OUT"
