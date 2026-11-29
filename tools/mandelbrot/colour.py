"""Colour rendered levels (render.py's .npz) into the face's background images.

Escape speed sets the colour: the smooth iteration count n goes through log(n) into a cyclic
palette, so fast-diverging points and slow ones (near the set's edge) get different hues at
every depth, and adjacent levels agree at the seam (same function of n everywhere). The set
itself (never escapes) stays black, like the rest of the OLED face.

Low contrast: the palette's brightest colour is ~1/3 of full white, so the face's text
(~86% white, black haloes) stays readable over it.

    ~/.venvs/mandelbrot/bin/python tools/mandelbrot/colour.py NPZ_DIR OUT_DIR [--sheet sheet.png]
"""
import argparse
import glob
import os

import numpy as np
from PIL import Image

# Cyclic palette, sRGB 0..255, deep blue -> teal -> violet -> ember -> back. Dark on purpose.
PALETTE = np.array([
    (8, 14, 38),
    (14, 52, 78),
    (20, 84, 92),
    (52, 46, 104),
    (92, 30, 86),
    (110, 52, 34),
    (60, 34, 30),
    (8, 14, 38),
], dtype=np.float64)
CYCLE = 1 / 14.0   # palette cycles per unit of sqrt(n): about even band density at every depth
OFFSET = 0.0
GAMMA_FADE = 0.75  # slowest escapers (n near the set) fade toward black over this many cycles


# Distance shading: points within ~1 pixel of the set (its filaments) are brightest, open
# areas fall to FLOOR of the palette colour, so the structure reads at every depth even where
# escape times barely vary across the frame.
FLOOR = 0.38
PEAK = 1.25        # gain at the filaments; the palette tops out near 110 so this stays dim
DE_FALLOFF = 3.0   # natural-log units of distance (in output pixels) from bright to FLOOR


def colourize(n, de=None, ss=1, brightness=1.0):
    out = np.zeros(n.shape + (3,), dtype=np.float64)
    esc = n >= 0
    t = (np.sqrt(np.maximum(n[esc], 0.0)) * CYCLE + OFFSET) % 1.0
    k = len(PALETTE) - 1
    pos = t * k
    i = np.floor(pos).astype(int)
    f = (pos - i)[:, None]
    # smoothstep between stops so the bands blend
    f = f * f * (3 - 2 * f)
    out[esc] = PALETTE[i] * (1 - f) + PALETTE[i + 1] * f
    if de is not None:
        d = np.maximum(de[esc] / ss, 1e-6)          # distance in output pixels
        k = np.clip(np.log(d) / DE_FALLOFF, 0.0, 1.0)  # 0 at <=1 px, 1 far away
        out[esc] *= (1.0 - (1.0 - FLOOR) * k)[:, None] * PEAK
    return np.clip(out * brightness, 0, 255)


def downsample(rgb, ss):
    if ss == 1:
        return rgb
    h, w, _ = rgb.shape
    lin = (rgb / 255.0) ** 2.2
    lin = lin.reshape(h // ss, ss, w // ss, ss, 3).mean(axis=(1, 3))
    return 255.0 * lin ** (1 / 2.2)


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("npy_dir")
    ap.add_argument("out_dir")
    ap.add_argument("--px", type=int, default=None, help="output size (default: npy size / ss)")
    ap.add_argument("--sheet", default=None)
    ap.add_argument("--quality", type=int, default=82)
    ap.add_argument("--prefix", default="mandel_")
    a = ap.parse_args()
    os.makedirs(a.out_dir, exist_ok=True)
    files = sorted(glob.glob(os.path.join(a.npy_dir, "level*.npz")))
    thumbs = []
    for f in files:
        lv = int(os.path.basename(f)[5:7])
        d = np.load(f)
        ss = int(d["ss"])
        rgb = downsample(colourize(d["n"], d["de"], ss), ss)
        img = Image.fromarray(np.round(rgb).astype(np.uint8), "RGB")
        if a.px and img.width != a.px:
            img = img.resize((a.px, a.px), Image.LANCZOS)
        img.save(os.path.join(a.out_dir, f"{a.prefix}{lv:02d}.webp"), quality=a.quality, method=6)
        thumbs.append(img)
    if a.sheet and thumbs:
        cols = 10
        t = thumbs[0].width
        rows = (len(thumbs) + cols - 1) // cols
        sheet = Image.new("RGB", (cols * t, rows * t))
        for i, im in enumerate(thumbs):
            sheet.paste(im, ((i % cols) * t, (i // cols) * t))
        sheet.save(a.sheet)


if __name__ == "__main__":
    main()
