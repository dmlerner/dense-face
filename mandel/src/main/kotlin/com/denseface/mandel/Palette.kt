package com.denseface.mandel

import kotlin.math.floor
import kotlin.math.ln
import kotlin.math.sqrt

/** Port of tools/mandelbrot/colour.py `colourize()` (ss=1). The GL shader does the same maths. */
object Palette {
    val STOPS = arrayOf(
        doubleArrayOf(8.0, 14.0, 38.0),
        doubleArrayOf(14.0, 52.0, 78.0),
        doubleArrayOf(20.0, 84.0, 92.0),
        doubleArrayOf(52.0, 46.0, 104.0),
        doubleArrayOf(92.0, 30.0, 86.0),
        doubleArrayOf(110.0, 52.0, 34.0),
        doubleArrayOf(60.0, 34.0, 30.0),
        doubleArrayOf(8.0, 14.0, 38.0),
    )
    /** Greyscale (magic-todo r96n): each stop's Rec. 601 luma in all three channels, same brightness rhythm. */
    val GREY_STOPS = STOPS.map { (r, g, b) -> (0.299 * r + 0.587 * g + 0.114 * b).let { doubleArrayOf(it, it, it) } }.toTypedArray()

    fun stops(grey: Boolean) = if (grey) GREY_STOPS else STOPS
    const val CYCLE = 1 / 14.0
    const val FLOOR = 0.38
    const val PEAK = 1.25
    /** Full-screen viewer (no text on top): brightest stop 110 x 2.0 = 220 of 255, bright but not stark. */
    const val VIEWER_PEAK = 2.0
    const val DE_FALLOFF = 3.0

    /** n = smooth escape count (negative = interior), de = distance estimate in output pixels. Returns 0..255. */
    fun colour(n: Double, de: Double): DoubleArray {
        val out = DoubleArray(3)
        if (n < 0) return out
        val t = (sqrt(maxOf(n, 0.0)) * CYCLE).let { it - floor(it) }
        val pos = t * (STOPS.size - 1)
        val i = floor(pos).toInt()
        var f = pos - i
        f = f * f * (3 - 2 * f)
        val d = maxOf(de, 1e-6)
        val k = (ln(d) / DE_FALLOFF).coerceIn(0.0, 1.0)
        val gain = (1.0 - (1.0 - FLOOR) * k) * PEAK
        for (c in 0..2) out[c] = ((STOPS[i][c] * (1 - f) + STOPS[i + 1][c] * f) * gain).coerceIn(0.0, 255.0)
        return out
    }
}
