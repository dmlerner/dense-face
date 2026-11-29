#!/usr/bin/env python3
"""Summarize tools/mandelbrot/measure.sh dumps: one row per mode. Stdlib only.

    python3 tools/mandelbrot/summarize.py /tmp/mandel-measure/<run>/
"""
import re
import sys
from pathlib import Path

CLK_TCK = 100  # Android kernels


def sections(text):
    t0 = text.index("T0 ")
    t1 = text.index("T1 ")
    return text[t0:t1], text[t1:]


def proc_cpu(sec):
    line = sec.splitlines()[1]
    f = line[line.rindex(")") + 2:].split()
    return int(f[11]) + int(f[12])  # utime + stime (fields 14, 15)


def rails(sec):
    """{rail name: energy uWs} from an IPowerStats dump (format varies a little by build)."""
    out = {}
    names = dict(re.findall(r"ChannelId:\s*(\d+).*?(?:ChannelName|name):\s*([\w.\-]+)", sec, re.S))
    for cid, uws in re.findall(r"ChannelId:\s*(\d+)\s*,\s*Timestamp.*?energy\s*\(?uWs\)?\s*[:=]\s*(\d+)", sec, re.S | re.I):
        out[names.get(cid, cid)] = int(uws)
    if not out:  # "VSYS_PWR_DISPLAY  : 12345 uWs" style
        for name, uws in re.findall(r"^\s*([A-Z][\w\-]+)\s*[:=]\s*(\d+)\s*uWs", sec, re.M):
            out[name] = int(uws)
    return out


def main(d):
    d = Path(d)
    rows = []
    for f in sorted(d.glob("*.txt")):
        text = f.read_text(errors="replace")
        try:
            a, b = sections(text)
        except ValueError:
            rows.append((f.stem, "incomplete"))
            continue
        dt = float(b.split()[1]) - float(a.split()[1])
        cpu = (proc_cpu(b) - proc_cpu(a)) / CLK_TCK / dt * 100
        frames = re.search(r"Total frames rendered:\s*(\d+)", b)
        fps = int(frames.group(1)) / dt if frames else float("nan")
        p50 = re.search(r"50th percentile:\s*(\d+)ms", b)
        p90 = re.search(r"90th percentile:\s*(\d+)ms", b)
        ra, rb = rails(a), rails(b)
        mw = {k: (rb[k] - ra[k]) / dt / 1000 for k in rb if k in ra}
        if mw:
            top = ", ".join(f"{k} {v:.0f}" for k, v in sorted(mw.items(), key=lambda kv: -kv[1])[:4])
            power = f"rails {sum(mw.values()):7.1f} mW  [{top}]"
        elif "FAILED_TRANSACTION" in text or "Error with service" in text:
            # Pixel Watch 5: the shell can't dump the HAL, and `dumpsys powerstats` lists no
            # energy-meter channels either, so there are no rail numbers to be had.
            power = "rails n/a (IPowerStats not readable on this device)"
        else:
            power = "rails n/a (no rails parsed; check the IPowerStats dump format)"
        rows.append((f.stem, f"cpu {cpu:5.1f}%  fps {fps:5.1f}  p50 {p50.group(1) if p50 else '-'}ms "
                             f"p90 {p90.group(1) if p90 else '-'}ms  {power}"))
    for tag, s in rows:
        print(f"{tag:14s} {s}")


if __name__ == "__main__":
    main(sys.argv[1])
