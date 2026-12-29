#!/usr/bin/env bash
# usage: pacing_measure.sh <serial> [seconds per mode, default 120] [wakes per mode, default 3]
# Before/after of mandel 1.9's pacing (magic-todo 182w) on one build: runs the face in 1.8 mode
# (newest frame, raw pilot camera, EGL freed on doze) and in 1.9 mode (FIFO, smoothed camera, EGL kept),
# each for N seconds of screen-on plus a few sleep/wake cycles, then restores the 1.9 defaults.
# Output: raw LiveMandel lines per mode in $OUT (default /tmp/pacing-<time>), and a summary on stdout.
set -u
S=$1; SEC=${2:-120}; WAKES=${3:-3}
OUT=${OUT:-/tmp/pacing-$(date +%Y%m%d-%H%M%S)}
mkdir -p "$OUT"
A="adb -s $S"
mode() { $A shell am start -W -n com.denseface.mandel/.SettingsActivity --es pacing "$1" --ez smoothcam "$2" --ez keepgl "$3" >/dev/null; sleep 1; $A shell input keyevent KEYCODE_HOME; }
run() {
  local name=$1 f="$OUT/$1.log"
  echo "== $name" >&2
  $A shell svc power stayon true
  $A shell input keyevent KEYCODE_WAKEUP; $A shell input keyevent KEYCODE_HOME
  sleep 8   # let the governor settle; the first window is excluded below anyway
  timeout "$SEC" $A logcat -T 1 -v threadtime -s LiveMandel:I > "$f"
  for i in $(seq "$WAKES"); do
    $A shell input keyevent KEYCODE_SLEEP; sleep 12
    timeout 14 $A logcat -T 1 -v threadtime -s LiveMandel:I >> "$f" &
    sleep 1; $A shell input keyevent KEYCODE_WAKEUP; $A shell input keyevent KEYCODE_HOME
    wait
  done
}
mode latest false false; run before-1.8mode
mode fifo true true;     run after-1.9
$A shell svc power stayon false
python3 - "$OUT" <<'EOF'
import re, sys, glob, os, statistics as st
for f in sorted(glob.glob(os.path.join(sys.argv[1], '*.log'))):
    L = open(f).read().splitlines()
    S = [l for l in L if 'pacing=' in l and 'viewer' not in l][1:]
    def col(k): return [float(m.group(1)) for l in S for m in [re.search(k + r'=([\d.]+)', l)] if m]
    g = [tuple(map(int, m.groups())) for l in S for m in [re.search(r'gap p50/p90/max=(\d+)/(\d+)/(\d+)', l)] if m]
    dup, skip, fps, gpu = sum(col(' dup')), sum(col(' skip')), col('fetched/s'), col('gpuMs')
    n = sum(fps) * 5
    w = [l.split('wake: ')[1] for l in L if 'wake: ' in l]
    print(f"{os.path.basename(f)}: {len(S)} windows, fetched/s {min(fps, default=0):.2f}-{max(fps, default=0):.2f}, "
          f"gpuMs median {st.median(gpu) if gpu else 0:.0f}, dup {dup:.0f} skip {skip:.0f} of ~{n:.0f} fetches "
          f"({100*(dup+skip)/max(n,1):.1f}%), gap p90 median {st.median([x[1] for x in g]) if g else 0:.0f} ms, "
          f"gap max {max([x[2] for x in g], default=0)} ms")
    for x in w: print('   wake:', x)
EOF
echo "raw: $OUT"
