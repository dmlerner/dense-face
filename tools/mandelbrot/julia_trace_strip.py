"""Render a contact sheet from a JuliaDive trace (JULIA_TRACE=<file> ./gradlew :mandel:testDebugUnitTest --tests "*diveSoak*").
Usage: julia_trace_strip.py TRACE START STEP COUNT OUT.png   (rows are seconds)."""
import sys; import os; sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import numpy as np, julia_proto as jp
from PIL import Image, ImageDraw
rows = [list(map(float, l.split())) for l in open(sys.argv[1])]
start, step, count, size = int(sys.argv[2]), int(sys.argv[3]), int(sys.argv[4]), 150
tiles = []
for t, cr, ci, cx, cy, z, a in rows[start:start + step * count:step]:
    w = 3 * 2 ** -z
    z0 = jp.grid(size, w, cx, cy, angle=a).astype(np.complex64)
    n, de = jp.iterate(z0, np.complex64(complex(cr, ci)), 512)
    dePx = de / (w / size) * (size / 300) * (300/size)  # glow in 300px-disc pixels
    tt = np.mod(np.sqrt(np.maximum(n, 0)) * jp.CYCLE, 1.0); pos = tt * 7
    i = np.floor(pos).astype(int).clip(0, 6); f = pos - i; f = f * f * (3 - 2 * f)
    col = jp.STOPS[i] * (1 - f)[..., None] + jp.STOPS[i + 1] * f[..., None]
    k = np.clip(np.log(np.maximum(de / (w / 300), 1e-6)) / jp.FALLOFF, 0, 1)
    col *= ((1 - (1 - jp.FLOOR) * k) * 1.25)[..., None]
    col[n < 0] = 0
    yy, xx = np.mgrid[0:size, 0:size]
    col[(xx - size / 2 + .5) ** 2 + (yy - size / 2 + .5) ** 2 > (size / 2) ** 2] = 0
    im = Image.fromarray(col.clip(0, 255).astype(np.uint8))
    ImageDraw.Draw(im).text((2, 2), f"{t:.0f}s z{z:.1f}", fill=(200, 200, 200))
    tiles.append(im)
cols = 8
sheet = Image.new("RGB", (cols * size, -(-len(tiles) // cols) * size))
for j, im in enumerate(tiles): sheet.paste(im, ((j % cols) * size, (j // cols) * size))
sheet.save(sys.argv[5])
