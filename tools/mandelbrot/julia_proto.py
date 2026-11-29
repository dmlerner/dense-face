"""Julia prototype: render with the Dense palette and score how interesting a c is."""
import sys
import numpy as np
from PIL import Image, ImageDraw

STOPS = np.array([(8, 14, 38), (14, 52, 78), (20, 84, 92), (52, 46, 104), (92, 30, 86), (110, 52, 34), (60, 34, 30), (8, 14, 38)], float)
CYCLE, FLOOR, PEAK, FALLOFF = 1 / 14, 0.38, 2.0, 3.0


def iterate(z0, c, nmax):
    z = z0.copy()
    dz = np.ones_like(z0)
    n = np.full(z0.shape, -1.0)
    de = np.zeros(z0.shape)
    alive = np.ones(z0.shape, bool)
    for k in range(nmax):
        dz[alive] = 2 * z[alive] * dz[alive]
        z[alive] = z[alive] ** 2 + c
        a = np.abs(z) ** 2
        esc = alive & (a > 1e6)
        if esc.any():
            r = np.sqrt(a[esc])
            n[esc] = k + 1 - np.log2(0.5 * np.log(a[esc]))
            de[esc] = r * np.log(r) / np.abs(dz[esc])
            alive &= ~esc
        if not alive.any():
            break
    return n, de


def grid(size, width, cx=0.0, cy=0.0, angle=0.0, inner=1.0):
    u = ((np.arange(size) + 0.5) / size - 0.5) * inner
    U, V = np.meshgrid(u, -u)
    p = (U + 1j * V) * np.exp(1j * angle)
    return cx + 1j * cy + p * width


def render(c, size=240, width=3.2, nmax=384, angle=0.0):
    z0 = grid(size, width, angle=angle)
    n, de = iterate(z0, c, nmax)
    pitch = width / size
    dePx = de / pitch * (size / 300)  # glow measured against a 300 px disc like the face
    t = np.mod(np.sqrt(np.maximum(n, 0)) * CYCLE, 1.0)
    pos = t * 7
    i = np.floor(pos).astype(int).clip(0, 6)
    f = pos - i
    f = f * f * (3 - 2 * f)
    col = STOPS[i] * (1 - f)[..., None] + STOPS[i + 1] * f[..., None]
    k = np.clip(np.log(np.maximum(dePx, 1e-6)) / FALLOFF, 0, 1)
    col *= ((1 - (1 - FLOOR) * k) * PEAK)[..., None]
    col[n < 0] = 0
    yy, xx = np.mgrid[0:size, 0:size]
    col[(xx - size / 2 + .5) ** 2 + (yy - size / 2 + .5) ** 2 > (size / 2) ** 2] = 0
    return Image.fromarray(col.clip(0, 255).astype(np.uint8))


GRID = 24


def score(c, width=3.2, nmax=256):
    """interior frac, near frac (escaped within 1 probe cell of the set), fast frac (escaped in < 6)."""
    z0 = grid(GRID, width)
    n, de = iterate(z0, c, nmax)
    pitch = width / GRID
    inter = (n < 0).mean()
    near = ((n >= 0) & (de < pitch)).mean()
    fast = ((n >= 0) & (n < 6)).mean()
    return inter, near, fast


if __name__ == "__main__":
    cs = [complex(s) for s in sys.argv[2:]]
    tiles = []
    for c in cs:
        im = render(c, 200)
        i, nr, fa = score(c)
        d = ImageDraw.Draw(im)
        d.text((4, 4), f"{c.real:.3f}{c.imag:+.3f}i", fill=(255, 255, 255))
        d.text((4, 184), f"in{i:.2f} nr{nr:.2f} fa{fa:.2f}", fill=(255, 255, 255))
        tiles.append(im)
    cols = 5
    rows = (len(tiles) + cols - 1) // cols
    sheet = Image.new("RGB", (cols * 200, rows * 200))
    for k, t in enumerate(tiles):
        sheet.paste(t, ((k % cols) * 200, (k // cols) * 200))
    sheet.save(sys.argv[1])
