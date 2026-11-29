"""Find a minibrot's nucleus near a point: Newton's method on z_p(c) = 0, in high precision.

The period p comes from the reference orbit at the point: the iteration where |z_n| hits a new
minimum (print_periods). Also prints the minibrot's approximate size, which sets how deep the
zoom has to go to frame it (render.py: level L spans 3 / 2^L).

    ~/.venvs/mandelbrot/bin/python tools/mandelbrot/nucleus.py RE IM            # list periods
    ~/.venvs/mandelbrot/bin/python tools/mandelbrot/nucleus.py RE IM PERIOD     # nucleus + size
"""
import sys

import gmpy2
from gmpy2 import mpc, mpfr

gmpy2.get_context().precision = 400


def print_periods(c, n_max=120000):
    z, best = mpc(0), 1e9
    for n in range(1, n_max + 1):
        z = z * z + c
        a = abs(z)
        if a < best:
            best = a
            print(f"period {n:6d}  |z| {float(a):.3e}")
        if a > 2:
            print("escaped at", n)
            return


def nucleus(c, p):
    for _ in range(20):
        z, dz = mpc(0), mpc(0)
        for _ in range(p):
            dz = 2 * z * dz + 1
            z = z * z + c
        step = z / dz
        c -= step
        if abs(step) < mpfr("1e-100"):
            break
    return c


def size(c, p):
    z, l, b = mpc(0), mpc(1), mpc(1)
    for _ in range(1, p):
        z = z * z + c
        l = 2 * z * l
        b += 1 / l
    return float(abs(1 / (b * l * l)))


if __name__ == "__main__":
    c = mpc(mpfr(sys.argv[1]), mpfr(sys.argv[2]))
    if len(sys.argv) < 4:
        print_periods(c)
    else:
        p = int(sys.argv[3])
        n = nucleus(c, p)
        print(format(n.real, ".60f"))
        print(format(n.imag, ".60f"))
        print("size ~", size(n, p))
