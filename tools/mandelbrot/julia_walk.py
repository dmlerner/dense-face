"""Prototype the c walk: waypoints just outside M, scored, path-checked; speed proportional to distance to M."""
import sys, time, math, random
import numpy as np
from PIL import Image, ImageDraw
from julia_proto import score, render

THRESH = 0.24
PATH_THRESH = 0.20


def mdist(c, nmax=512):
    """Distance estimate to M (outside), 0 if inside within nmax."""
    z = 0j; dz = 0j
    for _ in range(nmax):
        dz = 2 * z * dz + 1
        z = z * z + c
        if abs(z) > 1e3:
            r = abs(z)
            return r * math.log(r) / abs(dz)
    return 0.0


def nr(c):
    return score(c)[1]


def pick_next(c, heading, rnd):
    d = mdist(c)
    R = min(0.2, max(0.02, 8 * d))
    cands = []
    tries = 0
    while len(cands) < 8 and tries < 60:
        tries += 1
        a = rnd.uniform(0, 2 * math.pi)
        r = R * math.sqrt(rnd.uniform(0.25, 1))
        q = c + r * complex(math.cos(a), math.sin(a))
        dq = mdist(q)
        if dq <= 0 or dq > 0.05:
            continue
        s = nr(q)
        if s < THRESH:
            continue
        cands.append((q, s))
    best = None
    for q, s in cands:
        # path check
        ok = all(mdist(c + (q - c) * t) > 0 and nr(c + (q - c) * t) >= PATH_THRESH for t in (0.25, 0.5, 0.75))
        if not ok:
            continue
        step = q - c
        align = 1.0 if heading is None else (1 + math.cos(math.atan2(step.imag, step.real) - heading)) / 2
        w = s * (0.3 + align)
        if best is None or w > best[0]:
            best = (w, q)
    return (best[1] if best else None), tries, len(cands)


def seed(rnd):
    while True:
        q = complex(rnd.uniform(-2, 0.5), rnd.uniform(-1.2, 1.2))
        d = mdist(q)
        if 0 < d < 0.02 and nr(q) >= THRESH:
            return q


if __name__ == "__main__":
    rnd = random.Random(int(sys.argv[1]) if len(sys.argv) > 1 else 1)
    c = seed(rnd)
    pts = [c]
    heading = None
    t0 = time.time()
    fails = 0
    for k in range(40):
        q, tries, nc = pick_next(c, heading, rnd)
        if q is None:
            fails += 1
            heading = None if heading is None else heading + math.pi / 2
            continue
        heading = math.atan2((q - c).imag, (q - c).real)
        c = q
        pts.append(c)
    print(f"{len(pts)} waypoints, {fails} fails, {time.time() - t0:.1f}s")
    # plot path on M
    S = 500
    xs = np.linspace(-2.1, 0.7, S); ys = np.linspace(1.4, -1.4, S)
    X, Y = np.meshgrid(xs, ys); C = X + 1j * Y
    Z = np.zeros_like(C); inside = np.ones(C.shape, bool)
    for _ in range(100):
        Z[inside] = Z[inside] ** 2 + C[inside]
        inside &= np.abs(Z) < 2
    img = Image.fromarray((inside * 90).astype(np.uint8)).convert("RGB")
    d = ImageDraw.Draw(img)
    tp = lambda c: ((c.real + 2.1) / 2.8 * S, (1.4 - c.imag) / 2.8 * S)
    for a, b in zip(pts, pts[1:]):
        d.line([tp(a), tp(b)], fill=(255, 80, 80), width=2)
    img.save(f"path{sys.argv[1] if len(sys.argv) > 1 else 1}.png")
    tiles = [render(p, 160) for p in pts[::max(1, len(pts) // 10)][:10]]
    sheet = Image.new("RGB", (800, 320))
    for k, t in enumerate(tiles):
        sheet.paste(t, ((k % 5) * 160, (k // 5) * 160))
    sheet.save(f"walk{sys.argv[1] if len(sys.argv) > 1 else 1}.png")
    print([f"{p.real:.3f}{p.imag:+.3f}" for p in pts])
