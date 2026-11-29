#!/usr/bin/env bash
# usage: face_measure.sh <serial> <size or 0> <seconds>: LiveMandel face stats with the display forced to size x size
# Streams logcat live: the watch's 64 KB ring buffer fills in seconds with WFF's per-frame
# DWF:WearComplicationProvider lines, so `logcat -d` afterwards misses most of the run.
S=$1; SZ=$2; SEC=$3
[ "$SZ" -gt 0 ] && adb -s "$S" shell wm size ${SZ}x${SZ}
adb -s "$S" shell svc power stayon true
adb -s "$S" shell input keyevent KEYCODE_WAKEUP
adb -s "$S" shell input keyevent KEYCODE_HOME
sleep 3
adb -s "$S" shell dumpsys gfxinfo com.google.wear.watchface.runtime reset >/dev/null
timeout "$SEC" adb -s "$S" logcat -T 1 -v threadtime \
  | grep --line-buffered -iE 'LiveMandel|TransactionTooLarge|FAILED BINDER|Display device changed state'
adb -s "$S" shell dumpsys gfxinfo com.google.wear.watchface.runtime | grep -E 'Total frames|Janky|percentile' | head -6
adb -s "$S" shell wm size reset
adb -s "$S" shell svc power stayon false
adb -s "$S" shell wm size
