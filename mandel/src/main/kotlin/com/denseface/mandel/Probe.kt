package com.denseface.mandel

import kotlin.math.cos
import kotlin.math.ln
import kotlin.math.sin
import kotlin.math.sqrt

/** A place worth diving toward: complex coordinates, score 0..1, distance from the view centre (view widths). */
class Candidate(val x: Double, val y: Double, val score: Double, val dist: Double)

class ProbeResult(
    val cands: List<Candidate>,
    /** Fraction of probed cells that never escaped within nMax. */
    val interiorFrac: Double,
    /** Fraction of probed cells that escaped with a distance estimate under 3 px (i.e. on a filament). */
    val boundaryFrac: Double,
)

/** Plain double-precision scan of the inner half of a view; pure Kotlin so the soak test can run it. */
object Probe {
    const val GRID = 32
    const val BLOCK = 4
    const val VIEW_PX = 300.0
    const val NEAR_PX = 3.0
    const val BAIL2 = 1e6

    /** Mandelbrot view, or with [jc] = (re, im) the Julia set J(jc) (pixel = z0, derivative dz/dz0). */
    fun scan(cx: Double, cy: Double, z: Double, angle: Double, nMax: Int, jc: DoubleArray? = null): ProbeResult {
        val w = 3.0 * Math.pow(2.0, -z)
        val pitch = w / VIEW_PX
        val ca = cos(angle)
        val sa = sin(angle)
        val esc = BooleanArray(GRID * GRID)
        val near = BooleanArray(GRID * GRID)
        val nn = DoubleArray(GRID * GRID)
        var interior = 0
        var boundary = 0
        for (j in 0 until GRID) for (i in 0 until GRID) {
            val u = ((i + 0.5) / GRID - 0.5) * 0.5
            val v = ((j + 0.5) / GRID - 0.5) * 0.5
            val x0 = cx + (u * ca - v * sa) * w
            val y0 = cy + (u * sa + v * ca) * w
            // Mandelbrot: z0 = 0, c = pixel, der = dz/dc. Julia: z0 = pixel, c = jc, der = dz/dz0.
            val cr = jc?.get(0) ?: x0; val ci = jc?.get(1) ?: y0
            val one = if (jc == null) 1.0 else 0.0
            var x = if (jc == null) 0.0 else x0; var y = if (jc == null) 0.0 else y0
            var dx = 1.0 - one; var dy = 0.0
            var n = 0
            var a = 0.0
            while (n < nMax) {
                // der = 2 z der (+ 1), then z = z^2 + c
                val ndx = 2 * (x * dx - y * dy) + one
                val ndy = 2 * (x * dy + y * dx)
                dx = ndx; dy = ndy
                val nx = x * x - y * y + cr
                y = 2 * x * y + ci
                x = nx
                n++
                a = x * x + y * y
                if (a > BAIL2) break
            }
            val k = j * GRID + i
            if (a > BAIL2) {
                esc[k] = true
                nn[k] = n + 1 - ln(0.5 * ln(a)) / ln(2.0)
                val r = sqrt(a)
                val dePx = r * ln(r) / sqrt(dx * dx + dy * dy) / pitch
                if (dePx < NEAR_PX) { near[k] = true; boundary++ }
            } else interior++
        }
        val cands = ArrayList<Candidate>()
        val nb = GRID / BLOCK
        // per-block interior fraction, to prefer targets whose surroundings aren't black either
        val blockInner = DoubleArray(nb * nb)
        for (bj in 0 until nb) for (bi in 0 until nb) {
            var inner = 0
            for (j in 0 until BLOCK) for (i in 0 until BLOCK) if (!esc[(bj * BLOCK + j) * GRID + bi * BLOCK + i]) inner++
            blockInner[bj * nb + bi] = inner.toDouble() / (BLOCK * BLOCK)
        }
        for (bj in 0 until nb) for (bi in 0 until nb) {
            var cnt = 0; var inner = 0; var nearC = 0
            val ns = ArrayList<Double>()
            for (j in 0 until BLOCK) for (i in 0 until BLOCK) {
                val k = (bj * BLOCK + j) * GRID + bi * BLOCK + i
                cnt++
                if (!esc[k]) inner++ else { ns.add(nn[k]); if (near[k]) nearC++ }
            }
            if (inner > 0.25 * cnt || nearC == 0) continue
            ns.sort()
            if (ns[ns.size / 2] > 0.6 * nMax) continue
            var around = 0.0; var na = 0
            for (dj in -1..1) for (di in -1..1) {
                val j = bj + dj; val i = bi + di
                if (j in 0 until nb && i in 0 until nb) { around += blockInner[j * nb + i]; na++ }
            }
            val open = 1.0 - around / na
            val u = ((bi + 0.5) / nb - 0.5) * 0.5
            val v = ((bj + 0.5) / nb - 0.5) * 0.5
            cands.add(Candidate(cx + (u * ca - v * sa) * w, cy + (u * sa + v * ca) * w, nearC.toDouble() / cnt * open * open, sqrt(u * u + v * v)))
        }
        cands.sortByDescending { it.score }
        return ProbeResult(cands.take(5), interior.toDouble() / (GRID * GRID), boundary.toDouble() / (GRID * GRID))
    }
}
