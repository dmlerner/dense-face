"""Battery drop split by screen state from `dumpsys batterystats --history`.
Unplugged stretches only; level drops are attributed to the screen state when they happen.
Usage: screendrain.py HISTORY [FROM MM-DD HH:MM] [TO MM-DD HH:MM]"""
import re, sys, datetime as dt
lo = dt.datetime.strptime("2026-" + sys.argv[2], "%Y-%m-%d %H:%M") if len(sys.argv) > 2 else None
hi = dt.datetime.strptime("2026-" + sys.argv[3], "%Y-%m-%d %H:%M") if len(sys.argv) > 3 else None
plugged = None; screen = "off"; prev = None; T = {"on": 0, "doze": 0, "off": 0}; D = dict(T)
for line in open(sys.argv[1], errors="replace"):
    m = re.match(r"\s+(\d\d-\d\d \d\d:\d\d:\d\d)\.\d+ (\d{3}) (.*)", line)
    if not m: continue
    t = dt.datetime.strptime("2026-" + m[1], "%Y-%m-%d %H:%M:%S"); lvl = int(m[2]); r = " " + m[3] + " "
    inwin = (lo is None or t >= lo) and (hi is None or t <= hi)
    if prev and plugged is False and inwin:
        pt, pl = prev
        T[screen] += (t - pt).total_seconds() / 3600
        if lvl < pl: D[screen] += pl - lvl
    p = re.search(r"\bplug=(\w+)", r)
    if p: plugged = p[1] != "none"
    if "+plugged" in r: plugged = True
    if "-plugged" in r: plugged = False
    if " +screen " in r: screen = "on"
    if " -screen " in r: screen = "off"
    if "+screen_doze" in r: screen = "doze"
    if "-screen_doze" in r and screen == "doze": screen = "off"
    prev = (t, lvl)
for k in T:
    print(f"{k:5s} {T[k]:6.2f} h  -{D[k]:3d}%  {D[k]/T[k] if T[k] else float('nan'):5.2f} %/h")
