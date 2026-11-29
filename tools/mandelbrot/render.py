"""Render the Mandelbrot deep-zoom levels for the Dense background.

Deep zoom by perturbation: one reference orbit Z_n at the zoom centre in arbitrary precision
(gmpy2), and per pixel only the difference z_n = (orbit of c) - Z_n in float64:

    z_{n+1} = 2 Z_n z_n + z_n^2 + dc

float64 deltas are good to ~1e-300, so the zoom depth is limited only by the reference orbit's
precision, not by double precision. Glitches (pixels whose orbit wanders away from the
reference) are fixed by rebasing (Zhuoran, 2021): when |Z_m + z| < |z|, or the reference orbit
runs out, set z = Z_m + z and restart the reference at m = 0. One reference is then enough.

Writes one .npz per level: n = smooth (continuous) iteration count, -1 for points that never
escape (interior); de = distance estimate to the set, in supersampled pixels. Colouring is a
separate step (colour.py), so palettes can be tuned without re-rendering.

    ~/.venvs/mandelbrot/bin/python tools/mandelbrot/render.py OUT_DIR --levels 52 --px 600 --ss 2
"""
import argparse
import math
import os
import time

import gmpy2
import numba
import numpy as np
from gmpy2 import mpc, mpfr

# The zoom target. The Wikipedia "Mandelbrot sequence" zoom in Seahorse Valley heads for
# -0.743643887037158704752191506114774 + 0.131825904205311970493132056385139i, the nucleus of a
# period-8007 minibrot only ~1e-32 across (far too deep). On the way it passes a period-998
# minibrot (size ~6e-16), which a ~2^49 zoom frames nicely; this is that minibrot's nucleus,
# found by Newton's method on z_998(c) = 0 at 400 bits (tools/mandelbrot/nucleus.py). Every
# level on the way has spirals and filaments, never a black field, and the dive ends on the
# minibrot with its halo of embedded Julia sets.
CENTER_RE = "-0.743643887037158870778064543493642575047609962321255060213887"
CENTER_IM = "0.131825904205312292821097354874767265262988599679042974937476"
WIDTH0 = 3.0          # level 0 spans 3.0 of the complex plane; each level halves it
BAILOUT = 1e3          # large bailout -> smooth colouring is accurate


def reference_orbit(cre, cim, max_iter, prec_bits):
    gmpy2.get_context().precision = prec_bits
    c = mpc(mpfr(cre), mpfr(cim))
    z = mpc(0)
    out = np.empty(max_iter + 1, dtype=np.complex128)
    for n in range(max_iter + 1):
        out[n] = complex(z)
        if abs(out[n]) > 2.0:  # reference escaped; rebasing carries pixels on
            return out[: n + 1]
        z = z * z + c
    return out


@numba.njit(parallel=True, fastmath=False, cache=True)
def perturb(ref, dc_re, dc_im, max_iter, out, de_out):
    h, w = out.shape
    nref = ref.shape[0]
    b2 = BAILOUT * BAILOUT
    for iy in numba.prange(h):
        for ix in range(w):
            dc = complex(dc_re[ix], dc_im[iy])
            z = 0j
            zz = 0j       # full value Z_m + z
            der = 0j      # d z_n / d c, for distance estimation
            m = 0
            res = -1.0
            de = 0.0
            for n in range(max_iter):
                der = 2.0 * zz * der + 1.0
                z = 2.0 * ref[m] * z + z * z + dc
                m += 1
                zz = ref[m] + z
                a = zz.real * zz.real + zz.imag * zz.imag
                if a > b2:
                    # smooth iteration count
                    res = n + 1 - math.log2(0.5 * math.log(a))
                    r = math.sqrt(a)
                    de = r * math.log(r) / abs(der)   # distance to the set
                    break
                if a < z.real * z.real + z.imag * z.imag or m == nref - 1:
                    z = zz
                    m = 0
            out[iy, ix] = res
            de_out[iy, ix] = de


def level_iter(level):
    # Escape times grow with depth in Seahorse Valley; keep enough headroom that boundary
    # pixels aren't drawn as interior.
    return int(2000 + 900 * level + 12 * level * level)


def render_level(level, px, ss=2, max_iter=None):
    max_iter = max_iter or level_iter(level)
    width = WIDTH0 / 2.0 ** level
    n = px * ss
    step = width / n
    # pixel centres, offsets from the zoom centre; y up
    offs = (np.arange(n) - (n - 1) / 2.0) * step
    prec = max(64, int(level + 60 + math.log2(n)))
    ref = reference_orbit(CENTER_RE, CENTER_IM, max_iter, prec)
    out = np.empty((n, n), dtype=np.float32)
    de = np.empty((n, n), dtype=np.float32)
    perturb(ref, offs, offs[::-1].copy(), max_iter, out, de)
    return out, de / np.float32(step)   # distance in (supersampled) pixels


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("out")
    ap.add_argument("--levels", type=int, default=50)
    ap.add_argument("--first", type=int, default=0)
    ap.add_argument("--px", type=int, default=600)
    ap.add_argument("--ss", type=int, default=2, help="supersampling per axis")
    ap.add_argument("--max-iter", type=int, default=None)
    a = ap.parse_args()
    os.makedirs(a.out, exist_ok=True)
    for lv in range(a.first, a.levels):
        t = time.time()
        arr, de = render_level(lv, a.px, a.ss, a.max_iter)
        np.savez(os.path.join(a.out, f"level{lv:02d}.npz"), n=arr, de=de, ss=a.ss)
        interior = float((arr < 0).mean())
        print(f"level {lv:2d}  {time.time() - t:6.1f}s  interior {interior:5.1%}  "
              f"iter {np.nanmax(arr):8.0f}", flush=True)


if __name__ == "__main__":
    main()
