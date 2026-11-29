#!/usr/bin/env bash
# usage: viewer_measure.sh <adb-serial> <fixed_size or 0> <seconds> ; prints LiveMandel viewer stats
S=$1; FS=$2; SEC=$3
adb -s "$S" shell svc power stayon ac
adb -s "$S" shell input keyevent KEYCODE_WAKEUP
sleep 1
adb -s "$S" logcat -c
EX=""; [ "$FS" -gt 0 ] && EX="--ei fixed_size $FS"
adb -s "$S" shell am start -W -n com.denseface.mandel/.ViewerActivity --ez show_when_locked true $EX >/dev/null
sleep "$SEC"
adb -s "$S" logcat -d -s LiveMandel:* | grep -E 'viewer |GL ' 
adb -s "$S" shell input keyevent KEYCODE_BACK
sleep 1
adb -s "$S" shell svc power stayon false
